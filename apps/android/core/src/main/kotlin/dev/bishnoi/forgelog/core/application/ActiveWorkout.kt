package dev.bishnoi.forgelog.core.application

import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.db.toSaveInput
import dev.bishnoi.forgelog.core.domain.RoutineDraftTarget
import dev.bishnoi.forgelog.core.domain.RoutineStructureChange
import dev.bishnoi.forgelog.core.domain.buildRoutineDraftFromWorkout
import dev.bishnoi.forgelog.core.domain.findRoutineStructureChanges
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.Workout
import dev.bishnoi.forgelog.core.model.WorkoutExercise
import dev.bishnoi.forgelog.core.sync.WorkoutMailboxSignal

sealed interface WorkoutFinishPlan {
    data class Freestyle(val suggestedName: String) : WorkoutFinishPlan

    data class RoutineUnchanged(val routineName: String) : WorkoutFinishPlan

    data class RoutineUpdateUnavailable(val routineName: String) : WorkoutFinishPlan

    data class RoutineChanged(val routineName: String, val changes: List<RoutineStructureChange>) : WorkoutFinishPlan
}

sealed interface WorkoutFinishAction {
    data object FinishOnly : WorkoutFinishAction

    data class CreateRoutine(val name: String) : WorkoutFinishAction

    data object UpdateRoutine : WorkoutFinishAction
}

data class CompleteSetResult(
    val improvedRecords: List<PersonalRecord>,
    val recordEvents: List<PersonalRecordEvent>,
)

data class StartOrResumeResult(val workout: Workout, val resumed: Boolean)

/**
 * Invariant-preserving active-workout use cases. Each mutation runs in one transaction and then
 * signals the watch publisher so the durable desired mailbox is pushed.
 */
class ActiveWorkoutUseCases(
    private val store: MobileStore,
    private val signal: WorkoutMailboxSignal,
) {
    suspend fun completeSet(setId: String, exerciseId: String): CompleteSetResult {
        val result = store.runInTransaction { tx ->
            val active = tx.workoutReplicas.getActive() ?: return@runInTransaction CompleteSetResult(emptyList(), emptyList())
            tx.workoutReplicas.setSetCompletion(setId, true)
            val overlay = tx.workoutReplicas.recomputeRecordOverlay(active.id, setId)
            CompleteSetResult(overlay.improvedRecords, overlay.recordEvents)
        }
        signal.signalPublisher()
        return result
    }

    suspend fun uncompleteSet(setId: String, exerciseId: String) {
        store.runInTransaction { tx ->
            val active = tx.workoutReplicas.getActive() ?: return@runInTransaction
            tx.workoutReplicas.setSetCompletion(setId, false)
            tx.workoutReplicas.recomputeRecordOverlay(active.id)
        }
        signal.signalPublisher()
    }

    suspend fun updateSetAndRecomputeRecords(
        setId: String,
        exerciseId: String,
        fields: LoggedSetValueUpdate,
    ): List<PersonalRecordEvent> {
        val result = store.runInTransaction { tx ->
            val active = tx.workoutReplicas.getActive() ?: return@runInTransaction emptyList<PersonalRecordEvent>()
            tx.workoutReplicas.updateSetValues(setId, fields)
            tx.workoutReplicas.recomputeRecordOverlay(active.id)
            emptyList()
        }
        signal.signalPublisher()
        return result
    }

    suspend fun deleteSet(setId: String, exerciseId: String) {
        store.runInTransaction { tx ->
            val active = tx.workoutReplicas.getActive() ?: return@runInTransaction
            tx.workoutReplicas.removeSet(setId)
            tx.workoutReplicas.recomputeRecordOverlay(active.id)
        }
        signal.signalPublisher()
    }

    suspend fun deleteExerciseFromWorkout(workoutExerciseId: String, exerciseId: String) {
        store.runInTransaction { tx ->
            val active = tx.workoutReplicas.getActive() ?: return@runInTransaction
            tx.workoutReplicas.removeExercise(workoutExerciseId)
            tx.workoutReplicas.recomputeRecordOverlay(active.id)
        }
        signal.signalPublisher()
    }

    suspend fun discardWorkout(workoutId: String) {
        store.runInTransaction { tx -> tx.workoutReplicas.discard(workoutId) }
        signal.signalPublisher()
    }

    suspend fun startOrResumeWorkout(routineId: String? = null): StartOrResumeResult {
        val result = store.runInTransaction { tx ->
            val existing = tx.workoutReplicas.getActive()
            if (existing != null) {
                StartOrResumeResult(existing, resumed = true)
            } else {
                StartOrResumeResult(tx.workoutReplicas.start(routineId = routineId), resumed = false)
            }
        }
        signal.signalPublisher()
        return result
    }

    suspend fun addExerciseToWorkout(workoutId: String, exerciseId: String): WorkoutExercise {
        val result = store.runInTransaction { tx -> tx.workoutReplicas.addExercise(workoutId, exerciseId) }
        signal.signalPublisher()
        return result
    }

    suspend fun addSetToWorkout(workoutExerciseId: String): LoggedSet {
        val result = store.runInTransaction { tx -> tx.workoutReplicas.addSet(workoutExerciseId) }
        signal.signalPublisher()
        return result
    }

    suspend fun moveExerciseInWorkout(workoutExerciseId: String, delta: Int) {
        store.runInTransaction { tx -> tx.workoutReplicas.moveExercise(workoutExerciseId, delta) }
        signal.signalPublisher()
    }

    suspend fun getActiveWorkoutRecordEvents(workoutId: String): List<PersonalRecordEvent> =
        store.runInTransaction { tx -> tx.workoutReplicas.getRecordEvents(workoutId) }

    suspend fun getWorkoutFinishPlan(workoutId: String): WorkoutFinishPlan = store.runInTransaction { tx ->
        val workout = tx.workoutReplicas.getDetail(workoutId) ?: throw IllegalStateException("Workout not found")
        fun freestyle() = WorkoutFinishPlan.Freestyle(if (workout.name == "Workout") "" else workout.name)

        val routineId = workout.routineId
        if (routineId.isNullOrEmpty()) return@runInTransaction freestyle()

        val routine = tx.routines.getDetail(routineId) ?: return@runInTransaction freestyle()
        if (workout.routineStructureVersion != 1) {
            return@runInTransaction WorkoutFinishPlan.RoutineUpdateUnavailable(routine.name)
        }
        val changes = findRoutineStructureChanges(routine, workout)
        if (changes.isNotEmpty()) {
            WorkoutFinishPlan.RoutineChanged(routine.name, changes)
        } else {
            WorkoutFinishPlan.RoutineUnchanged(routine.name)
        }
    }

    /** Finishes the workout, optionally creating or updating a routine from it, atomically. Returns the saved routine id, if any. */
    suspend fun finishWorkoutWithRoutineAction(workoutId: String, action: WorkoutFinishAction): String? {
        val routineId = store.runInTransaction { tx ->
            val workout = tx.workoutReplicas.getDetail(workoutId) ?: throw IllegalStateException("Workout not found")

            var savedRoutineId: String? = null
            when (action) {
                is WorkoutFinishAction.CreateRoutine -> {
                    val saved = tx.routines.saveDraft(
                        buildRoutineDraftFromWorkout(workout, RoutineDraftTarget.NewRoutine(action.name)).toSaveInput(),
                    )
                    savedRoutineId = saved.id
                }
                WorkoutFinishAction.UpdateRoutine -> {
                    val sourceRoutineId = workout.routineId
                    if (sourceRoutineId.isNullOrEmpty()) throw IllegalStateException("Workout has no source routine")
                    if (workout.routineStructureVersion != 1) {
                        throw IllegalStateException("Routine structure provenance unavailable")
                    }
                    val routine = tx.routines.getDetail(sourceRoutineId)
                        ?: throw IllegalStateException("Source routine not found")
                    val saved = tx.routines.saveDraft(
                        buildRoutineDraftFromWorkout(workout, RoutineDraftTarget.ExistingRoutine(routine)).toSaveInput(),
                    )
                    savedRoutineId = saved.id
                }
                WorkoutFinishAction.FinishOnly -> Unit
            }

            tx.workoutReplicas.finish(workoutId)
            savedRoutineId
        }
        signal.signalPublisher()
        return routineId
    }
}
