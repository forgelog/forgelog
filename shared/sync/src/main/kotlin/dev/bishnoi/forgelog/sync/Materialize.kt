package dev.bishnoi.forgelog.sync

data class MaterializedSet(
    val id: String,
    val sourceRoutineSetId: String?,
    val position: Int,
    val setType: String,
    val weight: Double?,
    val reps: Int?,
    val durationSeconds: Int?,
    val distanceMeters: Double?,
    val rpe: Double?,
    val completed: Boolean,
    val completedAtMs: Long?,
)

data class MaterializedExercise(
    val id: String,
    val exerciseId: String,
    val exerciseName: String,
    val exerciseType: String,
    val sourceRoutineExerciseId: String?,
    val position: Int,
    val supersetGroupId: String?,
    val notes: String?,
    val sets: List<MaterializedSet>,
)

data class MaterializedWorkout(
    val workoutId: String,
    val startedAtMs: Long,
    val lifecycle: Lifecycle,
    val routineId: String?,
    val routineStructureVersion: Long?,
    val name: String,
    val notes: String?,
    val bodyweightKg: Double?,
    val exercises: List<MaterializedExercise>,
    /** For a finished workout: the later of `ended_at_ms` and the last completed set. Null otherwise. */
    val savedEndedAtMs: Long?,
)

/** What the UI and the history database use: live entries only, ordered by position then id. */
fun WorkoutRecord.materialize(): MaterializedWorkout {
    val live = exercises.filterIsInstance<ExerciseEntry.Live>()
        .sortedWith(compareBy({ it.position.value }, { it.id }))
        .map { exercise ->
            MaterializedExercise(
                id = exercise.id,
                exerciseId = exercise.exerciseId,
                exerciseName = exercise.exerciseName,
                exerciseType = exercise.exerciseType,
                sourceRoutineExerciseId = exercise.sourceRoutineExerciseId,
                position = exercise.position.value,
                supersetGroupId = exercise.supersetGroupId.value,
                notes = exercise.notes.value,
                sets = exercise.sets.filterIsInstance<SetEntry.Live>()
                    .sortedWith(compareBy({ it.position.value }, { it.id }))
                    .map { set ->
                        MaterializedSet(
                            id = set.id,
                            sourceRoutineSetId = set.sourceRoutineSetId,
                            position = set.position.value,
                            setType = set.setType.value,
                            weight = set.weight.value,
                            reps = set.reps.value,
                            durationSeconds = set.durationSeconds.value,
                            distanceMeters = set.distanceMeters.value,
                            rpe = set.rpe.value,
                            completed = set.completion.value.completed,
                            completedAtMs = set.completion.value.completedAtMs,
                        )
                    },
            )
        }
    val state = lifecycle.value
    val savedEnd = (state as? Lifecycle.Finished)?.let { finished ->
        val lastCompleted = live.flatMap { it.sets }.mapNotNull { it.completedAtMs }.maxOrNull()
        maxOf(finished.endedAtMs, lastCompleted ?: finished.endedAtMs)
    }
    return MaterializedWorkout(
        workoutId = workoutId,
        startedAtMs = startedAtMs,
        lifecycle = state,
        routineId = fields.routineId.value,
        routineStructureVersion = fields.routineStructureVersion.value,
        name = fields.name.value,
        notes = fields.notes.value,
        bodyweightKg = fields.bodyweightKg.value,
        exercises = live,
        savedEndedAtMs = savedEnd,
    )
}
