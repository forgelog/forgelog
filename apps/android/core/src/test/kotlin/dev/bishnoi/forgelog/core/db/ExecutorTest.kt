package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Port of db/__tests__/executor.test.ts. */
class ExecutorTest {
    @get:Rule val rule = StoreRule()

    @Test
    fun `database connections and exclusive transactions satisfy DatabaseExecutor`() = runBlocking {
        val executor: DatabaseExecutor = rule.store.database
        val row = executor.first("SELECT 1 AS value") { it.int(0) }
        assertEquals(1, row)

        val inTransaction = rule.store.database.transaction { handle ->
            val asExecutor: DatabaseExecutor = handle
            asExecutor.first("SELECT 1 AS value") { it.int(0) }
        }
        assertEquals(1, inTransaction)
        // The split handle exposes no transaction-opening or lifecycle methods.
        val names = DatabaseExecutor::class.java.methods.map { it.name }
        assertFalse(names.any { it == "transaction" || it == "close" })
        assertTrue(names.containsAll(listOf("run", "exec", "first", "all")))
    }
}
