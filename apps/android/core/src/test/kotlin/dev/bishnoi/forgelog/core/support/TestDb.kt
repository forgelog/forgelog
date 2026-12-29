package dev.bishnoi.forgelog.core.support

import dev.bishnoi.forgelog.core.db.DatabaseConfig
import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.ExerciseSeedProvider
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.model.Exercise
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import java.io.File
import java.io.InputStreamReader
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Clock

/** The bundled catalog, read in place from apps/mobile/src/db (see core/build.gradle.kts). */
val TestSeedProvider: ExerciseSeedProvider = ExerciseSeedProvider {
    InputStreamReader(
        TestDb::class.java.classLoader.getResourceAsStream("exercises.seed.json")
            ?: error("Missing exercises.seed.json test resource"),
        Charsets.UTF_8,
    )
}

object TestDb {
    private val template: File by lazy {
        val file = Files.createTempFile("forgelog-template", ".db").toFile()
        file.deleteOnExit()
        runBlocking { MobileStore.open(file.path, TestSeedProvider).close() }
        file
    }

    /** A fresh, migrated and seeded database file (copied from a pre-seeded template). */
    fun freshFile(): File {
        val file = Files.createTempFile("forgelog-test", ".db").toFile()
        Files.copy(template.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return file
    }

    fun tempFile(): File = Files.createTempFile("forgelog-test", ".db").toFile().also { it.delete() }

    fun deleteDatabase(file: File) {
        for (suffix in listOf("", "-wal", "-shm", "-journal")) Files.deleteIfExists(File(file.path + suffix).toPath())
    }
}

/** Per-test database (the Kotlin counterpart of `resetDbForTests` + `getDb`). */
class StoreRule(private val clock: Clock? = null) : ExternalResource() {
    private lateinit var file: File
    lateinit var store: MobileStore
        private set

    val db: DatabaseExecutor get() = store.database

    override fun before() {
        file = TestDb.freshFile()
        store = runBlocking {
            MobileStore.open(file.path, TestSeedProvider, if (clock != null) DatabaseConfig(clock = clock) else DatabaseConfig())
        }
    }

    override fun after() {
        store.close()
        TestDb.deleteDatabase(file)
    }

    /** Test-fixture access to a seeded catalog exercise (TS `seededExercise`). */
    suspend fun seededExercise(name: String): Exercise =
        store.exercises.list(dev.bishnoi.forgelog.core.db.ExerciseFilters(search = name)).firstOrNull { it.name == name }
            ?: error("Missing seed exercise: $name")

    suspend fun setWorkoutTimestamps(workoutId: String, startedAt: String, endedAt: String) {
        db.run("UPDATE workouts SET started_at = ?, ended_at = ? WHERE id = ?", startedAt, endedAt, workoutId)
    }
}

/** Shorthand for a partial set update. */
fun setValues(weight: Double? = null, reps: Int? = null): LoggedSetValueUpdate =
    LoggedSetValueUpdate(weight = Opt.Of(weight), reps = Opt.Of(reps))

/** Opens a store at an old schema version (TS `openDbAtVersionForTests`). Call `migrateToLatest()` to upgrade. */
suspend fun openStoreAtVersion(file: File, version: Int): MobileStore =
    MobileStore.open(file.path, DatabaseConfig(migrateTo = version, seedExercises = TestSeedProvider))
