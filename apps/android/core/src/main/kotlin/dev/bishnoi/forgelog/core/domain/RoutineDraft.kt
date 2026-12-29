package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.NOTES_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.ValidateTextOptions
import dev.bishnoi.forgelog.core.validation.validateText

typealias DraftExercise = Exercise

/** Draft state while editing a routine. `routineId == null` means a new routine. */
data class RoutineDraft(
    val routineId: String? = null,
    val name: String,
    val notes: String,
    val exercises: List<RoutineExerciseDraft>,
)

data class RoutineExerciseDraft(
    val localId: String,
    val persistedId: String? = null,
    val exerciseId: String,
    val supersetGroupId: String?,
    val exercise: DraftExercise,
    val exerciseType: String,
    val notes: String?,
    val sets: List<RoutineSetDraft>,
)

data class RoutineSetDraft(
    val localId: String,
    val persistedId: String? = null,
    val setType: SetType,
    val targetWeight: Double?,
    val targetReps: Int?,
    val targetDurationSeconds: Int?,
    val targetDistanceMeters: Double?,
)

data class SaveReadyRoutineSet(
    val setType: SetType,
    val targetWeight: Double?,
    val targetReps: Int?,
    val targetDurationSeconds: Int?,
    val targetDistanceMeters: Double?,
)

data class SaveReadyRoutineExercise(
    val exerciseId: String,
    val supersetGroupId: String?,
    val exerciseType: String,
    val notes: String?,
    val sets: List<SaveReadyRoutineSet>,
)

data class SaveReadyRoutineDraft(
    val routineId: String? = null,
    val name: String,
    val notes: String?,
    val exercises: List<SaveReadyRoutineExercise>,
)

data class RoutineDraftValidation(
    val name: String?,
    val notes: String?,
    val exercises: String?,
)

sealed interface RoutineDraftValidationResult {
    val errors: RoutineDraftValidation

    /** TS `ok` discriminant. */
    val ok: Boolean

    data class Valid(
        val value: SaveReadyRoutineDraft,
        override val errors: RoutineDraftValidation,
    ) : RoutineDraftValidationResult {
        override val ok: Boolean get() = true
    }

    data class Invalid(override val errors: RoutineDraftValidation) : RoutineDraftValidationResult {
        override val ok: Boolean get() = false
    }
}

fun createEmptyRoutineDraft(): RoutineDraft = RoutineDraft(name = "", notes = "", exercises = emptyList())

fun routineDetailToDraft(detail: RoutineDetail, makeLocalId: () -> String): RoutineDraft = RoutineDraft(
    routineId = detail.id,
    name = detail.name,
    notes = detail.notes ?: "",
    exercises = detail.exercises.map { exercise ->
        RoutineExerciseDraft(
            localId = makeLocalId(),
            persistedId = exercise.id,
            exerciseId = exercise.exerciseId,
            supersetGroupId = exercise.supersetGroupId,
            exercise = exercise.exercise.copy(),
            exerciseType = exercise.exerciseType,
            notes = exercise.notes,
            sets = exercise.sets.map { set ->
                RoutineSetDraft(
                    localId = makeLocalId(),
                    persistedId = set.id,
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

fun workoutDetailToRoutineDraft(detail: WorkoutDetail, makeLocalId: () -> String): RoutineDraft = RoutineDraft(
    name = detail.name,
    notes = detail.notes ?: "",
    exercises = detail.exercises.map { exercise ->
        RoutineExerciseDraft(
            localId = makeLocalId(),
            exerciseId = exercise.exerciseId,
            supersetGroupId = exercise.supersetGroupId,
            exercise = exercise.exercise.copy(),
            exerciseType = exercise.exerciseType,
            notes = exercise.notes,
            sets = exercise.sets.map { set ->
                RoutineSetDraft(
                    localId = makeLocalId(),
                    setType = set.setType,
                    targetWeight = set.weight,
                    targetReps = set.reps,
                    targetDurationSeconds = set.durationSeconds,
                    targetDistanceMeters = set.distanceMeters,
                )
            },
        )
    },
)

fun addExerciseToDraft(draft: RoutineDraft, exercise: DraftExercise, makeLocalId: () -> String): RoutineDraft =
    draft.copy(
        exercises = draft.exercises + RoutineExerciseDraft(
            localId = makeLocalId(),
            exerciseId = exercise.id,
            supersetGroupId = null,
            exercise = exercise.copy(),
            exerciseType = exercise.exerciseType,
            notes = null,
            sets = emptyList(),
        ),
    )

fun removeExerciseFromDraft(draft: RoutineDraft, localId: String): RoutineDraft =
    draft.copy(exercises = draft.exercises.filter { it.localId != localId })

fun moveExerciseInDraft(draft: RoutineDraft, index: Int, delta: Int): RoutineDraft {
    val target = index + delta
    if (target < 0 || target >= draft.exercises.size) return draft
    val exercises = draft.exercises.toMutableList()
    // JS destructuring swap: an out-of-range `index` yields undefined entries; here it throws.
    val moved = exercises[index]
    exercises[index] = exercises[target]
    exercises[target] = moved
    return draft.copy(exercises = exercises)
}

fun addSetToDraft(draft: RoutineDraft, exerciseLocalId: String, makeLocalId: () -> String): RoutineDraft =
    updateExercise(draft, exerciseLocalId) { exercise ->
        val last = exercise.sets.lastOrNull()
        exercise.copy(
            sets = exercise.sets + RoutineSetDraft(
                localId = makeLocalId(),
                setType = last?.setType ?: SetType.NORMAL,
                targetWeight = last?.targetWeight,
                targetReps = last?.targetReps,
                targetDurationSeconds = last?.targetDurationSeconds,
                targetDistanceMeters = last?.targetDistanceMeters,
            ),
        )
    }

fun removeSetFromDraft(draft: RoutineDraft, exerciseLocalId: String, setLocalId: String): RoutineDraft =
    updateExercise(draft, exerciseLocalId) { exercise ->
        exercise.copy(sets = exercise.sets.filter { it.localId != setLocalId })
    }

fun updateDraftName(draft: RoutineDraft, name: String): RoutineDraft = draft.copy(name = name)

fun updateDraftNotes(draft: RoutineDraft, notes: String): RoutineDraft = draft.copy(notes = notes)

/**
 * Applies a parsed text input to a set. Rejected input leaves the draft untouched. Integer
 * fields (reps, duration) are `Int` here, so a whole number above [Int.MAX_VALUE] (which TS
 * would store) is also treated as rejected.
 */
fun updateDraftSetField(
    draft: RoutineDraft,
    exerciseLocalId: String,
    setLocalId: String,
    field: ExerciseTypeFieldDescriptor,
    raw: String,
): RoutineDraft {
    val parsed = parseSetFieldValue(field, raw)
    val value: Double? = when (parsed) {
        ParsedNumber.Rejected -> return draft
        ParsedNumber.Cleared -> null
        is ParsedNumber.Value -> parsed.value
    }
    val intValue: Int? = value?.let {
        if (field.parser == FieldParser.INTEGER) {
            if (it > Int.MAX_VALUE) return draft
            it.toInt()
        } else {
            null
        }
    }
    return updateExercise(draft, exerciseLocalId) { exercise ->
        exercise.copy(
            sets = exercise.sets.map { set ->
                if (set.localId != setLocalId) {
                    set
                } else {
                    when (field.key) {
                        SetFieldKey.WEIGHT -> set.copy(targetWeight = value)
                        SetFieldKey.REPS -> set.copy(targetReps = intValue)
                        SetFieldKey.DURATION -> set.copy(targetDurationSeconds = intValue)
                        SetFieldKey.DISTANCE -> set.copy(targetDistanceMeters = value)
                    }
                }
            },
        )
    }
}

fun validateRoutineDraft(draft: RoutineDraft): RoutineDraftValidationResult {
    val nameResult = validateText(
        draft.name,
        ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Routine name", required = true),
    )
    val notesResult = validateText(
        draft.notes,
        ValidateTextOptions(maxLength = NOTES_MAX_LENGTH, fieldLabel = "Notes", multiline = true),
    )
    val errors = RoutineDraftValidation(
        name = nameResult.error,
        notes = notesResult.error,
        exercises = if (draft.exercises.isEmpty()) "Add at least one exercise before saving." else null,
    )

    if (errors.name != null || errors.notes != null || errors.exercises != null) {
        return RoutineDraftValidationResult.Invalid(errors)
    }

    return RoutineDraftValidationResult.Valid(
        errors = errors,
        value = SaveReadyRoutineDraft(
            routineId = draft.routineId,
            name = nameResult.value,
            notes = emptyToNull(notesResult.value),
            exercises = draft.exercises.map { exercise ->
                SaveReadyRoutineExercise(
                    exerciseId = exercise.exerciseId,
                    supersetGroupId = exercise.supersetGroupId,
                    exerciseType = exercise.exerciseType,
                    notes = exercise.notes,
                    sets = exercise.sets.map { set ->
                        SaveReadyRoutineSet(
                            setType = set.setType,
                            targetWeight = set.targetWeight,
                            targetReps = set.targetReps,
                            targetDurationSeconds = set.targetDurationSeconds,
                            targetDistanceMeters = set.targetDistanceMeters,
                        )
                    },
                )
            },
        ),
    )
}

/** TS `notes || null`: an empty string becomes null. */
private fun emptyToNull(notes: String): String? = notes.ifEmpty { null }

private fun updateExercise(
    draft: RoutineDraft,
    exerciseLocalId: String,
    update: (RoutineExerciseDraft) -> RoutineExerciseDraft,
): RoutineDraft = draft.copy(
    exercises = draft.exercises.map { if (it.localId == exerciseLocalId) update(it) else it },
)
