package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.support.StoreRule
import dev.bishnoi.forgelog.core.support.TestDb
import dev.bishnoi.forgelog.core.support.openStoreAtVersion
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
    fun `migration 1 creates unconstrained exercise_type columns`() = runBlocking {
        assertTrue(userVersion() >= 1)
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
    fun `migration 2 creates and seeds measurement tables`() = runBlocking {
        assertTrue(userVersion() >= 2)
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
    fun `migration 4 creates canonical workout replica and mailbox state`() = runBlocking {
        assertTrue(userVersion() >= 4)
        val tables = db.all(
            """SELECT name FROM sqlite_master
                WHERE type = 'table' AND name IN ('workout_replica_state', 'workout_mailbox_state', 'active_workout_overlay')
                ORDER BY name""",
        ) { it.text(0) }
        val mailbox = db.first("SELECT id, outbound_workout_id, desired_mailbox_json FROM workout_mailbox_state") {
            Triple(it.int(0), it.textOrNull(1), it.text(2))
        }
        assertEquals(listOf("active_workout_overlay", "workout_mailbox_state", "workout_replica_state"), tables)
        assertEquals(Triple(0, null, """{"protocol_version":1,"candidate":null,"watch_receipt":null}"""), mailbox)
    }

    @Test
    fun `migration 5 creates durable completed-workout local state`() = runBlocking {
        assertTrue(userVersion() >= 5)
        val table = db.first("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'completed_workout_local_state'") { it.text(0) }
        assertEquals("completed_workout_local_state", table)
    }

    @Test
    fun `migration 4 keeps an in-progress legacy workout as the active replica`() = runBlocking {
        val file = TestDb.tempFile()
        val old = openStoreAtVersion(file, 3)
        try {
            val d = old.database
            val bench = d.first("SELECT id, exercise_type FROM exercises WHERE name = 'Barbell Bench Press - Medium Grip'") { it.text(0) to it.text(1) }
                ?: error("seeded bench press missing")
            d.exec(
                """
                INSERT INTO workouts (id, name, started_at, ended_at, bodyweight_kg)
                  VALUES ('baseline', 'Baseline', '2026-07-01T10:00:00.000Z', '2026-07-01T11:00:00.000Z', 80);
                INSERT INTO workout_exercises (id, workout_id, exercise_id, position, exercise_type)
                  VALUES ('baseline-we', 'baseline', '${bench.first}', 0, '${bench.second}');
                INSERT INTO logged_sets (id, workout_exercise_id, position, weight, reps, completed, completed_at)
                  VALUES ('baseline-set', 'baseline-we', 0, 100, 5, 1, '2026-07-01T10:05:00.000Z');

                INSERT INTO workouts (id, name, started_at, notes, bodyweight_kg)
                  VALUES ('legacy-active', 'Push Day', '2026-07-08T10:00:00.000Z', 'felt strong', 81);
                INSERT INTO workout_exercises (id, workout_id, exercise_id, position, exercise_type, notes)
                  VALUES ('legacy-we', 'legacy-active', '${bench.first}', 0, '${bench.second}', 'pause reps');
                INSERT INTO logged_sets (id, workout_exercise_id, position, weight, reps, completed, completed_at)
                  VALUES ('legacy-set-done', 'legacy-we', 0, 110, 5, 1, '2026-07-08T10:05:00.000Z');
                INSERT INTO logged_sets (id, workout_exercise_id, position, set_type, weight, reps)
                  VALUES ('legacy-set-open', 'legacy-we', 1, 'warmup', 60, 10);
                """,
            )

            old.migrateToLatest()

            val active = assertNotNull(old.workouts.getActive())
            assertEquals("legacy-active", active.id)
            assertEquals("Push Day", active.name)
            assertEquals("felt strong", active.notes)
            val detail = assertNotNull(old.workouts.getDetail("legacy-active"))
            assertEquals(1, detail.exercises.size)
            assertEquals("legacy-we", detail.exercises[0].id)
            assertEquals("pause reps", detail.exercises[0].notes)
            assertEquals(
                listOf(
                    listOf("legacy-set-done", SetType.NORMAL, 110.0, true),
                    listOf("legacy-set-open", SetType.WARMUP, 60.0, false),
                ),
                detail.exercises[0].sets.map { listOf(it.id, it.setType, it.weight, it.completed) },
            )

            val mailbox = old.primitives.workoutReplicas.getDesiredMailbox()
            assertEquals("legacy-active", mailbox.candidate?.workoutId)

            assertNull(d.first("SELECT id FROM workouts WHERE id = ?", "legacy-active") { it.text(0) })

            val events = old.primitives.workoutReplicas.getRecordEvents("legacy-active")
            assertTrue(events.map { it.loggedSetId }.contains("legacy-set-done"))
        } finally {
            old.close()
            TestDb.deleteDatabase(file)
        }
    }
}
