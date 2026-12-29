package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.DataStoreFactory
import dev.bishnoi.forgelog.sync.ProfilePayload
import dev.bishnoi.forgelog.sync.RoutineExercise
import dev.bishnoi.forgelog.sync.RoutineList
import dev.bishnoi.forgelog.sync.RoutinePayload
import dev.bishnoi.forgelog.sync.RoutineRecord
import dev.bishnoi.forgelog.sync.RoutineSet
import dev.bishnoi.forgelog.sync.listEntry
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Real DataStore files in a temp directory, with queued ids and a movable clock. */
class WearRepositoryTestFixture(
    ids: List<String> = emptyList(),
    workoutFileContents: String? = null,
    start: Instant = Instant.parse("2026-07-23T10:00:00Z"),
    val onChanged: () -> Unit = {},
) : AutoCloseable {
    val directory: File = Files.createTempDirectory("wear-repository-test").toFile()
    val workoutFile = File(directory, "workouts.json").apply {
        if (workoutFileContents != null) writeText(workoutFileContents)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queuedIds = ArrayDeque(ids)
    private val generatedId = AtomicInteger()
    val clock = AtomicReference(start)

    val references = ReferenceRepository(
        DataStoreFactory.create(
            serializer = ReferenceStateSerializer,
            scope = scope,
            produceFile = { File(directory, "reference.json") },
        ),
        nowMs = { clock.get().toEpochMilli() },
    )
    val workoutDataStore = DataStoreFactory.create(
        serializer = WorkoutStateSerializer,
        scope = scope,
        produceFile = { workoutFile },
    )
    val store = DataStoreWorkoutStore(workoutDataStore)
    val workouts = WorkoutRepository(
        store = workoutDataStore,
        references = references,
        now = { clock.get() },
        newId = {
            if (queuedIds.isNotEmpty()) queuedIds.removeFirst()
            else "generated-${generatedId.incrementAndGet()}"
        },
        onChanged = onChanged,
    )

    suspend fun seedReferenceState(routines: List<RoutinePayload> = listOf(sampleRoutine())) {
        references.seed(routines)
    }

    override fun close() {
        scope.cancel()
        directory.deleteRecursively()
    }
}

suspend fun ReferenceRepository.seed(routines: List<RoutinePayload> = listOf(sampleRoutine()), publishedAtMs: Long = 1_000) {
    applyList(RoutineList(routines.map { it.listEntry() }, publishedAtMs))
    routines.forEach { applyRoutine(it) }
    applyProfile(ProfilePayload("Jordan", bodyweightKg = 80.0))
}

fun sampleRoutine(id: String = "r1", name: String = "Push Day") = RoutinePayload(
    id = id,
    name = name,
    exercises = listOf(
        RoutineExercise(
            id = "re1-$id",
            exerciseId = "ex1",
            exerciseName = "Bench Press",
            exerciseType = "weight_reps",
            position = 0,
            supersetGroupId = null,
            notes = null,
            sets = listOf(
                RoutineSet("rs1-$id", 0, "normal", targetWeight = 60.0, targetReps = 8),
                RoutineSet("rs2-$id", 1, "normal", targetWeight = 55.0, targetReps = 10),
            ),
        ),
        RoutineExercise(
            id = "re2-$id",
            exerciseId = "ex2",
            exerciseName = "Plank",
            exerciseType = "duration",
            position = 1,
            supersetGroupId = null,
            notes = null,
            sets = listOf(RoutineSet("rs3-$id", 0, "normal", targetDurationSeconds = 45)),
        ),
    ),
    records = listOf(RoutineRecord("ex1", "max_weight", 62.5)),
)
