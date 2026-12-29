package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.RecordScope
import dev.bishnoi.forgelog.core.model.RecordType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * `active_workout_overlay.record_events_json` stores PersonalRecordEvent rows as snake_case JSON
 * objects (the shape JSON.stringify produced for the TS type). These helpers read and write that
 * exact shape so overlay rows written by the RN app stay readable and vice versa.
 */

internal fun PersonalRecordEvent.toJson(): JsonObject = JsonObject(
    linkedMapOf(
        "id" to JsonPrimitive(id),
        "exercise_id" to JsonPrimitive(exerciseId),
        "workout_id" to JsonPrimitive(workoutId),
        "workout_exercise_id" to JsonPrimitive(workoutExerciseId),
        "logged_set_id" to (loggedSetId?.let { JsonPrimitive(it) } ?: JsonNull),
        "record_type" to JsonPrimitive(recordType.wire),
        "scope" to JsonPrimitive(scope.wire),
        "value" to JsonPrimitive(value),
        "achieved_at" to JsonPrimitive(achievedAt),
        "formula_version" to (formulaVersion?.let { JsonPrimitive(it) } ?: JsonNull),
        "created_at" to JsonPrimitive(createdAt),
    ),
)

internal fun recordEventsToJson(events: List<PersonalRecordEvent>): String =
    JsonArray(events.map { it.toJson() }).toString()

private fun JsonElement.stringOrNull(): String? = if (this is JsonNull) null else jsonPrimitive.contentOrNull

internal fun recordEventFromJson(element: JsonElement): PersonalRecordEvent {
    val o = element.jsonObject
    fun required(key: String): String = o.getValue(key).jsonPrimitive.content
    return PersonalRecordEvent(
        id = required("id"),
        exerciseId = required("exercise_id"),
        workoutId = required("workout_id"),
        workoutExerciseId = required("workout_exercise_id"),
        loggedSetId = o["logged_set_id"]?.stringOrNull(),
        recordType = RecordType.fromWire(required("record_type")) ?: throw IllegalStateException("Unknown record_type"),
        scope = RecordScope.fromWire(required("scope")) ?: throw IllegalStateException("Unknown scope"),
        value = o.getValue("value").jsonPrimitive.double,
        achievedAt = required("achieved_at"),
        formulaVersion = o["formula_version"]?.stringOrNull(),
        createdAt = required("created_at"),
    )
}

internal fun recordEventsFromJson(text: String): List<PersonalRecordEvent> =
    RowJson.parseToJsonElement(text).jsonArray.map(::recordEventFromJson)
