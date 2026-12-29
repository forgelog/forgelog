package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.RoutineSummary
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.exercise
import dev.bishnoi.forgelog.core.db.setTypeOf
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.model.Routine
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.core.model.RoutineExerciseDetail
import dev.bishnoi.forgelog.core.model.RoutineSet
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.NOTES_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.ValidateTextOptions
import dev.bishnoi.forgelog.core.validation.validateText

object Routines {
    private const val ROUTINE_COLUMNS = "id, name, notes, position, created_at, updated_at"

    suspend fun listRoutines(db: DatabaseExecutor): List<Routine> =
        db.all("SELECT $ROUTINE_COLUMNS FROM routines ORDER BY position, created_at") { it.routine() }

    private fun dev.bishnoi.forgelog.core.db.Row.routine(): Routine = Routine(
        id = text(0),
        name = text(1),
        notes = textOrNull(2),
        position = int(3),
        createdAt = text(4),
        updatedAt = text(5),
    )

    suspend fun getRoutineDetail(db: DatabaseExecutor, routineId: String): RoutineDetail? {
        val routine = db.first("SELECT $ROUTINE_COLUMNS FROM routines WHERE id = ?", routineId) { it.routine() }
            ?: return null

        val routineExercises = db.all(
            """SELECT re.id, re.routine_id, re.exercise_id, re.position, re.superset_group_id, re.exercise_type, re.notes,
                      e.id, e.name, e.muscle_group, e.equipment, e.exercise_type, e.is_custom,
                      e.instructions, e.images, e.secondary_muscles, e.created_at
                 FROM routine_exercises re
                 JOIN exercises e ON e.id = re.exercise_id
                WHERE re.routine_id = ?
                ORDER BY re.position""",
            routineId,
        ) { r ->
            RoutineExerciseDetail(
                id = r.text(0),
                routineId = r.text(1),
                exerciseId = r.text(2),
                position = r.int(3),
                supersetGroupId = r.textOrNull(4),
                exerciseType = r.text(5),
                notes = r.textOrNull(6),
                exercise = r.exercise(7),
                sets = emptyList(),
            )
        }

        val routineSets = db.all(
            """SELECT rs.id, rs.routine_exercise_id, rs.position, rs.set_type,
                      rs.target_weight, rs.target_reps, rs.target_duration_seconds, rs.target_distance_meters
                 FROM routine_sets rs
                 JOIN routine_exercises re ON re.id = rs.routine_exercise_id
                WHERE re.routine_id = ?
                ORDER BY re.position, rs.position""",
            routineId,
        ) { r ->
            RoutineSet(
                id = r.text(0),
                routineExerciseId = r.text(1),
                position = r.int(2),
                setType = setTypeOf(r.text(3)),
                targetWeight = r.doubleOrNull(4),
                targetReps = r.intOrNull(5),
                targetDurationSeconds = r.intOrNull(6),
                targetDistanceMeters = r.doubleOrNull(7),
            )
        }
        val setsByExercise = HashMap<String, MutableList<RoutineSet>>()
        for (set in routineSets) setsByExercise.getOrPut(set.routineExerciseId) { ArrayList() }.add(set)

        val exercises = routineExercises.map { exercise ->
            exercise.copy(sets = setsByExercise[exercise.id] ?: emptyList())
        }

        return RoutineDetail(
            id = routine.id,
            name = routine.name,
            notes = routine.notes,
            position = routine.position,
            createdAt = routine.createdAt,
            updatedAt = routine.updatedAt,
            exercises = exercises,
        )
    }

    suspend fun getRoutinesWithSummaries(db: DatabaseExecutor): List<RoutineSummary> {
        val routines = listRoutines(db)
        val rows = db.all(
            """SELECT re.routine_id, e.name
               FROM routine_exercises re
               JOIN exercises e ON e.id = re.exercise_id
               ORDER BY re.routine_id, re.position, e.name""",
        ) { it.text(0) to it.text(1) }

        val names = HashMap<String, MutableList<String>>()
        for ((routineId, name) in rows) names.getOrPut(routineId) { ArrayList() }.add(name)

        return routines.map { routine ->
            val exerciseNames = names[routine.id] ?: emptyList()
            RoutineSummary(
                id = routine.id,
                name = routine.name,
                notes = routine.notes,
                position = routine.position,
                createdAt = routine.createdAt,
                updatedAt = routine.updatedAt,
                exerciseCount = exerciseNames.size,
                exerciseNames = exerciseNames,
            )
        }
    }

    private fun validateRoutineName(name: String): String {
        val (value, error) = validateText(
            name,
            ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Routine name", required = true),
        )
        if (error != null) throw IllegalArgumentException(error)
        return value
    }

    private fun validateRoutineNotes(notes: String?): String? {
        if (notes == null) return null
        val (value, error) = validateText(
            notes,
            ValidateTextOptions(maxLength = NOTES_MAX_LENGTH, fieldLabel = "Notes", multiline = true),
        )
        if (error != null) throw IllegalArgumentException(error)
        return value.ifEmpty { null }
    }

    suspend fun deleteRoutine(db: DatabaseExecutor, routineId: String) {
        db.run("DELETE FROM routines WHERE id = ?", routineId)
    }

    suspend fun saveRoutineDraft(db: DatabaseExecutor, input: SaveRoutineDraftInput): RoutineDetail {
        val validName = validateRoutineName(input.name)
        val validNotes = validateRoutineNotes(input.notes)
        if (input.exercises.isEmpty()) {
            throw IllegalArgumentException("Add at least one exercise before saving.")
        }
        val routineId = input.routineId ?: db.newId()

        if (!input.routineId.isNullOrEmpty()) {
            db.run(
                "UPDATE routines SET name = ?, notes = ?, updated_at = datetime('now') WHERE id = ?",
                validName,
                validNotes,
                routineId,
            )
            db.run("DELETE FROM routine_exercises WHERE routine_id = ?", routineId)
        } else {
            val position = nextRoutinePosition(db)
            db.run(
                "INSERT INTO routines (id, name, notes, position) VALUES (?, ?, ?, ?)",
                routineId,
                validName,
                validNotes,
                position,
            )
        }

        for ((exerciseIndex, exercise) in input.exercises.withIndex()) {
            val catalogType = db.first("SELECT exercise_type FROM exercises WHERE id = ?", exercise.exerciseId) { it.text(0) }
                ?: throw IllegalArgumentException("Exercise not found")
            val exerciseType = requireExerciseType(catalogType).wire
            val routineExerciseId = db.newId()
            db.run(
                """INSERT INTO routine_exercises
                     (id, routine_id, exercise_id, position, superset_group_id, exercise_type, notes)
                   VALUES (?, ?, ?, ?, ?, ?, ?)""",
                routineExerciseId,
                routineId,
                exercise.exerciseId,
                exerciseIndex,
                exercise.supersetGroupId,
                exerciseType,
                exercise.notes,
            )

            for ((setIndex, set) in exercise.sets.withIndex()) {
                db.run(
                    """INSERT INTO routine_sets
                         (id, routine_exercise_id, position, set_type,
                          target_weight, target_reps, target_duration_seconds, target_distance_meters)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                    db.newId(),
                    routineExerciseId,
                    setIndex,
                    set.setType.wire,
                    set.targetWeight,
                    set.targetReps,
                    set.targetDurationSeconds,
                    set.targetDistanceMeters,
                )
            }
        }

        return getRoutineDetail(db, routineId) ?: throw IllegalStateException("Failed to save routine")
    }

    private suspend fun nextRoutinePosition(db: DatabaseExecutor): Int =
        db.first("SELECT COALESCE(MAX(position) + 1, 0) AS next FROM routines") { it.int(0) } ?: 0
}
