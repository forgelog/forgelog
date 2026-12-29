package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.support.TestDb
import dev.bishnoi.forgelog.core.support.openStoreAtVersion
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Kotlin-only: a database file created by the RN app at schema version N (with user data in it)
 * opens and upgrades to the latest schema, keeping that data.
 */
class UpgradeTest {
    private fun upgradeFrom(version: Int) = runBlocking {
        val file = TestDb.tempFile()
        // Create the file exactly as the RN app would have at that version, with user data.
        val old = openStoreAtVersion(file, version)
        try {
            val d = old.database
            assertEquals(version, d.first("PRAGMA user_version") { it.int(0) })
            val bench = d.first("SELECT id, exercise_type FROM exercises WHERE name = 'Barbell Bench Press - Medium Grip'") { it.text(0) to it.text(1) }!!
            d.exec(
                """
                INSERT INTO exercises (id, name, muscle_group, equipment, exercise_type, is_custom)
                  VALUES ('custom-ex', 'My Custom Move', 'chest', 'other', 'weight_reps', 1);
                INSERT INTO routines (id, name, notes, position, created_at, updated_at)
                  VALUES ('r1', 'Routine One', 'keep me', 3, '2026-06-01T00:00:00.000Z', '2026-06-02T00:00:00.000Z');
                INSERT INTO routine_exercises (id, routine_id, exercise_id, position, exercise_type)
                  VALUES ('re1', 'r1', '${bench.first}', 0, '${bench.second}');
                INSERT INTO routine_sets (id, routine_exercise_id, position, set_type, target_weight, target_reps)
                  VALUES ('rs1', 're1', 0, 'normal', 60, 8);
                INSERT INTO workouts (id, routine_id, name, started_at, ended_at, bodyweight_kg)
                  VALUES ('w1', 'r1', 'Done Workout', '2026-07-01T10:00:00.000Z', '2026-07-01T11:00:00.000Z', 80);
                INSERT INTO workout_exercises (id, workout_id, exercise_id, position, exercise_type)
                  VALUES ('we1', 'w1', '${bench.first}', 0, '${bench.second}');
                INSERT INTO logged_sets (id, workout_exercise_id, position, weight, reps, completed, completed_at)
                  VALUES ('s1', 'we1', 0, 100, 5, 1, '2026-07-01T10:05:00.000Z');
                INSERT INTO profile (id, name, theme_mode, bodyweight_kg) VALUES (0, 'Jordan', 'dark', 80);
                """,
            )
            if (version >= 2) {
                d.run(
                    "INSERT INTO measurements (id, measurement_type_id, canonical_value, measured_at) VALUES ('m1', 'bodyweight', 80, '2026-07-01T09:00:00.000Z')",
                )
            }
        } finally {
            old.close()
        }

        // Reopen at the latest version, as the new app would on first launch.
        val upgraded = MobileStore.open(file.path, dev.bishnoi.forgelog.core.support.TestSeedProvider)
        try {
            val d = upgraded.database
            assertEquals(LATEST_SCHEMA_VERSION, d.first("PRAGMA user_version") { it.int(0) })
            assertEquals(LATEST_SCHEMA_VERSION, 6)
            assertEquals(0, d.all("PRAGMA foreign_key_check") { it.text(0) }.size)
            assertEquals("ok", d.first("PRAGMA integrity_check") { it.text(0) })
            for (table in listOf("workout_replica_state", "workout_mailbox_state", "active_workout_overlay", "completed_workout_local_state", "rejected_watch_workouts", "measurements")) {
                assertEquals(table, d.first("SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?", table) { it.text(0) })
            }
            // User data survived.
            assertEquals("My Custom Move", upgraded.exercises.get("custom-ex")?.name)
            assertEquals(listOf("Routine One"), upgraded.routines.list().map { it.name })
            val routine = upgraded.routines.getDetail("r1")!!
            assertEquals(60.0, routine.exercises.single().sets.single().targetWeight)
            val workout = upgraded.workouts.getDetail("w1")!!
            assertEquals("Done Workout", workout.name)
            assertEquals(100.0, workout.exercises.single().sets.single().weight)
            assertEquals("Jordan", upgraded.profile.get().name)
            assertTrue(upgraded.workouts.getActive() == null)
            if (version >= 2) assertEquals(80.0, upgraded.measurements.listCurrent().first { it.id == "bodyweight" }.current?.canonicalValue)
            // Exercises were not seeded twice.
            val seeded = d.first("SELECT COUNT(*) FROM exercises WHERE is_custom = 0") { it.int(0) }!!
            assertEquals(873, seeded)
        } finally {
            upgraded.close()
            TestDb.deleteDatabase(file)
        }
    }

    @Test fun `upgrades a version 1 database with data to latest`() = upgradeFrom(1)
    @Test fun `upgrades a version 2 database with data to latest`() = upgradeFrom(2)
    @Test fun `upgrades a version 3 database with data to latest`() = upgradeFrom(3)
    @Test fun `upgrades a version 4 database with data to latest`() = upgradeFrom(4)
    @Test fun `upgrades a version 5 database with data to latest`() = upgradeFrom(5)
}
