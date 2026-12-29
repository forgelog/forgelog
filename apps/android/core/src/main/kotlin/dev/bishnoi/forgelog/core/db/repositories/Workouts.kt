package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.EXERCISE_COLUMNS
import dev.bishnoi.forgelog.core.db.ExerciseHistoryEntry
import dev.bishnoi.forgelog.core.db.LOGGED_SET_COLUMNS
import dev.bishnoi.forgelog.core.db.LOGGED_SET_COLUMNS_LS
import dev.bishnoi.forgelog.core.db.LoggedSetRecordContext
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.PERSONAL_RECORD_EVENT_COLUMNS
import dev.bishnoi.forgelog.core.db.WORKOUT_COLUMNS
import dev.bishnoi.forgelog.core.db.WORKOUT_EXERCISE_COLUMNS
import dev.bishnoi.forgelog.core.db.exercise
import dev.bishnoi.forgelog.core.db.loggedSet
import dev.bishnoi.forgelog.core.db.nowMs
import dev.bishnoi.forgelog.core.db.personalRecordEvent
import dev.bishnoi.forgelog.core.db.workout
import dev.bishnoi.forgelog.core.db.workoutExercise
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.Workout
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.model.WorkoutExercise
import dev.bishnoi.forgelog.core.model.WorkoutExerciseDetail
import dev.bishnoi.forgelog.core.util.toIsoString

/** Normalized-table workout operations (history reads and the legacy mutable-workout primitives). */
object Workouts {
    /**
     * Creates a new active workout and returns its persisted workout row. Snapshots the profile's
     * bodyweight and, when [routineId] is given, copies the routine's ordered exercises, types,
     * notes, superset groups and set targets so the workout stays independent of later edits.
     */
    suspend fun startWorkout(db: DatabaseExecutor, routineId: String? = null, name: String? = null): Workout {
        val workoutId = db.newId()
        val startedAt = toIsoString(db.nowMs())

        val routine = if (!routineId.isNullOrEmpty()) Routines.getRoutineDetail(db, routineId) else null
        val workoutName = name ?: routine?.name ?: "Workout"
        val bodyweight = db.first("SELECT bodyweight_kg FROM profile WHERE id = 0") { it.doubleOrNull(0) }

        db.run(
            """INSERT INTO workouts
                 (id, routine_id, name, started_at, bodyweight_kg, routine_structure_version)
               VALUES
                 (?, ?, ?, ?, ?, ?)""",
            workoutId,
            routineId,
            workoutName,
            startedAt,
            bodyweight,
            if (routine != null) 1 else null,
        )

        if (routine != null) {
            for (re in routine.exercises) {
                val weId = db.newId()
                db.run(
                    """INSERT INTO workout_exercises
                         (id, workout_id, exercise_id, position, source_routine_exercise_id,
                          superset_group_id, exercise_type, notes)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                    weId,
                    workoutId,
                    re.exerciseId,
                    re.position,
                    re.id,
                    re.supersetGroupId,
                    // Snapshot the routine exercise type so later routine/catalog edits never rewrite this logged workout.
                    requireExerciseType(re.exerciseType).wire,
                    re.notes,
                )
                for (s in re.sets) {
                    db.run(
                        """INSERT INTO logged_sets
                             (id, workout_exercise_id, position, source_routine_set_id, set_type,
                              weight, reps, duration_seconds, distance_meters, completed)
                           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)""",
                        db.newId(),
                        weId,
                        s.position,
                        s.id,
                        s.setType.wire,
                        s.targetWeight,
                        s.targetReps,
                        s.targetDurationSeconds,
                        s.targetDistanceMeters,
                    )
                }
            }
        }

        return db.first("SELECT $WORKOUT_COLUMNS FROM workouts WHERE id = ?", workoutId) { it.workout() }
            ?: throw IllegalStateException("Failed to start workout")
    }

    /** Returns the most recently started workout that has not been finished, or null. */
    suspend fun getActiveWorkout(db: DatabaseExecutor): Workout? =
        db.first("SELECT $WORKOUT_COLUMNS FROM workouts WHERE ended_at IS NULL ORDER BY started_at DESC LIMIT 1") {
            it.workout()
        }

    /**
     * Loads a workout with its ordered exercises, catalog metadata and ordered logged sets.
     * Exercises whose catalog row is missing are omitted. Null when the workout does not exist.
     * (Two queries regardless of the number of exercises; same result as per-exercise lookups.)
     */
    suspend fun getWorkoutDetail(db: DatabaseExecutor, workoutId: String): WorkoutDetail? {
        val workout = db.first("SELECT $WORKOUT_COLUMNS FROM workouts WHERE id = ?", workoutId) { it.workout() }
            ?: return null

        val workoutExercises = db.all(
            """SELECT ${qualified("we", WORKOUT_EXERCISE_COLUMNS)}, ${qualified("e", EXERCISE_COLUMNS)}
                 FROM workout_exercises we
                 LEFT JOIN exercises e ON e.id = we.exercise_id
                WHERE we.workout_id = ?
                ORDER BY we.position""",
            workoutId,
        ) { r ->
            val base = r.workoutExercise()
            val exercise = if (r.isNull(8)) null else r.exercise(8)
            base to exercise
        }

        val setsByExercise = HashMap<String, MutableList<LoggedSet>>()
        for (set in db.all(
            """SELECT $LOGGED_SET_COLUMNS_LS
                 FROM logged_sets ls
                 JOIN workout_exercises we ON we.id = ls.workout_exercise_id
                WHERE we.workout_id = ?
                ORDER BY we.position, ls.position""",
            workoutId,
        ) { it.loggedSet() }) {
            setsByExercise.getOrPut(set.workoutExerciseId) { ArrayList() }.add(set)
        }

        val exercises = ArrayList<WorkoutExerciseDetail>(workoutExercises.size)
        for ((we, exercise) in workoutExercises) {
            if (exercise == null) continue
            exercises.add(
                WorkoutExerciseDetail(
                    id = we.id,
                    workoutId = we.workoutId,
                    exerciseId = we.exerciseId,
                    position = we.position,
                    sourceRoutineExercise = we.sourceRoutineExercise,
                    supersetGroupId = we.supersetGroupId,
                    exerciseType = we.exerciseType,
                    notes = we.notes,
                    exercise = exercise,
                    sets = setsByExercise[we.id] ?: emptyList(),
                ),
            )
        }

        return WorkoutDetail(
            id = workout.id,
            routineId = workout.routineId,
            name = workout.name,
            startedAt = workout.startedAt,
            endedAt = workout.endedAt,
            notes = workout.notes,
            bodyweightKg = workout.bodyweightKg,
            routineStructureVersion = workout.routineStructureVersion,
            exercises = exercises,
        )
    }

    /** Prefixes every column of a comma-separated list with `alias.`. */
    private fun qualified(alias: String, columns: String): String =
        columns.split(',').joinToString(", ") { "$alias.${it.trim()}" }

    /**
     * Ordered sets from the latest completed workout-exercise row for an exercise, excluding a
     * given workout. Empty when no earlier completed workout exists.
     */
    suspend fun getPreviousExerciseSets(db: DatabaseExecutor, exerciseId: String, excludeWorkoutId: String): List<LoggedSet> {
        val weId = db.first(
            """SELECT we.id AS we_id
                 FROM workout_exercises we
                 JOIN workouts w ON w.id = we.workout_id
                WHERE we.exercise_id = ?1 AND w.id != ?2 AND w.ended_at IS NOT NULL
                ORDER BY w.started_at DESC
                LIMIT 1""",
            exerciseId,
            excludeWorkoutId,
        ) { it.text(0) } ?: return emptyList()
        return db.all(
            "SELECT $LOGGED_SET_COLUMNS FROM logged_sets WHERE workout_exercise_id = ? ORDER BY position",
            weId,
        ) { it.loggedSet() }
    }

    private class HistoryRow(
        val weId: String,
        val workoutId: String,
        val workoutName: String,
        val startedAt: String,
        val exerciseType: String,
    )

    /**
     * Complete workout history for one exercise, newest workout first. If the exercise appears in
     * several blocks of one workout their sets are folded into one entry.
     */
    suspend fun listExerciseHistory(db: DatabaseExecutor, exerciseId: String): List<ExerciseHistoryEntry> {
        val workoutExercises = db.all(
            """SELECT we.id AS we_id, w.id AS workout_id, w.name AS workout_name, w.started_at, we.exercise_type
                 FROM workout_exercises we
                 JOIN workouts w ON w.id = we.workout_id
                WHERE we.exercise_id = ? AND w.ended_at IS NOT NULL
                ORDER BY w.started_at DESC, we.position""",
            exerciseId,
        ) { HistoryRow(it.text(0), it.text(1), it.text(2), it.text(3), it.text(4)) }
        val recordEvents = db.all(
            """SELECT $PERSONAL_RECORD_EVENT_COLUMNS FROM personal_record_events
                WHERE exercise_id = ?
                ORDER BY achieved_at, record_type""",
            exerciseId,
        ) { it.personalRecordEvent() }
        val sets = db.all(
            """SELECT $LOGGED_SET_COLUMNS_LS
                 FROM logged_sets ls
                 JOIN workout_exercises we ON we.id = ls.workout_exercise_id
                 JOIN workouts w ON w.id = we.workout_id
                WHERE we.exercise_id = ? AND w.ended_at IS NOT NULL
                ORDER BY w.started_at DESC, we.position, ls.position""",
            exerciseId,
        ) { it.loggedSet() }

        val eventsByWorkout = LinkedHashMap<String, MutableList<PersonalRecordEvent>>()
        for (event in recordEvents) eventsByWorkout.getOrPut(event.workoutId) { ArrayList() }.add(event)
        val setsByWorkoutExercise = HashMap<String, MutableList<LoggedSet>>()
        for (set in sets) setsByWorkoutExercise.getOrPut(set.workoutExerciseId) { ArrayList() }.add(set)
        val exercisesByWorkout = LinkedHashMap<String, MutableList<HistoryRow>>()
        for (row in workoutExercises) exercisesByWorkout.getOrPut(row.workoutId) { ArrayList() }.add(row)

        return exercisesByWorkout.values.map { group ->
            val first = group[0]
            ExerciseHistoryEntry(
                workoutId = first.workoutId,
                workoutName = first.workoutName,
                startedAt = first.startedAt,
                exerciseType = requireExerciseType(first.exerciseType).wire,
                sets = group.flatMap { setsByWorkoutExercise[it.weId] ?: emptyList() },
                recordEvents = eventsByWorkout[first.workoutId] ?: emptyList(),
            )
        }
    }

    /** Appends an exercise to a workout and returns the new row. Throws when the catalog exercise is missing. */
    suspend fun addExerciseToWorkout(db: DatabaseExecutor, workoutId: String, exerciseId: String): WorkoutExercise {
        val newId = db.newId()
        val next = db.first(
            "SELECT COALESCE(MAX(position) + 1, 0) AS next FROM workout_exercises WHERE workout_id = ?",
            workoutId,
        ) { it.int(0) }
        val catalogType = db.first("SELECT exercise_type FROM exercises WHERE id = ?", exerciseId) { it.text(0) }
            ?: throw IllegalArgumentException("Exercise not found")
        db.run(
            """INSERT INTO workout_exercises (id, workout_id, exercise_id, position, exercise_type)
               VALUES (?, ?, ?, ?, ?)""",
            newId,
            workoutId,
            exerciseId,
            next ?: 0,
            requireExerciseType(catalogType).wire,
        )
        return db.first("SELECT $WORKOUT_EXERCISE_COLUMNS FROM workout_exercises WHERE id = ?", newId) {
            it.workoutExercise()
        } ?: throw IllegalStateException("Failed to add exercise to workout")
    }

    /** Moves one exercise by a single position; boundary moves are no-ops. Positions are normalized after a move. */
    suspend fun moveWorkoutExercise(db: DatabaseExecutor, workoutExerciseId: String, delta: Int) {
        val workoutId = db.first("SELECT workout_id FROM workout_exercises WHERE id = ?", workoutExerciseId) { it.text(0) }
            ?: throw IllegalArgumentException("Workout exercise not found")

        val exercises = db.all(
            "SELECT id FROM workout_exercises WHERE workout_id = ? ORDER BY position, id",
            workoutId,
        ) { it.text(0) }.toMutableList()
        val currentIndex = exercises.indexOf(workoutExerciseId)
        val targetIndex = currentIndex + delta
        if (currentIndex < 0 || targetIndex < 0 || targetIndex >= exercises.size) return

        val moved = exercises[currentIndex]
        exercises[currentIndex] = exercises[targetIndex]
        exercises[targetIndex] = moved
        for ((position, id) in exercises.withIndex()) {
            db.run("UPDATE workout_exercises SET position = ? WHERE id = ?", position, id)
        }
    }

    /** Appends an incomplete set (default `normal`) to a workout exercise and returns it. */
    suspend fun addSet(db: DatabaseExecutor, workoutExerciseId: String, setType: SetType = SetType.NORMAL): LoggedSet {
        val newId = db.newId()
        val next = db.first(
            "SELECT COALESCE(MAX(position) + 1, 0) AS next FROM logged_sets WHERE workout_exercise_id = ?",
            workoutExerciseId,
        ) { it.int(0) }
        db.run(
            """INSERT INTO logged_sets (id, workout_exercise_id, position, set_type, completed)
               VALUES (?, ?, ?, ?, 0)""",
            newId,
            workoutExerciseId,
            next ?: 0,
            setType.wire,
        )
        return db.first("SELECT $LOGGED_SET_COLUMNS FROM logged_sets WHERE id = ?", newId) { it.loggedSet() }
            ?: throw IllegalStateException("Failed to add set")
    }

    /** The occurrence id and raw completion flag needed before mutating a logged set. */
    suspend fun getLoggedSetRecordContext(db: DatabaseExecutor, loggedSetId: String): LoggedSetRecordContext? =
        db.first(
            """SELECT workout_exercise_id, completed
                 FROM logged_sets
                WHERE id = ?""",
            loggedSetId,
        ) { LoggedSetRecordContext(it.text(0), it.int(1)) }

    /** Partially updates a logged set's editable values; only set fields are written. */
    suspend fun updateLoggedSetValues(db: DatabaseExecutor, loggedSetId: String, fields: LoggedSetValueUpdate) {
        val assignments = ArrayList<String>()
        val args = ArrayList<Any?>()
        fun add(column: String, value: Opt<Any?>) {
            if (value is Opt.Of) {
                assignments.add("$column = ?")
                args.add(value.value)
            }
        }
        val setType = fields.setType
        add("set_type", if (setType is Opt.Of) Opt.Of(setType.value.wire) else Opt.Unset)
        add("weight", fields.weight)
        add("reps", fields.reps)
        add("duration_seconds", fields.durationSeconds)
        add("distance_meters", fields.distanceMeters)
        add("rpe", fields.rpe)
        if (assignments.isEmpty()) return

        args.add(loggedSetId)
        db.run("UPDATE logged_sets SET ${assignments.joinToString(", ")} WHERE id = ?", *args.toTypedArray())
    }

    /**
     * Changes a logged set's completion state keeping its timestamp consistent: completing an
     * already-completed set preserves the timestamp; clearing removes it; completing again records a new one.
     */
    suspend fun setLoggedSetCompletion(db: DatabaseExecutor, loggedSetId: String, completed: Boolean) {
        val completedAt = if (completed) toIsoString(db.nowMs()) else null
        db.run(
            """UPDATE logged_sets
                  SET completed = ?1,
                      completed_at = CASE
                        WHEN ?1 = 0 THEN NULL
                        WHEN completed = 0 OR completed_at IS NULL THEN ?2
                        ELSE completed_at
                      END
                WHERE id = ?3""",
            if (completed) 1 else 0,
            completedAt,
            loggedSetId,
        )
    }

    suspend fun deleteLoggedSet(db: DatabaseExecutor, loggedSetId: String) {
        db.run("DELETE FROM logged_sets WHERE id = ?", loggedSetId)
    }

    suspend fun deleteWorkoutExercise(db: DatabaseExecutor, workoutExerciseId: String) {
        db.run("DELETE FROM workout_exercises WHERE id = ?", workoutExerciseId)
    }

    /** Whether any exercise in a workout contains a completed set. */
    fun hasCompletedSet(exercises: List<List<Boolean>>): Boolean = exercises.any { sets -> sets.any { it } }

    fun hasCompletedSet(workout: WorkoutDetail): Boolean =
        workout.exercises.any { exercise -> exercise.sets.any { it.completed } }

    /** Marks a workout complete by recording the current time in `ended_at`. */
    suspend fun finishWorkout(db: DatabaseExecutor, workoutId: String) {
        db.run("UPDATE workouts SET ended_at = ? WHERE id = ?", toIsoString(db.nowMs()), workoutId)
    }

    suspend fun updateWorkoutName(db: DatabaseExecutor, workoutId: String, name: String) {
        db.run("UPDATE workouts SET name = ? WHERE id = ?", name, workoutId)
    }

    suspend fun deleteWorkout(db: DatabaseExecutor, workoutId: String) {
        db.run("DELETE FROM workouts WHERE id = ?", workoutId)
    }

    /** Completed workouts in reverse chronological order. */
    suspend fun listWorkouts(db: DatabaseExecutor): List<Workout> =
        db.all("SELECT $WORKOUT_COLUMNS FROM workouts WHERE ended_at IS NOT NULL ORDER BY started_at DESC") {
            it.workout()
        }
}
