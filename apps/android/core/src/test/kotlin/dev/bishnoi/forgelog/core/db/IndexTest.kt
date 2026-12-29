package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port of db/__tests__/index.test.ts. */
class IndexTest {
    @get:Rule val rule = StoreRule()
    private val db get() = rule.db
    private val store get() = rule.store

    private suspend fun userVersion() = db.first("PRAGMA user_version") { it.int(0) }!!

    @Test
    fun `getDb runs real schema and round-trips a workout`() = runBlocking {
        val workout = store.primitives.workouts.start(name = "Smoke test")
        assertTrue(workout.id.isNotEmpty())

        val active = store.primitives.workouts.getActive()
        assertEquals(workout.id, active?.id)
        assertEquals("Smoke test", active?.name)
    }

    @Test
    fun `fresh DB per test`() = runBlocking {
        assertNull(store.primitives.workouts.getActive())
    }

    @Test
    fun `the schema has unconstrained exercise_type columns`() = runBlocking {
        assertEquals(1, userVersion())
        for (table in listOf("exercises", "routine_exercises", "workout_exercises")) {
            val columns = db.all("PRAGMA table_info($table)") { it.text(1) to it.int(3) }
            val sql = db.first("SELECT sql FROM sqlite_master WHERE type = ?1 AND name = ?2", "table", table) { it.text(0) }!!
            assertTrue(columns.none { it.first == "tracking_type" })
            assertEquals(1, columns.first { it.first == "exercise_type" }.second)
            assertTrue(sql.contains("exercise_type"))
            assertTrue(sql.contains("NOT NULL"))
            assertTrue(!sql.contains("CHECK"))
        }
    }

    @Test
    fun `the schema creates and seeds measurement tables`() = runBlocking {
        val types = db.all("SELECT id, name, dimension, canonical_unit, position FROM measurement_types ORDER BY position") {
            listOf(it.text(0), it.text(1), it.text(2), it.text(3), it.int(4))
        }
        assertEquals(18, types.size)
        assertEquals(listOf("bodyweight", "Body Weight", "mass", "kg", 0), types[0])
        assertEquals(listOf("right_calf", "Right Calf", "length", "cm", 17), types[17])
        val sql = db.first("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'measurements'") { it.text(0) }!!
        assertTrue(sql.contains("CHECK (canonical_value >= 0)"))
    }

    @Test
    fun `workout records and the overlay are the only workout state tables`() = runBlocking {
        val tables = db.all(
            """SELECT name FROM sqlite_master
                WHERE type = 'table' AND (name LIKE '%replica%' OR name LIKE '%mailbox%' OR name LIKE '%rejected%' OR name IN ('active_workout_overlay', 'workout_records'))
                ORDER BY name""",
        ) { it.text(0) }
        assertEquals(listOf("active_workout_overlay", "workout_records"), tables)
    }

    @Test
    fun `the schema has durable completed-workout local state`() = runBlocking {
        val table = db.first("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'completed_workout_local_state'") { it.text(0) }
        assertEquals("completed_workout_local_state", table)
    }

}
