package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.PersonalRecordState
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.util.toIsoString
import dev.bishnoi.forgelog.sync.MaterializedExercise
import dev.bishnoi.forgelog.sync.MaterializedWorkout

/** Writes a finished workout into the history tables, replacing an earlier write of the same workout. */
object FinishedWorkoutTree {
    /**
     * Fails (writing nothing that survives the caller's transaction) when the workout has an
     * exercise type this version does not know.
     */
    suspend fun write(db: DatabaseExecutor, workout: MaterializedWorkout) {
        val workoutId = workout.workoutId
        val endedAtMs = requireNotNull(workout.savedEndedAtMs) { "Workout $workoutId is not finished" }
        // Checked first, so an unknown type fails the save before anything is touched.
        for (exercise in workout.exercises) requireExerciseType(exercise.exerciseType)
        val localState = CompletedWorkoutHistory.getCompletedWorkoutLocalState(db, workoutId)
        if (localState?.deleted == true) return
        val routineId = if (!workout.routineId.isNullOrEmpty()) {
            db.first("SELECT id FROM routines WHERE id = ?", workout.routineId) { it.text(0) }
        } else {
            null
        }
        val oldExerciseIds = db.all("SELECT exercise_id FROM workout_exercises WHERE workout_id = ?", workoutId) { it.text(0) }
        db.run(
            """UPDATE personal_records SET logged_set_id = NULL
                WHERE logged_set_id IN (
                  SELECT ls.id FROM logged_sets ls
                  JOIN workout_exercises we ON we.id = ls.workout_exercise_id
                  WHERE we.workout_id = ?
                )""",
            workoutId,
        )
        db.run(
            """INSERT INTO workouts
                 (id, routine_id, name, started_at, ended_at, notes, bodyweight_kg, routine_structure_version)
               VALUES
                 (?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(id) DO UPDATE SET
                 routine_id = excluded.routine_id,
                 name = excluded.name,
                 started_at = excluded.started_at,
                 ended_at = excluded.ended_at,
                 notes = excluded.notes,
                 bodyweight_kg = excluded.bodyweight_kg,
                 routine_structure_version = excluded.routine_structure_version""",
            workoutId,
            routineId,
            localState?.nameOverride ?: workout.name,
            toIsoString(workout.startedAtMs),
            toIsoString(endedAtMs),
            workout.notes,
            workout.bodyweightKg,
            workout.routineStructureVersion,
        )
        db.run("DELETE FROM workout_exercises WHERE workout_id = ?", workoutId)
        for ((exercisePosition, exercise) in workout.exercises.withIndex()) {
            ensureExerciseReference(db, exercise)
            db.run(
                """INSERT INTO workout_exercises
                     (id, workout_id, exercise_id, position, source_routine_exercise_id,
                      superset_group_id, exercise_type, notes)
                   VALUES
                     (?, ?, ?, ?, ?, ?, ?, ?)""",
                exercise.id,
                workoutId,
                exercise.exerciseId,
                exercisePosition,
                exercise.sourceRoutineExerciseId,
                exercise.supersetGroupId,
                requireExerciseType(exercise.exerciseType).wire,
                exercise.notes,
            )
            for ((setPosition, set) in exercise.sets.withIndex()) {
                db.run(
                    """INSERT INTO logged_sets
                         (id, workout_exercise_id, position, source_routine_set_id, set_type,
                          weight, reps, duration_seconds, distance_meters, rpe, completed, completed_at)
                       VALUES
                         (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    set.id,
                    exercise.id,
                    setPosition,
                    set.sourceRoutineSetId,
                    set.setType,
                    set.weight,
                    set.reps,
                    set.durationSeconds,
                    set.distanceMeters,
                    set.rpe,
                    if (set.completed) 1 else 0,
                    set.completedAtMs?.let(::toIsoString),
                )
            }
        }
        val touched = LinkedHashSet<String>()
        touched.addAll(oldExerciseIds)
        touched.addAll(workout.exercises.map { it.exerciseId })
        for (exerciseId in touched) PersonalRecordState.replaceRecordStateForExerciseInDb(db, exerciseId)
    }

    private suspend fun ensureExerciseReference(db: DatabaseExecutor, exercise: MaterializedExercise) {
        db.run(
            """INSERT INTO exercises
                 (id, name, muscle_group, equipment, exercise_type, is_custom,
                  instructions, images, secondary_muscles, is_history_placeholder)
               VALUES
                 (?, ?, 'other', '', ?, 0, '[]', '[]', '[]', 1)
               ON CONFLICT(id) DO NOTHING""",
            exercise.exerciseId,
            exercise.exerciseName,
            requireExerciseType(exercise.exerciseType).wire,
        )
    }
}
