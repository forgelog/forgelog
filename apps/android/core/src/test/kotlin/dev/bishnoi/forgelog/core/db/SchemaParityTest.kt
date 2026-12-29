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
 * The schema of databases already on users' devices: `shipped-schema` holds the SQL of the released
 * React Native app (up to version 6). Never edit those files. A later migration needs its own
 * numbered script here.
 */
class SchemaParityTest {
    @get:Rule val rule = StoreRule()

    /** One file per script, in the order the migrations ran them. */
    private fun shippedScripts(): List<String> = generateSequence(1) { it + 1 }
        .map { javaClass.classLoader.getResource("shipped-schema/%02d.sql.txt".format(it)) }
        .takeWhile { it != null }
        .map { it!!.readText() }
        .toList()

    private suspend fun masterOf(database: ForgeDatabase) = database.all(
        "SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' ORDER BY type, name",
    ) { listOf(it.text(0), it.text(1), it.text(2), it.textOrNull(3)?.replace(Regex("\\s+"), " ")) }

    @Test
    fun `schema built from the shipped SQL matches the Kotlin sqlite_master`() = runBlocking {
        val scripts = shippedScripts()
        assertTrue(scripts.size >= 6, "expected the initial schema plus migrations, found ${scripts.size}")

        val reference = Files.createTempFile("forgelog-shipped-schema", ".db").toFile()
        val shippedDb = ForgeDatabase.open(reference.path, DatabaseConfig(migrateTo = 0))
        try {
            for (script in scripts) shippedDb.exec(script)
            // Migration 4 also converts/backfills data, which does not change the schema; the
            // exercise seed is irrelevant to sqlite_master.
            val shipped = masterOf(shippedDb)
            val kotlin = masterOf(rule.store.database)
            assertTrue(shipped.isNotEmpty())
            assertEquals(shipped.map { it.take(3) }, kotlin.map { it.take(3) }, "object names differ")
            assertEquals(shipped, kotlin)
        } finally {
            shippedDb.close()
            for (suffix in listOf("", "-wal", "-shm", "-journal")) Files.deleteIfExists(File(reference.path + suffix).toPath())
        }
    }
}
