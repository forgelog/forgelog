package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.RecordScope
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.SourceRef
import dev.bishnoi.forgelog.core.model.Workout
import dev.bishnoi.forgelog.core.model.WorkoutExercise
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/*
 * Column lists and index-based mappers shared by the repositories. Each *_COLUMNS constant lists
 * the columns in the exact order the matching mapper reads them, so rows are read by index.
 */

private val stringList = ListSerializer(String.serializer())
internal val RowJson = Json

internal fun decodeStringList(text: String?): List<String> =
    if (text.isNullOrEmpty()) emptyList() else RowJson.decodeFromString(stringList, text)

internal fun encodeStringList(values: List<String>): String = RowJson.encodeToString(stringList, values)

internal fun setTypeOf(wire: String): SetType =
    SetType.fromWire(wire) ?: throw IllegalStateException("Unknown set_type: $wire")

internal fun recordTypeOf(wire: String): RecordType =
    RecordType.fromWire(wire) ?: throw IllegalStateException("Unknown record_type: $wire")

internal const val EXERCISE_COLUMNS =
    "id, name, muscle_group, equipment, exercise_type, is_custom, instructions, images, secondary_muscles, created_at"

/** Reads [EXERCISE_COLUMNS] starting at column [offset]. */
internal fun Row.exercise(offset: Int = 0): Exercise = Exercise(
    id = text(offset),
    name = text(offset + 1),
    muscleGroup = text(offset + 2),
    equipment = text(offset + 3),
    exerciseType = requireExerciseType(text(offset + 4)).wire,
    isCustom = long(offset + 5) == 1L,
    instructions = decodeStringList(textOrNull(offset + 6)),
    images = decodeStringList(textOrNull(offset + 7)),
    secondaryMuscles = decodeStringList(textOrNull(offset + 8)),
    createdAt = text(offset + 9),
)

internal const val WORKOUT_COLUMNS =
    "id, routine_id, name, started_at, ended_at, notes, bodyweight_kg, routine_structure_version"

internal fun Row.workout(): Workout = Workout(
    id = text(0),
    routineId = textOrNull(1),
    name = text(2),
    startedAt = text(3),
    endedAt = textOrNull(4),
    notes = textOrNull(5),
    bodyweightKg = doubleOrNull(6),
    routineStructureVersion = intOrNull(7),
)

internal const val WORKOUT_EXERCISE_COLUMNS =
    "id, workout_id, exercise_id, position, source_routine_exercise_id, superset_group_id, exercise_type, notes"

internal fun Row.workoutExercise(): WorkoutExercise = WorkoutExercise(
    id = text(0),
    workoutId = text(1),
    exerciseId = text(2),
    position = int(3),
    sourceRoutineExercise = SourceRef.of(textOrNull(4)),
    supersetGroupId = textOrNull(5),
    exerciseType = text(6),
    notes = textOrNull(7),
)

internal const val LOGGED_SET_COLUMNS =
    "id, workout_exercise_id, position, source_routine_set_id, set_type, weight, reps, " +
        "duration_seconds, distance_meters, rpe, completed, completed_at"

/** Same, qualified for queries that join `logged_sets ls`. */
internal const val LOGGED_SET_COLUMNS_LS =
    "ls.id, ls.workout_exercise_id, ls.position, ls.source_routine_set_id, ls.set_type, ls.weight, ls.reps, " +
        "ls.duration_seconds, ls.distance_meters, ls.rpe, ls.completed, ls.completed_at"

internal fun Row.loggedSet(): LoggedSet = LoggedSet(
    id = text(0),
    workoutExerciseId = text(1),
    position = int(2),
    sourceRoutineSet = SourceRef.of(textOrNull(3)),
    setType = setTypeOf(text(4)),
    weight = doubleOrNull(5),
    reps = intOrNull(6),
    durationSeconds = intOrNull(7),
    distanceMeters = doubleOrNull(8),
    rpe = doubleOrNull(9),
    completed = long(10) == 1L,
    completedAt = textOrNull(11),
)

internal const val PERSONAL_RECORD_COLUMNS = "id, exercise_id, record_type, value, logged_set_id, achieved_at"

internal fun Row.personalRecord(offset: Int = 0): PersonalRecord = PersonalRecord(
    id = text(offset),
    exerciseId = text(offset + 1),
    recordType = recordTypeOf(text(offset + 2)),
    value = double(offset + 3),
    loggedSetId = textOrNull(offset + 4),
    achievedAt = text(offset + 5),
)

internal const val PERSONAL_RECORD_EVENT_COLUMNS =
    "id, exercise_id, workout_id, workout_exercise_id, logged_set_id, record_type, scope, value, " +
        "achieved_at, formula_version, created_at"

internal fun Row.personalRecordEvent(): PersonalRecordEvent = PersonalRecordEvent(
    id = text(0),
    exerciseId = text(1),
    workoutId = text(2),
    workoutExerciseId = text(3),
    loggedSetId = textOrNull(4),
    recordType = recordTypeOf(text(5)),
    scope = RecordScope.fromWire(text(6)) ?: throw IllegalStateException("Unknown scope: ${text(6)}"),
    value = double(7),
    achievedAt = text(8),
    formulaVersion = textOrNull(9),
    createdAt = text(10),
)
