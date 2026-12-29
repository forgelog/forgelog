package dev.bishnoi.forgelog.core.model

/**
 * Origin pointer of a workout row back to the routine row it was started from.
 *
 * The TypeScript model has `source_routine_exercise_id?: string | null`, and structure
 * diffing distinguishes a missing key ([Absent], legacy data) from an explicit `null`
 * ([None], the item was added during the workout) from a pointer ([Id]).
 */
sealed interface SourceRef {
    /** The key was not present on the row (legacy shape). */
    data object Absent : SourceRef

    /** Explicit SQL NULL: this item has no routine origin. */
    data object None : SourceRef

    data class Id(val value: String) : SourceRef

    companion object {
        /** Mapping for rows read from SQLite, where the column always exists. */
        fun of(value: String?): SourceRef = if (value == null) None else Id(value)
    }
}

/** Common read view over a logged set / routine-free set values, used for formatting. */
interface SetLike {
    val weight: Double?
    val reps: Int?
    val durationSeconds: Int?
    val distanceMeters: Double?
}

/** Plain [SetLike] value holder. */
data class SetValues(
    override val weight: Double? = null,
    override val reps: Int? = null,
    override val durationSeconds: Int? = null,
    override val distanceMeters: Double? = null,
) : SetLike

data class Exercise(
    val id: String,
    val name: String,
    val muscleGroup: String,
    val equipment: String,
    val exerciseType: String,
    val isCustom: Boolean,
    val instructions: List<String>,
    val images: List<String>,
    val secondaryMuscles: List<String>,
    val createdAt: String,
)

data class Routine(
    val id: String,
    val name: String,
    val notes: String?,
    val position: Int,
    val createdAt: String,
    val updatedAt: String,
)

data class RoutineExercise(
    val id: String,
    val routineId: String,
    val exerciseId: String,
    val position: Int,
    val supersetGroupId: String?,
    val exerciseType: String,
    val notes: String?,
)

data class RoutineSet(
    val id: String,
    val routineExerciseId: String,
    val position: Int,
    val setType: SetType,
    val targetWeight: Double?,
    val targetReps: Int?,
    val targetDurationSeconds: Int?,
    val targetDistanceMeters: Double?,
)

data class Workout(
    val id: String,
    val routineId: String?,
    val name: String,
    /** ISO-8601 UTC with milliseconds, e.g. `2026-07-22T08:00:00.000Z`. */
    val startedAt: String,
    val endedAt: String?,
    val notes: String?,
    val bodyweightKg: Double?,
    val routineStructureVersion: Int? = null,
)

data class WorkoutExercise(
    val id: String,
    val workoutId: String,
    val exerciseId: String,
    val position: Int,
    val sourceRoutineExercise: SourceRef = SourceRef.Absent,
    val supersetGroupId: String?,
    val exerciseType: String,
    val notes: String?,
)

data class LoggedSet(
    val id: String,
    val workoutExerciseId: String,
    val position: Int,
    val sourceRoutineSet: SourceRef = SourceRef.Absent,
    val setType: SetType,
    override val weight: Double?,
    override val reps: Int?,
    override val durationSeconds: Int?,
    override val distanceMeters: Double?,
    val rpe: Double?,
    val completed: Boolean,
    val completedAt: String?,
) : SetLike

data class PersonalRecord(
    val id: String,
    val exerciseId: String,
    val recordType: RecordType,
    val value: Double,
    val loggedSetId: String?,
    val achievedAt: String,
)

data class PersonalRecordEvent(
    val id: String,
    val exerciseId: String,
    val workoutId: String,
    val workoutExerciseId: String,
    val loggedSetId: String?,
    val recordType: RecordType,
    val scope: RecordScope,
    val value: Double,
    val achievedAt: String,
    val formulaVersion: String?,
    val createdAt: String,
)

// Composite shapes returned by detail queries (flattened, as in the TS intersection types).
data class RoutineExerciseDetail(
    val id: String,
    val routineId: String,
    val exerciseId: String,
    val position: Int,
    val supersetGroupId: String?,
    val exerciseType: String,
    val notes: String?,
    val exercise: Exercise,
    val sets: List<RoutineSet>,
)

data class RoutineDetail(
    val id: String,
    val name: String,
    val notes: String?,
    val position: Int,
    val createdAt: String,
    val updatedAt: String,
    val exercises: List<RoutineExerciseDetail>,
)

data class WorkoutExerciseDetail(
    val id: String,
    val workoutId: String,
    val exerciseId: String,
    val position: Int,
    val sourceRoutineExercise: SourceRef = SourceRef.Absent,
    val supersetGroupId: String?,
    val exerciseType: String,
    val notes: String?,
    val exercise: Exercise,
    val sets: List<LoggedSet>,
)

data class WorkoutDetail(
    val id: String,
    val routineId: String?,
    val name: String,
    val startedAt: String,
    val endedAt: String?,
    val notes: String?,
    val bodyweightKg: Double?,
    val routineStructureVersion: Int? = null,
    val exercises: List<WorkoutExerciseDetail>,
)
