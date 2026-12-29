package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.db.repositories.SyncSnapshot
import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.core.model.RoutineExerciseDetail
import dev.bishnoi.forgelog.core.model.RoutineSet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The snapshot the watch consumes is the persisted row shape serialized with snake_case keys
 * (what JSON.stringify produced for the TS objects), with `personalRecords` and the nested
 * `profile` keyed as in data/contracts/sync.schema.json.
 */

private fun String?.json(): JsonElement = if (this == null) JsonNull else JsonPrimitive(this)

private fun Number?.json(): JsonElement = if (this == null) JsonNull else JsonPrimitive(this)

private fun obj(vararg entries: Pair<String, JsonElement>): JsonObject = JsonObject(linkedMapOf(*entries))

private fun Exercise.toJson(): JsonObject = obj(
    "id" to JsonPrimitive(id),
    "name" to JsonPrimitive(name),
    "muscle_group" to JsonPrimitive(muscleGroup),
    "equipment" to JsonPrimitive(equipment),
    "exercise_type" to JsonPrimitive(exerciseType),
    "is_custom" to JsonPrimitive(isCustom),
    "instructions" to JsonArray(instructions.map(::JsonPrimitive)),
    "images" to JsonArray(images.map(::JsonPrimitive)),
    "secondary_muscles" to JsonArray(secondaryMuscles.map(::JsonPrimitive)),
    "created_at" to JsonPrimitive(createdAt),
)

private fun RoutineSet.toJson(): JsonObject = obj(
    "id" to JsonPrimitive(id),
    "routine_exercise_id" to JsonPrimitive(routineExerciseId),
    "position" to JsonPrimitive(position),
    "set_type" to JsonPrimitive(setType.wire),
    "target_weight" to targetWeight.json(),
    "target_reps" to targetReps.json(),
    "target_duration_seconds" to targetDurationSeconds.json(),
    "target_distance_meters" to targetDistanceMeters.json(),
)

private fun RoutineExerciseDetail.toJson(): JsonObject = obj(
    "id" to JsonPrimitive(id),
    "routine_id" to JsonPrimitive(routineId),
    "exercise_id" to JsonPrimitive(exerciseId),
    "position" to JsonPrimitive(position),
    "superset_group_id" to supersetGroupId.json(),
    "exercise_type" to JsonPrimitive(exerciseType),
    "notes" to notes.json(),
    "exercise" to exercise.toJson(),
    "sets" to JsonArray(sets.map { it.toJson() }),
)

private fun RoutineDetail.toJson(): JsonObject = obj(
    "id" to JsonPrimitive(id),
    "name" to JsonPrimitive(name),
    "notes" to notes.json(),
    "position" to JsonPrimitive(position),
    "created_at" to JsonPrimitive(createdAt),
    "updated_at" to JsonPrimitive(updatedAt),
    "exercises" to JsonArray(exercises.map { it.toJson() }),
)

private fun PersonalRecord.toJson(): JsonObject = obj(
    "id" to JsonPrimitive(id),
    "exercise_id" to JsonPrimitive(exerciseId),
    "record_type" to JsonPrimitive(recordType.wire),
    "value" to JsonPrimitive(value),
    "logged_set_id" to loggedSetId.json(),
    "achieved_at" to JsonPrimitive(achievedAt),
)

/** The snapshot as the JSON object published to the watch. */
fun SyncSnapshot.toJson(): JsonObject = obj(
    "protocol_version" to JsonPrimitive(protocolVersion),
    "routines" to JsonArray(routines.map { it.toJson() }),
    "personalRecords" to JsonArray(personalRecords.map { it.toJson() }),
    "profile" to obj(
        "name" to JsonPrimitive(profile.name),
        "sex" to profile.sex?.wire.json(),
        "birth_date" to profile.birthDate.json(),
        "height_cm" to profile.heightCm.json(),
        "bodyweight_kg" to profile.bodyweightKg.json(),
    ),
)

fun SyncSnapshot.toJsonString(): String = toJson().toString()
