package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.support.TestDb
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals

class MigrationsTest {
    private suspend fun ForgeDatabase.userVersion() = first("PRAGMA user_version") { it.int(0) }!!

    @Test
    fun `a new database is created at the newest version`() = runBlocking<Unit> {
        val file = TestDb.tempFile()
        val db = ForgeDatabase.open(file.path)
        try {
            assertEquals(Migrations.all.last().version, db.userVersion())
        } finally {
            db.close()
            TestDb.deleteDatabase(file)
        }
    }

    @Test
    fun `only pending migrations run, in order, each recorded in user_version`() = runBlocking<Unit> {
        val file = TestDb.tempFile()
        val db = ForgeDatabase.open(file.path)
        try {
            val ran = mutableListOf<Int>()
            val next = Migrations.all + listOf(
                Migration(2) { it.exec("CREATE TABLE added_later (id TEXT PRIMARY KEY)"); ran += 2 },
                Migration(3) { it.exec("ALTER TABLE added_later ADD COLUMN note TEXT"); ran += 3 },
            )

            Migrations.runMigrations(db, next)
            Migrations.runMigrations(db, next)

            assertEquals(listOf(2, 3), ran)
            assertEquals(3, db.userVersion())
        } finally {
            db.close()
            TestDb.deleteDatabase(file)
        }
    }

    @Test
    fun `a failing migration changes nothing and leaves the version alone`() = runBlocking<Unit> {
        val file = TestDb.tempFile()
        val db = ForgeDatabase.open(file.path)
        try {
            val broken = Migrations.all + Migration(2) { it.exec("CREATE TABLE half (id TEXT)"); error("boom") }

            runCatching { Migrations.runMigrations(db, broken) }

            assertEquals(1, db.userVersion())
            assertEquals(0, db.all("SELECT name FROM sqlite_master WHERE name = 'half'") { it.text(0) }.size)
        } finally {
            db.close()
            TestDb.deleteDatabase(file)
        }
    }
}
