package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.EXERCISE_COLUMNS
import dev.bishnoi.forgelog.core.db.ExerciseFilters
import dev.bishnoi.forgelog.core.db.exercise
import dev.bishnoi.forgelog.core.model.Exercise

object Exercises {
    suspend fun listExercises(db: DatabaseExecutor, filters: ExerciseFilters = ExerciseFilters()): List<Exercise> {
        val where = ArrayList<String>()
        val args = ArrayList<Any?>()
        where.add("is_history_placeholder = 0")

        if (!filters.muscleGroup.isNullOrEmpty()) {
            where.add("muscle_group = ?")
            args.add(filters.muscleGroup)
        }
        if (!filters.equipment.isNullOrEmpty()) {
            where.add("equipment = ?")
            args.add(filters.equipment)
        }
        if (!filters.search.isNullOrEmpty()) {
            where.add("name LIKE ?")
            args.add("%${filters.search}%")
        }

        val clause = "WHERE ${where.joinToString(" AND ")}"
        return db.all(
            "SELECT $EXERCISE_COLUMNS FROM exercises $clause ORDER BY name COLLATE NOCASE",
            *args.toTypedArray(),
        ) { it.exercise() }
    }

    suspend fun getExercise(db: DatabaseExecutor, exerciseId: String): Exercise? =
        db.first("SELECT $EXERCISE_COLUMNS FROM exercises WHERE id = ?", exerciseId) { it.exercise() }

    /** Batched [getExercise]: one query for many ids; ids with no row are simply absent from the map. */
    suspend fun getExercisesById(db: DatabaseExecutor, ids: Collection<String>): Map<String, Exercise> {
        if (ids.isEmpty()) return emptyMap()
        val result = HashMap<String, Exercise>(ids.size * 2)
        for (chunk in ids.distinct().chunked(500)) {
            val placeholders = chunk.joinToString(",") { "?" }
            for (exercise in db.all(
                "SELECT $EXERCISE_COLUMNS FROM exercises WHERE id IN ($placeholders)",
                *chunk.toTypedArray(),
            ) { it.exercise() }) {
                result[exercise.id] = exercise
            }
        }
        return result
    }

    suspend fun listMuscleGroups(db: DatabaseExecutor): List<String> = db.all(
        """SELECT DISTINCT muscle_group FROM exercises
            WHERE is_history_placeholder = 0
            ORDER BY muscle_group""",
    ) { it.text(0) }

    suspend fun listEquipment(db: DatabaseExecutor): List<String> = db.all(
        """SELECT DISTINCT equipment FROM exercises
            WHERE is_history_placeholder = 0
            ORDER BY equipment""",
    ) { it.text(0) }
}
