package dev.bishnoi.forgelog.core.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.time.Clock
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * How a database is opened.
 *
 * The RN app (expo-sqlite) never set a journal mode or busy timeout, so its file is in the
 * default `delete` journal mode. WAL is safe for such a file (SQLite converts it on first open,
 * the format stays readable by every SQLite 3.7+, including expo's) and avoids a journal
 * create/delete per commit. Pass `journalMode = null` to leave the file's mode untouched.
 */
data class DatabaseConfig(
    /** Highest migration to apply. Only tests use anything but [LATEST_SCHEMA_VERSION]. */
    val migrateTo: Int = LATEST_SCHEMA_VERSION,
    val seedExercises: ExerciseSeedProvider? = null,
    val clock: Clock = Clock.systemUTC(),
    val idGenerator: IdGenerator = DefaultIdGenerator,
    val journalMode: String? = "WAL",
    /** `FULL` keeps the durability of the RN app (SQLite default): a commit survives power loss. */
    val synchronous: String? = "FULL",
    val busyTimeoutMs: Int = 5_000,
)

private class TransactionElement(val transaction: TransactionExecutor) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<TransactionElement>
}

/**
 * Single-connection SQLite database with serialized access.
 *
 * - All SQLite calls run on one dedicated thread; callers' threads never block.
 * - A [Mutex] makes every standalone call and every [transaction] mutually exclusive, so a plain
 *   call from another coroutine can never run inside someone else's open transaction.
 * - [transaction] uses `BEGIN IMMEDIATE`, commits on normal return and rolls back on **any**
 *   Throwable, including coroutine cancellation.
 * - The mutex is taken and released on the database thread, never on the caller's: otherwise a
 *   busy (or blocked) caller would keep the lock after its query is done and stall everyone else.
 * - Code running inside a transaction receives a [TransactionExecutor]; using this database
 *   object from within the same coroutine joins the open transaction instead of deadlocking on
 *   the mutex (nested `transaction {}` joins as well, without a savepoint).
 */
class ForgeDatabase private constructor(
    private val connection: SQLiteConnection,
    private val threadPool: ExecutorService,
    private val config: DatabaseConfig,
) : DatabaseExecutor, Closeable {
    internal val dispatcher: CoroutineDispatcher = threadPool.asCoroutineDispatcher()
    private val mutex = Mutex()
    private val statements = StatementCache(connection, STATEMENT_CACHE_SIZE)
    private val changeSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Volatile
    private var closed = false

    /** Emits after every committed write (a committed [transaction] that wrote, or a standalone write). */
    val changes: SharedFlow<Unit> = changeSignal.asSharedFlow()

    override val clock: Clock get() = config.clock

    override fun newId(): String = config.idGenerator.next()

    // ---- standalone (autocommit) operations ----

    override suspend fun run(sql: String, vararg args: Any?) {
        val joined = joinedTransaction()
        if (joined != null) return joined.run(sql, *args)
        guarded { statements.run(sql, args) }
        changeSignal.tryEmit(Unit)
    }

    override suspend fun exec(script: String) {
        val joined = joinedTransaction()
        if (joined != null) return joined.exec(script)
        guarded { executeScript(script) }
        changeSignal.tryEmit(Unit)
    }

    override suspend fun <T> first(sql: String, vararg args: Any?, map: (Row) -> T): T? =
        guarded { statements.first(sql, args, map) }

    override suspend fun <T> all(sql: String, vararg args: Any?, map: (Row) -> T): List<T> =
        guarded { statements.all(sql, args, map) }

    /** The open transaction of *this* database that the calling coroutine is part of, if any. */
    private suspend fun joinedTransaction(): TransactionExecutor? {
        val transaction = currentCoroutineContext()[TransactionElement]?.transaction ?: return null
        return if (transaction.isActive && transaction.database === this) transaction else null
    }

    private suspend fun <T> guarded(block: () -> T): T {
        val joined = joinedTransaction()
        if (joined != null) return joined.direct(block)
        return withContext(dispatcher) {
            mutex.withLock {
                ensureActive()
                check(!closed) { "Database is closed" }
                block()
            }
        }
    }

    // ---- transactions ----

    /**
     * Runs [block] atomically. If the calling coroutine is already inside a transaction of this
     * database, [block] simply joins it.
     */
    suspend fun <T> transaction(block: suspend (TransactionExecutor) -> T): T {
        val joined = joinedTransaction()
        if (joined != null) return block(joined)

        return withContext(dispatcher) {
            mutex.withLock {
                ensureActive()
                check(!closed) { "Database is closed" }
                val tx = TransactionExecutor(this@ForgeDatabase)
                withContext(TransactionElement(tx)) {
                    executeScript("BEGIN IMMEDIATE")
                    var committed = false
                    try {
                        val result = block(tx)
                        executeScript("COMMIT")
                        committed = true
                        result
                    } finally {
                        tx.deactivate()
                        if (!committed) {
                            withContext(NonCancellable) {
                                try {
                                    executeScript("ROLLBACK")
                                } catch (_: Exception) {
                                    // No transaction left to roll back (e.g. COMMIT itself failed and aborted it).
                                }
                            }
                        } else if (tx.wrote) {
                            changeSignal.tryEmit(Unit)
                        }
                    }
                }
            }
        }
    }

    // ---- internals shared with TransactionExecutor (always called on the db thread) ----

    internal fun executeScript(script: String) {
        for (statement in SqlScript.split(script)) {
            val prepared = connection.prepare(statement)
            try {
                while (prepared.step()) {
                    // Drain rows (PRAGMA statements return a row).
                }
            } finally {
                prepared.close()
            }
        }
    }

    internal fun runOnConnection(sql: String, args: Array<out Any?>) = statements.run(sql, args)

    internal fun <T> firstOnConnection(sql: String, args: Array<out Any?>, map: (Row) -> T): T? =
        statements.first(sql, args, map)

    internal fun <T> allOnConnection(sql: String, args: Array<out Any?>, map: (Row) -> T): List<T> =
        statements.all(sql, args, map)

    /** Closes the connection (waiting for any running operation) and stops the database thread. */
    override fun close() {
        if (closed) return
        closed = true
        try {
            threadPool.submit {
                statements.closeAll()
                connection.close()
            }.get()
        } finally {
            threadPool.shutdown()
        }
    }

    companion object {
        private const val STATEMENT_CACHE_SIZE = 128

        /**
         * Opens (creating if needed) the database at [path], applies connection settings, runs the
         * migrations up to `config.migrateTo`, and seeds the exercise catalog when needed.
         */
        suspend fun open(path: String, config: DatabaseConfig = DatabaseConfig()): ForgeDatabase {
            val threadPool = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "forgelog-db").apply { isDaemon = true }
            }
            val connection = try {
                threadPool.submit<SQLiteConnection> { BundledSQLiteDriver().open(path) }.get()
            } catch (error: Exception) {
                threadPool.shutdown()
                throw (error.cause ?: error)
            }
            val database = ForgeDatabase(connection, threadPool, config)
            try {
                database.configureConnection()
                Migrations.runMigrations(database, config.migrateTo)
                config.seedExercises?.let { Seed.seedExercises(database, it) }
            } catch (error: Throwable) {
                database.close()
                throw error
            }
            return database
        }
    }

    private suspend fun configureConnection() {
        withContext(dispatcher) {
            executeScript("PRAGMA foreign_keys = ON")
            if (config.busyTimeoutMs > 0) executeScript("PRAGMA busy_timeout = ${config.busyTimeoutMs}")
            config.journalMode?.let { executeScript("PRAGMA journal_mode = $it") }
            config.synchronous?.let { executeScript("PRAGMA synchronous = $it") }
        }
    }
}

/**
 * The executor handed to code running inside [ForgeDatabase.transaction]. It runs directly on the
 * transaction's connection (the transaction already holds the exclusive lock) and has no way to
 * open another transaction.
 */
class TransactionExecutor internal constructor(internal val database: ForgeDatabase) : DatabaseExecutor {
    @Volatile
    internal var isActive: Boolean = true
        private set

    @Volatile
    internal var wrote: Boolean = false
        private set

    internal fun deactivate() {
        isActive = false
    }

    override val clock: Clock get() = database.clock

    override fun newId(): String = database.newId()

    internal suspend fun <T> direct(block: () -> T): T = withContext(database.dispatcher) {
        ensureActive()
        check(isActive) { "Transaction is no longer active" }
        block()
    }

    override suspend fun run(sql: String, vararg args: Any?) {
        wrote = true
        direct { database.runOnConnection(sql, args) }
    }

    override suspend fun exec(script: String) {
        wrote = true
        direct { database.executeScript(script) }
    }

    override suspend fun <T> first(sql: String, vararg args: Any?, map: (Row) -> T): T? =
        direct { database.firstOnConnection(sql, args, map) }

    override suspend fun <T> all(sql: String, vararg args: Any?, map: (Row) -> T): List<T> =
        direct { database.allOnConnection(sql, args, map) }
}

/** LRU cache of prepared statements for one connection. Only touched from the database thread. */
private class StatementCache(private val connection: SQLiteConnection, private val capacity: Int) {
    private val cache = object : LinkedHashMap<String, SQLiteStatement>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SQLiteStatement>): Boolean {
            if (size <= capacity) return false
            eldest.value.close()
            return true
        }
    }

    private fun prepared(sql: String, args: Array<out Any?>): SQLiteStatement {
        val statement = cache.getOrPut(sql) { connection.prepare(sql) }
        // Cached statements are always left reset and unbound; bind now.
        try {
            bindAll(statement, args)
        } catch (error: Throwable) {
            release(statement)
            throw error
        }
        return statement
    }

    private fun bindAll(statement: SQLiteStatement, args: Array<out Any?>) {
        for (index in args.indices) {
            val position = index + 1
            when (val value = args[index]) {
                null -> statement.bindNull(position)
                is String -> statement.bindText(position, value)
                is Int -> statement.bindLong(position, value.toLong())
                is Long -> statement.bindLong(position, value)
                is Double -> statement.bindDouble(position, value)
                is Boolean -> statement.bindLong(position, if (value) 1L else 0L)
                else -> throw IllegalArgumentException("Unsupported SQL argument type: ${value::class.java.name}")
            }
        }
    }

    private fun release(statement: SQLiteStatement) {
        statement.reset()
        statement.clearBindings()
    }

    fun run(sql: String, args: Array<out Any?>) {
        val statement = prepared(sql, args)
        try {
            while (statement.step()) {
                // Drain any rows (none of the statements the app runs return rows).
            }
        } finally {
            release(statement)
        }
    }

    fun <T> first(sql: String, args: Array<out Any?>, map: (Row) -> T): T? {
        val statement = prepared(sql, args)
        try {
            return if (statement.step()) map(Row(statement)) else null
        } finally {
            release(statement)
        }
    }

    fun <T> all(sql: String, args: Array<out Any?>, map: (Row) -> T): List<T> {
        val statement = prepared(sql, args)
        try {
            val row = Row(statement)
            val result = ArrayList<T>()
            while (statement.step()) result.add(map(row))
            return result
        } finally {
            release(statement)
        }
    }

    fun closeAll() {
        for (statement in cache.values) statement.close()
        cache.clear()
    }
}
