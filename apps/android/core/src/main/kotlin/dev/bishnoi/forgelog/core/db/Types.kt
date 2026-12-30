package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.domain.SaveReadyRoutineDraft
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.sync.Writer

/**
 * A partial-update field: [Unset] leaves the column alone, [Of] writes the value (which may be
 * null for nullable columns). This is the Kotlin form of "key present in the TS patch object".
 */
sealed interface Opt<out T> {
    data object Unset : Opt<Nothing>

    data class Of<out T>(val value: T) : Opt<T>
}

/** Runs [action] with the wrapped value when this is [Opt.Of] (even if the value is null). */
internal inline fun <T> Opt<T>.ifSet(action: (T) -> Unit) {
    if (this is Opt.Of<T>) action(value)
}

internal fun <T> Opt<T>.isSet(): Boolean = this is Opt.Of<T>

data class LoggedSetValueUpdate(
    val setType: Opt<SetType> = Opt.Unset,
    val weight: Opt<Double?> = Opt.Unset,
    val reps: Opt<Int?> = Opt.Unset,
    val durationSeconds: Opt<Int?> = Opt.Unset,
    val distanceMeters: Opt<Double?> = Opt.Unset,
    val rpe: Opt<Double?> = Opt.Unset,
)

data class ExerciseFilters(
    val muscleGroup: String? = null,
    val equipment: String? = null,
    val search: String? = null,
)

enum class ThemeMode(val wire: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromWire(value: String): ThemeMode? = entries.firstOrNull { it.wire == value }
    }
}

enum class Sex(val wire: String) {
    MALE("male"),
    FEMALE("female"),
    PREFER_NOT_TO_SAY("prefer_not_to_say"),
    ;

    companion object {
        fun fromWire(value: String): Sex? = entries.firstOrNull { it.wire == value }
    }
}

data class Profile(
    val name: String,
    val themeMode: ThemeMode,
    val sex: Sex?,
    val birthDate: String?,
    val heightCm: Double?,
    val bodyweightKg: Double?,
)

data class ProfileUpdate(
    val name: Opt<String> = Opt.Unset,
    val sex: Opt<Sex?> = Opt.Unset,
    val birthDate: Opt<String?> = Opt.Unset,
    val heightCm: Opt<Double?> = Opt.Unset,
)

data class OnboardingProfile(
    val name: String,
    val bodyweightKg: Double? = null,
)

enum class MeasurementDimension(val wire: String) {
    MASS("mass"),
    PERCENTAGE("percentage"),
    LENGTH("length"),
    ;

    companion object {
        fun fromWire(value: String): MeasurementDimension =
            entries.firstOrNull { it.wire == value } ?: throw IllegalStateException("Unknown dimension: $value")
    }
}

data class CurrentMeasurementValue(
    val id: String,
    val canonicalValue: Double,
    val measuredAt: String,
    val notes: String?,
)

data class CurrentMeasurement(
    val id: String,
    val name: String,
    val dimension: MeasurementDimension,
    /** `kg`, `%` or `cm`. */
    val canonicalUnit: String,
    val position: Int,
    val current: CurrentMeasurementValue?,
)

data class MeasurementValueInput(
    val measurementTypeId: String,
    val canonicalValue: Double,
    val notes: String? = null,
)

data class RecordMeasurementsInput(
    val measuredAt: String,
    val values: List<MeasurementValueInput>,
)

/** One workout in progress, for choosing which to keep. */
data class ActiveWorkoutSummary(
    val id: String,
    val name: String,
    val startedAtMs: Long,
    val startedOn: Writer,
    val completedSets: Int,
)

data class RoutineSummary(
    val id: String,
    val name: String,
    val notes: String?,
    val position: Int,
    val createdAt: String,
    val updatedAt: String,
    val exerciseCount: Int,
    val exerciseNames: List<String>,
)

data class SaveRoutineSetInput(
    val setType: SetType,
    val targetWeight: Double?,
    val targetReps: Int?,
    val targetDurationSeconds: Int?,
    val targetDistanceMeters: Double?,
)

data class SaveRoutineExerciseInput(
    val exerciseId: String,
    val supersetGroupId: String? = null,
    val exerciseType: String,
    val notes: String?,
    val sets: List<SaveRoutineSetInput>,
)

data class SaveRoutineDraftInput(
    val routineId: String? = null,
    val name: String,
    val notes: String? = null,
    val exercises: List<SaveRoutineExerciseInput>,
)

/** A draft built by the domain layer (e.g. from a finished workout) is saved with the same shape. */
fun SaveReadyRoutineDraft.toSaveInput(): SaveRoutineDraftInput = SaveRoutineDraftInput(
    routineId = routineId,
    name = name,
    notes = notes,
    exercises = exercises.map { exercise ->
        SaveRoutineExerciseInput(
            exerciseId = exercise.exerciseId,
            supersetGroupId = exercise.supersetGroupId,
            exerciseType = exercise.exerciseType,
            notes = exercise.notes,
            sets = exercise.sets.map { set ->
                SaveRoutineSetInput(
                    setType = set.setType,
                    targetWeight = set.targetWeight,
                    targetReps = set.targetReps,
                    targetDurationSeconds = set.targetDurationSeconds,
                    targetDistanceMeters = set.targetDistanceMeters,
                )
            },
        )
    },
)

data class ExerciseHistoryEntry(
    val workoutId: String,
    val workoutName: String,
    val startedAt: String,
    val exerciseType: String,
    val sets: List<LoggedSet>,
    val recordEvents: List<PersonalRecordEvent>,
)

data class LoggedSetRecordContext(
    val workoutExerciseId: String,
    /** The raw `completed` column (0 or 1). */
    val completed: Int,
)

data class ReplacedRecordState(
    val currentRecords: List<PersonalRecord>,
    val events: List<PersonalRecordEvent>,
)

/** A personal record joined with its exercise name (TS `PersonalRecord & { exercise_name }`). */
data class ExerciseRecordRow(
    val record: PersonalRecord,
    val exerciseName: String,
)

data class CompletedWorkoutLocalState(
    val nameOverride: String?,
    val deleted: Boolean,
)
