package dev.bishnoi.forgelog.core.db

/** Newest schema version (`PRAGMA user_version`) this build creates. */
const val LATEST_SCHEMA_VERSION: Int = 6

internal class Migration(val version: Int, val up: suspend (DatabaseExecutor) -> Unit)

internal object Migrations {
    val all: List<Migration> = listOf(
        Migration(1) { db -> db.exec(SCHEMA_SQL) },
        Migration(2) { db -> db.exec(MIGRATION_2_SQL) },
        Migration(3) { db -> db.exec(MIGRATION_3_SQL) },
        Migration(4) { db ->
            db.exec(MIGRATION_4_TABLES_SQL)
            // Keep an in-progress workout across the cutover before dropping legacy rows.
            val convertedWorkoutId = LegacyActiveWorkout.convertLegacyActiveWorkoutInDb(db)
            db.exec(MIGRATION_4_RESET_SQL)
            PersonalRecordState.backfillPersonalRecordState(db)
            if (convertedWorkoutId != null) {
                dev.bishnoi.forgelog.core.db.repositories.WorkoutReplicas.recomputeActiveRecordOverlay(db, convertedWorkoutId)
            }
        },
        Migration(5) { db -> db.exec(MIGRATION_5_SQL) },
        Migration(6) { db -> db.exec(MIGRATION_6_SQL) },
    )

    /** Applies every pending migration up to [targetVersion], each in its own exclusive transaction. */
    suspend fun runMigrations(db: ForgeDatabase, targetVersion: Int = Int.MAX_VALUE) {
        val currentVersion = db.first("PRAGMA user_version") { it.int(0) } ?: 0

        for (migration in all) {
            if (migration.version <= currentVersion || migration.version > targetVersion) continue

            db.transaction { transaction ->
                migration.up(transaction)
                transaction.exec("PRAGMA user_version = ${migration.version}")
            }
        }
    }
}
