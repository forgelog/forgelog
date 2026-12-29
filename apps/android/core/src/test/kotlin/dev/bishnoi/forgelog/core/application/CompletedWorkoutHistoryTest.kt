package dev.bishnoi.forgelog.core.application

import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.repositories.WorkoutReconciliation
import dev.bishnoi.forgelog.core.db.repositories.WorkoutReplicas
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Port of application/__tests__/completedWorkoutHistory.test.ts. */
class CompletedWorkoutHistoryTest {
    @get:Rule val rule = StoreRule()
    private val db get() = rule.db
    private val useCases by lazy { CompletedWorkoutHistoryUseCases(rule.store) }

    class Finished(val benchId: String, val workoutId: String, val finished: WorkoutReplica)

    private suspend fun finishBenchWorkout(name: String, weight: Double, startedAtMs: Long): Finished {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = name, nowMs = startedAtMs)
        val exercise = WorkoutReplicas.addExerciseToActiveReplica(db, workout.id, bench.id, startedAtMs + 1)
        val set = WorkoutReplicas.addSetToActiveReplica(db, exercise.id, SetType.NORMAL, startedAtMs + 2)
        WorkoutReplicas.updateActiveSetValues(db, set.id, LoggedSetValueUpdate(weight = Opt.Of(weight), reps = Opt.Of(5)), startedAtMs + 3)
        WorkoutReplicas.setActiveSetCompletion(db, set.id, true, startedAtMs + 4)
        val finished = WorkoutReplicas.finishActiveWorkout(db, workout.id, startedAtMs + 100)
        return Finished(bench.id, workout.id, finished)
    }

    private suspend fun replay(finished: WorkoutReplica) = WorkoutReconciliation.applyWatchWorkoutMailbox(
        db,
        WorkoutSyncJson.encodeToJsonElement(WorkoutMailbox.serializer(), WorkoutMailbox(1, finished, null)),
        1200,
    )

    @Test
    fun `a completed workout name edit survives replay of its finished sync snapshot`() = runBlocking {
        val f = finishBenchWorkout("Original name", 100.0, 1000)

        useCases.renameCompletedWorkout(f.workoutId, "User-edited name")
        assertEquals(f.finished, WorkoutReplicas.listAuthoredWorkoutReplicas(db)[0].replica)
        assertEquals(f.finished, WorkoutReplicas.getDesiredPhoneMailbox(db).candidate)
        replay(f.finished)

        assertEquals("User-edited name", WorkoutReplicas.getWorkoutDetailFromReplica(db, f.workoutId)?.name)
    }

    @Test
    fun `a completed workout deletion survives replay of its finished sync snapshot`() = runBlocking {
        val f = finishBenchWorkout("Delete me", 100.0, 1000)

        useCases.deleteCompletedWorkout(f.workoutId)
        assertEquals(f.finished, WorkoutReplicas.listAuthoredWorkoutReplicas(db)[0].replica)
        assertEquals(f.finished, WorkoutReplicas.getDesiredPhoneMailbox(db).candidate)
        replay(f.finished)

        assertNull(WorkoutReplicas.getWorkoutDetailFromReplica(db, f.workoutId))
        assertEquals(f.finished, WorkoutReplicas.listAuthoredWorkoutReplicas(db)[0].replica)
    }

    @Test
    fun `deleting a completed workout recomputes personal records from remaining history`() = runBlocking {
        val first = finishBenchWorkout("Baseline", 100.0, 1000)
        val second = finishBenchWorkout("Later record", 120.0, 2000)

        suspend fun maxWeight() = WorkoutReplicasRecords.maxWeight(db, first.benchId)
        assertEquals(120.0, maxWeight())

        useCases.deleteCompletedWorkout(second.workoutId)

        assertEquals(100.0, maxWeight())
    }
}

private object WorkoutReplicasRecords {
    suspend fun maxWeight(db: dev.bishnoi.forgelog.core.db.DatabaseExecutor, exerciseId: String): Double? =
        dev.bishnoi.forgelog.core.db.repositories.PersonalRecords.getRecordsForExercise(db, exerciseId)
            .firstOrNull { it.recordType == RecordType.MAX_WEIGHT }?.value
}
