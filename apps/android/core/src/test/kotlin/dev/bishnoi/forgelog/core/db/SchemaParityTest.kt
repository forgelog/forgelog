package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Kotlin-only: a database built from the SQL text found in the React Native sources
 * (schema.ts and index.ts, extracted at test time) has the same sqlite_master as the Kotlin one.
 */
class SchemaParityTest {
    @get:Rule val rule = StoreRule()

    private val mobileSrc = File(System.getProperty("forgelog.mobileSrc") ?: error("forgelog.mobileSrc not set"))

    private fun templateBodies(text: String): List<String> =
        Regex("`([^`]*)`", RegexOption.DOT_MATCHES_ALL).findAll(text).map { it.groupValues[1] }.toList()

    /** Exactly the SQL the TS migrations hand to `execAsync`, in order. */
    private fun tsSchemaScripts(): List<String> {
        val schema = File(mobileSrc, "db/schema.ts").readText()
        val index = File(mobileSrc, "db/index.ts").readText()
        val scripts = mutableListOf(templateBodies(schema.substringAfter("SCHEMA_SQL =")).first())
        // Every `db.execAsync(\`...\`)` inside the migrations array, in source order. Skip ones
        // that interpolate (PRAGMA user_version = ${...}).
        val migrations = index.substringAfter("const migrations").substringBefore("let dbPromise")
        for (match in Regex("db\\.execAsync\\(\\s*`([^`]*)`", RegexOption.DOT_MATCHES_ALL).findAll(migrations)) {
            val body = match.groupValues[1]
            if (!body.contains("\${")) scripts += body
        }
        return scripts
    }

    private suspend fun masterOf(database: ForgeDatabase) = database.all(
        "SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' ORDER BY type, name",
    ) { listOf(it.text(0), it.text(1), it.text(2), it.textOrNull(3)?.replace(Regex("\\s+"), " ")) }

    @Test
    fun `schema built from the TypeScript SQL matches the Kotlin sqlite_master`() = runBlocking {
        val scripts = tsSchemaScripts()
        assertTrue(scripts.size >= 6, "expected the initial schema plus migrations, found ${scripts.size}")

        val reference = Files.createTempFile("forgelog-ts-schema", ".db").toFile()
        val tsDb = ForgeDatabase.open(reference.path, DatabaseConfig(migrateTo = 0))
        try {
            for (script in scripts) tsDb.exec(script)
            // Migration 4 also converts/backfills data, which does not change the schema; the
            // exercise seed is irrelevant to sqlite_master.
            val ts = masterOf(tsDb)
            val kotlin = masterOf(rule.store.database)
            assertTrue(ts.isNotEmpty())
            assertEquals(ts.map { it.take(3) }, kotlin.map { it.take(3) }, "object names differ")
            assertEquals(ts, kotlin)
        } finally {
            tsDb.close()
            for (suffix in listOf("", "-wal", "-shm", "-journal")) Files.deleteIfExists(File(reference.path + suffix).toPath())
        }
    }
}
