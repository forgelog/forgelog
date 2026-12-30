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
import dev.bishnoi.forgelog.core.sync.WorkoutSyncSignal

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
 * signals the sync engine so the watch gets the change.
 */
class ActiveWorkoutUseCases(
    private val store: MobileStore,
    private val signal: WorkoutSyncSignal,
) {
    suspend fun completeSet(setId: String, exerciseId: String): CompleteSetResult {
        val result = store.runInTransaction { tx ->
            tx.activeWorkouts.workoutOfSet(setId) ?: return@runInTransaction CompleteSetResult(emptyList(), emptyList())
            val workoutId = tx.activeWorkouts.setSetCompletion(setId, true)
            val overlay = tx.activeWorkouts.recomputeRecordOverlay(workoutId, setId)
            CompleteSetResult(overlay.improvedRecords, overlay.recordEvents)
        }
        signal.signalPublisher()
        return result
    }

    suspend fun uncompleteSet(setId: String, exerciseId: String) {
        store.runInTransaction { tx ->
            tx.activeWorkouts.workoutOfSet(setId) ?: return@runInTransaction
            val workoutId = tx.activeWorkouts.setSetCompletion(setId, false)
            tx.activeWorkouts.recomputeRecordOverlay(workoutId)
        }
        signal.signalPublisher()
    }

    suspend fun updateSetAndRecomputeRecords(
        setId: String,
        exerciseId: String,
        fields: LoggedSetValueUpdate,
    ): List<PersonalRecordEvent> {
        store.runInTransaction { tx ->
            tx.activeWorkouts.workoutOfSet(setId) ?: return@runInTransaction
            val workoutId = tx.activeWorkouts.updateSetValues(setId, fields)
            tx.activeWorkouts.recomputeRecordOverlay(workoutId)
        }
        signal.signalPublisher()
        return emptyList()
    }

    suspend fun deleteSet(setId: String, exerciseId: String) {
        store.runInTransaction { tx ->
            tx.activeWorkouts.workoutOfSet(setId) ?: return@runInTransaction
            val workoutId = tx.activeWorkouts.removeSet(setId)
            tx.activeWorkouts.recomputeRecordOverlay(workoutId)
        }
        signal.signalPublisher()
    }

    suspend fun deleteExerciseFromWorkout(workoutExerciseId: String, exerciseId: String) {
        store.runInTransaction { tx ->
            tx.activeWorkouts.workoutOfExercise(workoutExerciseId) ?: return@runInTransaction
            val workoutId = tx.activeWorkouts.removeExercise(workoutExerciseId)
            tx.activeWorkouts.recomputeRecordOverlay(workoutId)
        }
        signal.signalPublisher()
    }

    suspend fun discardWorkout(workoutId: String) {
        store.runInTransaction { tx -> tx.activeWorkouts.discard(workoutId) }
        signal.signalPublisher()
    }

    /** Discards one of two active workouts. Does nothing and returns false unless both are still active. */
    suspend fun discardInFavourOf(discardedId: String, keptId: String): Boolean {
        val discarded = store.runInTransaction { tx ->
            val active = tx.activeWorkouts.listActive().map { it.id }
            val bothActive = discardedId in active && keptId in active
            if (bothActive) tx.activeWorkouts.discard(discardedId)
            bothActive
        }
        signal.signalPublisher()
        return discarded
    }

    suspend fun startOrResumeWorkout(routineId: String? = null): StartOrResumeResult {
        val result = store.runInTransaction { tx ->
            val existing = tx.activeWorkouts.getActive()
            if (existing != null) {
                StartOrResumeResult(existing, resumed = true)
            } else {
                StartOrResumeResult(tx.activeWorkouts.start(routineId = routineId), resumed = false)
            }
        }
        signal.signalPublisher()
        return result
    }

    suspend fun addExerciseToWorkout(workoutId: String, exerciseId: String): WorkoutExercise {
        val result = store.runInTransaction { tx -> tx.activeWorkouts.addExercise(workoutId, exerciseId) }
        signal.signalPublisher()
        return result
    }

    suspend fun addSetToWorkout(workoutExerciseId: String): LoggedSet {
        val result = store.runInTransaction { tx -> tx.activeWorkouts.addSet(workoutExerciseId) }
        signal.signalPublisher()
        return result
    }

    suspend fun moveExerciseInWorkout(workoutExerciseId: String, delta: Int) {
        store.runInTransaction { tx -> tx.activeWorkouts.moveExercise(workoutExerciseId, delta) }
        signal.signalPublisher()
    }

    suspend fun getActiveWorkoutRecordEvents(workoutId: String): List<PersonalRecordEvent> =
        store.runInTransaction { tx -> tx.activeWorkouts.getRecordEvents(workoutId) }

    suspend fun getWorkoutFinishPlan(workoutId: String): WorkoutFinishPlan = store.runInTransaction { tx ->
        val workout = tx.activeWorkouts.getDetail(workoutId) ?: throw IllegalStateException("Workout not found")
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
            val workout = tx.activeWorkouts.getDetail(workoutId) ?: throw IllegalStateException("Workout not found")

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
                    check(!sourceRoutineId.isNullOrEmpty()) { "Workout has no source routine" }
                    check(workout.routineStructureVersion == 1) { "Routine structure provenance unavailable" }
                    val routine = tx.routines.getDetail(sourceRoutineId)
                        ?: throw IllegalStateException("Source routine not found")
                    val saved = tx.routines.saveDraft(
                        buildRoutineDraftFromWorkout(workout, RoutineDraftTarget.ExistingRoutine(routine)).toSaveInput(),
                    )
                    savedRoutineId = saved.id
                }
                WorkoutFinishAction.FinishOnly -> Unit
            }

            tx.activeWorkouts.finish(workoutId)
            savedRoutineId
        }
        signal.signalPublisher()
        return routineId
    }
}
