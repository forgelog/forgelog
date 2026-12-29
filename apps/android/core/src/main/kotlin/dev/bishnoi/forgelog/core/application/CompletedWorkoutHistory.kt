package dev.bishnoi.forgelog.core.application

import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.model.WorkoutDetail

/** Completed History rename/delete. They preserve local user choices across later merges from the watch. */
class CompletedWorkoutHistoryUseCases(private val store: MobileStore) {
    private fun requireCompleted(workout: WorkoutDetail?): WorkoutDetail {
        check(workout != null && !workout.endedAt.isNullOrEmpty()) { "Completed workout not found" }
        return workout
    }

    suspend fun renameCompletedWorkout(workoutId: String, name: String) {
        store.runInTransaction { tx ->
            requireCompleted(tx.workouts.getDetail(workoutId))
            tx.completedWorkoutHistory.saveNameOverride(workoutId, name)
            tx.workouts.updateName(workoutId, name)
        }
    }

    /** Deletes the workout and recomputes personal records for the exercises it touched. */
    suspend fun deleteCompletedWorkout(workoutId: String) {
        store.runInTransaction { tx ->
            val workout = requireCompleted(tx.workouts.getDetail(workoutId))
            val exerciseIds = workout.exercises.map { it.exerciseId }.distinct()

            tx.completedWorkoutHistory.saveDeletion(workoutId)
            tx.records.clearSetReferencesForWorkout(workoutId)
            tx.workouts.remove(workoutId)
            for (exerciseId in exerciseIds) {
                tx.records.replaceForExercise(exerciseId)
            }
        }
    }
}
