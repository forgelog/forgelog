package dev.bishnoi.forgelog.core.db

import androidx.sqlite.SQLiteStatement
import java.time.Clock

/**
 * A result row positioned on the current statement row. Columns are read **by index**
 * (0-based, in SELECT order), which avoids per-row name lookups. Only valid inside the mapper.
 */
class Row internal constructor(private val statement: SQLiteStatement) {
    fun isNull(index: Int): Boolean = statement.isNull(index)
    fun long(index: Int): Long = statement.getLong(index)
    fun int(index: Int): Int = statement.getLong(index).toInt()
    fun double(index: Int): Double = statement.getDouble(index)
    fun text(index: Int): String = statement.getText(index)
    fun bool(index: Int): Boolean = statement.getLong(index) == 1L

    fun longOrNull(index: Int): Long? = if (statement.isNull(index)) null else statement.getLong(index)
    fun intOrNull(index: Int): Int? = if (statement.isNull(index)) null else statement.getLong(index).toInt()
    fun doubleOrNull(index: Int): Double? = if (statement.isNull(index)) null else statement.getDouble(index)
    fun textOrNull(index: Int): String? = if (statement.isNull(index)) null else statement.getText(index)
}

/**
 * SQLite operations available to repositories (the Kotlin form of the TS `DatabaseExecutor`).
 *
 * Both the database handle and the handle passed to [ForgeDatabase.transaction] implement this.
 * Connection lifecycle and transaction-opening methods are deliberately not part of it, so
 * repository code cannot close the shared connection or start a nested transaction.
 *
 * SQL uses positional parameters: plain `?` (bound in order) or numbered `?1`, `?2`, ... when a
 * value is referenced more than once. Argument types: `null`, `String`, `Int`, `Long`,
 * `Double` and `Boolean` (stored as 1/0).
 */
interface DatabaseExecutor {
    /** Clock used for timestamps written by repositories (injectable for tests). */
    val clock: Clock

    /** Generator for new row ids (injectable for tests). */
    fun newId(): String

    /** Runs one statement that returns no rows (INSERT/UPDATE/DELETE/DDL). */
    suspend fun run(sql: String, vararg args: Any?)

    /** Runs a multi-statement script (DDL, PRAGMAs, test fixtures). */
    suspend fun exec(script: String)

    suspend fun <T> first(sql: String, vararg args: Any?, map: (Row) -> T): T?

    suspend fun <T> all(sql: String, vararg args: Any?, map: (Row) -> T): List<T>
}

fun DatabaseExecutor.nowMs(): Long = clock.millis()
