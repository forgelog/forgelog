package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.CompletedWorkoutLocalState
import dev.bishnoi.forgelog.core.db.DatabaseExecutor

object CompletedWorkoutHistory {
    suspend fun getCompletedWorkoutLocalState(db: DatabaseExecutor, workoutId: String): CompletedWorkoutLocalState? =
        db.first(
            """SELECT name_override, deleted
                 FROM completed_workout_local_state
                WHERE workout_id = ?""",
            workoutId,
        ) { CompletedWorkoutLocalState(nameOverride = it.textOrNull(0), deleted = it.long(1) == 1L) }

    suspend fun saveCompletedWorkoutNameOverride(db: DatabaseExecutor, workoutId: String, name: String) {
        db.run(
            """INSERT INTO completed_workout_local_state (workout_id, name_override, deleted)
               VALUES (?, ?, 0)
               ON CONFLICT(workout_id) DO UPDATE SET name_override = excluded.name_override
               WHERE completed_workout_local_state.deleted = 0""",
            workoutId,
            name,
        )
    }

    suspend fun saveCompletedWorkoutDeletion(db: DatabaseExecutor, workoutId: String) {
        db.run(
            """INSERT INTO completed_workout_local_state (workout_id, name_override, deleted)
               VALUES (?, NULL, 1)
               ON CONFLICT(workout_id) DO UPDATE SET name_override = NULL, deleted = 1""",
            workoutId,
        )
    }
}
