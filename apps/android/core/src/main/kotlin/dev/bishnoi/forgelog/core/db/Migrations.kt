package dev.bishnoi.forgelog.core.db

internal class Migration(val version: Int, val up: suspend (DatabaseExecutor) -> Unit)

/**
 * Versioned schema changes, tracked in `PRAGMA user_version`. Version 1 is the whole schema as of
 * launch; add later changes as new entries at the end, never by editing a shipped one.
 */
internal object Migrations {
    val all: List<Migration> = listOf(
        Migration(1) { db -> db.exec(SCHEMA_SQL) },
    )

    /** Applies every pending migration of [migrations], each in its own exclusive transaction. */
    suspend fun runMigrations(db: ForgeDatabase, migrations: List<Migration> = all) {
        val currentVersion = db.first("PRAGMA user_version") { it.int(0) } ?: 0

        for (migration in migrations) {
            if (migration.version <= currentVersion) continue

            db.transaction { transaction ->
                migration.up(transaction)
                transaction.exec("PRAGMA user_version = ${migration.version}")
            }
        }
    }
}
