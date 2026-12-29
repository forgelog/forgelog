package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Kotlin-only: serialisation, rollback, cancellation and nesting semantics of [ForgeDatabase]. */
class TransactionIsolationTest {
    @get:Rule val rule = StoreRule()
    private val db get() = rule.store.database

    private suspend fun count() = db.first("SELECT COUNT(*) FROM routines") { it.int(0) }!!
    private suspend fun insert(id: String, executor: DatabaseExecutor = db) =
        executor.run("INSERT INTO routines (id, name) VALUES (?, ?)", id, id)

    @Test
    fun `a plain call from another coroutine never interleaves inside an open transaction`() = runBlocking {
        val inside = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val tx = async {
            db.transaction { handle ->
                insert("in-tx", handle)
                inside.complete(Unit)
                release.await()
                // Still uncommitted from the outside; the outsider has not run.
                handle.first("SELECT COUNT(*) FROM routines") { it.int(0) }
            }
        }
        inside.await()
        val outsider = async { count() }
        repeat(30) { yield() }
        assertTrue(!outsider.isCompleted, "outsider must wait for the transaction")
        release.complete(Unit)
        assertEquals(1, tx.await())
        assertEquals(1, outsider.await())
    }

    @Test
    fun `rolls back on any exception`() = runBlocking {
        assertFailsWith<IllegalStateException> {
            db.transaction { handle -> insert("a", handle); throw IllegalStateException("boom") }
        }
        assertEquals(0, count())
    }

    @Test
    fun `rolls back on cancellation and releases the lock`() = runBlocking {
        val inside = CompletableDeferred<Unit>()
        val job = launch {
            db.transaction { handle ->
                insert("a", handle)
                inside.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
        }
        inside.await()
        job.cancelAndJoin()
        assertEquals(0, withTimeout(5_000) { count() })
        // The database is usable afterwards.
        withTimeout(5_000) { db.transaction { insert("b", it) } }
        assertEquals(1, count())
    }

    @Test
    fun `a cancelled waiter does not run and does not poison the queue`() = runBlocking {
        val inside = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async { db.transaction { inside.complete(Unit); release.await() } }
        inside.await()
        val waiter = launch { db.transaction { insert("never", it) } }
        repeat(10) { yield() }
        waiter.cancelAndJoin()
        release.complete(Unit)
        first.await()
        assertEquals(0, count())
        db.transaction { insert("after", it) }
        assertEquals(1, count())
    }

    @Test
    fun `nested use inside a transaction joins it instead of deadlocking`() = runBlocking {
        withTimeout(5_000) {
            db.transaction { outer ->
                insert("outer", outer)
                // Nested transaction, plain db call and a store call all join the open transaction.
                db.transaction { inner -> insert("inner", inner) }
                insert("plain")
                rule.store.runInTransaction { it.routines.list() }
                assertEquals(3, count())
            }
        }
        assertEquals(3, count())
        // An exception in a nested block rolls everything back together.
        assertFailsWith<IllegalStateException> {
            db.transaction {
                insert("x1", it)
                db.transaction { inner -> insert("x2", inner); throw IllegalStateException("nested") }
            }
        }
        assertEquals(3, count())
    }

    @Test
    fun `a failing statement inside a transaction rolls back earlier writes`() = runBlocking {
        assertFailsWith<Exception> {
            db.transaction { handle ->
                insert("dup", handle)
                insert("dup", handle) // primary key violation
            }
        }
        assertEquals(0, count())
    }

    @Test
    fun `change signal fires after a committed write only`() = runBlocking {
        var emissions = 0
        val collector = launch(kotlinx.coroutines.Dispatchers.Unconfined) { db.changes.collect { emissions++ } }
        db.transaction { it.first("SELECT 1") { r -> r.int(0) } }
        assertEquals(0, emissions)
        runCatching { db.transaction { insert("a", it); throw CancellationException("no") } }
        assertEquals(0, emissions)
        db.transaction { insert("b", it) }
        assertEquals(1, emissions)
        collector.cancelAndJoin()
    }

    @Test
    fun `foreign keys are enforced on the connection`() = runBlocking {
        assertEquals(1, db.first("PRAGMA foreign_keys") { it.int(0) })
        assertFailsWith<Exception> {
            db.run("INSERT INTO routine_exercises (id, routine_id, exercise_id, position, exercise_type) VALUES ('x', 'missing', 'missing', 0, 'weight_reps')")
        }
        Unit
    }

    @Test
    fun `a caller whose thread is blocked after its query does not hold the database lock`() {
        val caller = Executors.newSingleThreadExecutor()
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val scope = CoroutineScope(caller.asCoroutineDispatcher())
        try {
            // Queue the query from the caller's thread, then block that thread before it can resume.
            // The query itself only finishes once that thread is blocked, so the order is certain.
            val query = scope.async { db.first("SELECT 1") { blocked.await(); it.int(0) } }
            caller.execute { blocked.countDown(); release.await() }
            blocked.await()

            val other = runBlocking {
                withTimeoutOrNull(5_000) { db.first("SELECT 2") { it.int(0) } }
            }
            assertEquals(2, other)

            release.countDown()
            assertEquals(1, runBlocking { query.await() })
        } finally {
            release.countDown()
            scope.cancel()
            caller.shutdown()
        }
    }
}
