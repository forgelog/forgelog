package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.domain.normalizeExerciseType
import dev.bishnoi.forgelog.core.model.ActiveLoggedSet
import dev.bishnoi.forgelog.core.model.ActiveWorkoutBody
import dev.bishnoi.forgelog.core.model.ActiveWorkoutExercise
import dev.bishnoi.forgelog.core.model.ActiveWorkoutFields
import dev.bishnoi.forgelog.core.model.EntryVersion
import dev.bishnoi.forgelog.core.model.LoggedSetBody
import dev.bishnoi.forgelog.core.model.LoggedSetFields
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.VersionedValue
import dev.bishnoi.forgelog.core.model.WorkoutBody
import dev.bishnoi.forgelog.core.model.WorkoutExerciseBody
import dev.bishnoi.forgelog.core.model.WorkoutExerciseFields
import dev.bishnoi.forgelog.core.model.WorkoutReceipt
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Hand-written equivalent of the definitions in data/contracts/sync.schema.json (draft-07, as
 * evaluated by Ajv in the TS app). Each parse function returns the typed model when the JSON
 * satisfies the schema definition and `null` when it does not.
 *
 * Rules reproduced from the schema: `additionalProperties: false` + all-required objects (the
 * key set must match exactly), `type` (integer means a finite whole number, so `5.0` is accepted
 * like Ajv does), `minimum`, `enum`, `const`, nullable types and `oneOf`.
 *
 * Known limitation: whole numbers outside the Long (or, for reps/durations/positions, Int) range
 * are rejected, where Ajv would accept them as JS integers.
 */

private class ShapeInvalid : RuntimeException(null, null, false, false)

private val INVALID = ShapeInvalid()

private fun invalid(): Nothing = throw INVALID

private inline fun <T> shape(block: () -> T): T? = try {
    block()
} catch (_: ShapeInvalid) {
    null
}

private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: invalid()

private fun JsonObject.exactly(vararg keys: String): JsonObject {
    if (this.size != keys.size || !keys.all { containsKey(it) }) invalid()
    return this
}

private fun JsonElement.number(): Double {
    val primitive = this as? JsonPrimitive ?: invalid()
    if (primitive is JsonNull || primitive.isString) invalid()
    if (primitive.content == "true" || primitive.content == "false") invalid()
    val value = primitive.content.toDoubleOrNull() ?: invalid()
    if (!value.isFinite()) invalid()
    return value
}

private fun JsonElement.long(min: Long? = null): Long {
    val primitive = this as? JsonPrimitive ?: invalid()
    val value = number()
    if (value != Math.floor(value)) invalid()
    val long = primitive.content.toLongOrNull() ?: run {
        if (Math.abs(value) >= 9.2e18) invalid()
        value.toLong()
    }
    if (min != null && long < min) invalid()
    return long
}

private fun JsonElement.int(): Int {
    val value = long()
    if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) invalid()
    return value.toInt()
}

private fun JsonElement.string(): String {
    val primitive = this as? JsonPrimitive ?: invalid()
    if (primitive is JsonNull || !primitive.isString) invalid()
    return primitive.content
}

private fun JsonElement.boolean(): Boolean {
    val primitive = this as? JsonPrimitive ?: invalid()
    if (primitive is JsonNull || primitive.isString) invalid()
    return when (primitive.content) {
        "true" -> true
        "false" -> false
        else -> invalid()
    }
}

private fun <T> JsonElement.nullable(parse: JsonElement.() -> T): T? = if (this is JsonNull) null else parse()

private fun JsonElement.array(): JsonArray = this as? JsonArray ?: invalid()

private fun JsonElement.exerciseType(): String {
    val value = string()
    return normalizeExerciseType(value)?.wire ?: invalid()
}

private fun JsonElement.setType(): String {
    val value = string()
    return SetType.fromWire(value)?.wire ?: invalid()
}

private fun parseEntryVersion(element: JsonElement?): EntryVersion {
    val o = element.obj().exactly("changed_at_ms", "writer")
    val writerName = o.getValue("writer").string()
    val writer = WorkoutWriter.entries.firstOrNull { it.wireName == writerName } ?: invalid()
    return EntryVersion(o.getValue("changed_at_ms").long(min = 0), writer)
}

private fun <T> parseVersioned(element: JsonElement?, parseValue: JsonElement.() -> T): VersionedValue<T> {
    val o = element.obj().exactly("version", "value")
    return VersionedValue(parseEntryVersion(o.getValue("version")), o.getValue("value").parseValue())
}

private fun parseActiveWorkoutFields(element: JsonElement?): ActiveWorkoutFields {
    val o = element.obj().exactly("routine_id", "routine_structure_version", "name", "notes", "bodyweight_kg")
    return ActiveWorkoutFields(
        routineId = parseVersioned(o.getValue("routine_id")) { nullable { string() } },
        routineStructureVersion = parseVersioned(o.getValue("routine_structure_version")) { nullable { long() } },
        name = parseVersioned(o.getValue("name")) { string() },
        notes = parseVersioned(o.getValue("notes")) { nullable { string() } },
        bodyweightKg = parseVersioned(o.getValue("bodyweight_kg")) { nullable { number() } },
    )
}

private fun parseWorkoutExerciseFields(element: JsonElement?): WorkoutExerciseFields {
    val o = element.obj().exactly(
        "exercise_id", "exercise_name", "source_routine_exercise_id", "superset_group_id", "exercise_type", "notes",
    )
    return WorkoutExerciseFields(
        exerciseId = o.getValue("exercise_id").string(),
        exerciseName = o.getValue("exercise_name").string(),
        sourceRoutineExerciseId = o.getValue("source_routine_exercise_id").nullable { string() },
        supersetGroupId = o.getValue("superset_group_id").nullable { string() },
        exerciseType = o.getValue("exercise_type").exerciseType(),
        notes = o.getValue("notes").nullable { string() },
    )
}

private val LOGGED_SET_FIELD_KEYS = arrayOf(
    "source_routine_set_id", "set_type", "weight", "reps", "duration_seconds",
    "distance_meters", "rpe", "completed", "completed_at_ms",
)

private fun parseLoggedSetFields(o: JsonObject): LoggedSetFields = LoggedSetFields(
    sourceRoutineSetId = o.getValue("source_routine_set_id").nullable { string() },
    setType = o.getValue("set_type").setType(),
    weight = o.getValue("weight").nullable { number() },
    reps = o.getValue("reps").nullable { int() },
    durationSeconds = o.getValue("duration_seconds").nullable { int() },
    distanceMeters = o.getValue("distance_meters").nullable { number() },
    rpe = o.getValue("rpe").nullable { number() },
    completed = o.getValue("completed").boolean(),
    completedAtMs = o.getValue("completed_at_ms").nullable { long(min = 0) },
)

private fun parseActiveLoggedSet(element: JsonElement?): ActiveLoggedSet {
    val o = element.obj().exactly("id", "version", "deleted", "position", "value")
    return ActiveLoggedSet(
        id = o.getValue("id").string(),
        version = parseEntryVersion(o.getValue("version")),
        deleted = o.getValue("deleted").boolean(),
        position = o.getValue("position").nullable { int() },
        value = o.getValue("value").nullable { parseLoggedSetFields(obj().exactly(*LOGGED_SET_FIELD_KEYS)) },
    )
}

private fun parseActiveWorkoutExercise(element: JsonElement?): ActiveWorkoutExercise {
    val o = element.obj().exactly("id", "version", "deleted", "position", "value", "sets")
    return ActiveWorkoutExercise(
        id = o.getValue("id").string(),
        version = parseEntryVersion(o.getValue("version")),
        deleted = o.getValue("deleted").boolean(),
        position = o.getValue("position").nullable { int() },
        value = o.getValue("value").nullable { parseWorkoutExerciseFields(this) },
        sets = o.getValue("sets").array().map(::parseActiveLoggedSet),
    )
}

private fun parseActiveWorkoutBody(element: JsonElement?): ActiveWorkoutBody {
    val o = element.obj().exactly("fields", "exercises")
    return ActiveWorkoutBody(
        fields = parseActiveWorkoutFields(o.getValue("fields")),
        exercises = o.getValue("exercises").array().map(::parseActiveWorkoutExercise),
    )
}

private fun parseLoggedSetBody(element: JsonElement?): LoggedSetBody {
    val o = element.obj().exactly("id", *LOGGED_SET_FIELD_KEYS)
    val fields = parseLoggedSetFields(o)
    return LoggedSetBody(
        id = o.getValue("id").string(),
        sourceRoutineSetId = fields.sourceRoutineSetId,
        setType = fields.setType,
        weight = fields.weight,
        reps = fields.reps,
        durationSeconds = fields.durationSeconds,
        distanceMeters = fields.distanceMeters,
        rpe = fields.rpe,
        completed = fields.completed,
        completedAtMs = fields.completedAtMs,
    )
}

private fun parseWorkoutExerciseBody(element: JsonElement?): WorkoutExerciseBody {
    val o = element.obj().exactly(
        "id", "exercise_id", "exercise_name", "source_routine_exercise_id", "superset_group_id",
        "exercise_type", "notes", "sets",
    )
    return WorkoutExerciseBody(
        id = o.getValue("id").string(),
        exerciseId = o.getValue("exercise_id").string(),
        exerciseName = o.getValue("exercise_name").string(),
        sourceRoutineExerciseId = o.getValue("source_routine_exercise_id").nullable { string() },
        supersetGroupId = o.getValue("superset_group_id").nullable { string() },
        exerciseType = o.getValue("exercise_type").exerciseType(),
        notes = o.getValue("notes").nullable { string() },
        sets = o.getValue("sets").array().map(::parseLoggedSetBody),
    )
}

private fun parseWorkoutBody(element: JsonElement?): WorkoutBody {
    val o = element.obj().exactly("routine_id", "routine_structure_version", "name", "notes", "bodyweight_kg", "exercises")
    return WorkoutBody(
        routineId = o.getValue("routine_id").nullable { string() },
        routineStructureVersion = o.getValue("routine_structure_version").nullable { long() },
        name = o.getValue("name").string(),
        notes = o.getValue("notes").nullable { string() },
        bodyweightKg = o.getValue("bodyweight_kg").nullable { number() },
        exercises = o.getValue("exercises").array().map(::parseWorkoutExerciseBody),
    )
}

private fun parseState(element: JsonElement?): WorkoutReplicaState {
    val o = element.obj()
    return when (o["kind"]?.string()) {
        "active" -> {
            o.exactly("kind", "workout")
            WorkoutReplicaState.Active(parseActiveWorkoutBody(o.getValue("workout")))
        }
        "finished" -> {
            o.exactly("kind", "ended_at_ms", "workout")
            WorkoutReplicaState.Finished(
                endedAtMs = o.getValue("ended_at_ms").long(min = 0),
                workout = parseWorkoutBody(o.getValue("workout")),
            )
        }
        "discarded" -> {
            o.exactly("kind")
            WorkoutReplicaState.Discarded
        }
        else -> invalid()
    }
}

private fun parseReplicaOrThrow(element: JsonElement?): WorkoutReplica {
    val o = element.obj().exactly("workout_id", "started_at_ms", "changed_at_ms", "state")
    return WorkoutReplica(
        workoutId = o.getValue("workout_id").string(),
        startedAtMs = o.getValue("started_at_ms").long(min = 0),
        changedAtMs = o.getValue("changed_at_ms").long(min = 0),
        state = parseState(o.getValue("state")),
    )
}

private fun parseReceiptOrThrow(element: JsonElement?): WorkoutReceipt {
    val o = element.obj().exactly("workout_id", "watch_started_at_ms", "watch_changed_at_ms")
    return WorkoutReceipt(
        workoutId = o.getValue("workout_id").string(),
        watchStartedAtMs = o.getValue("watch_started_at_ms").long(min = 0),
        watchChangedAtMs = o.getValue("watch_changed_at_ms").long(min = 0),
    )
}

/** The decoded value of a `WorkoutMailbox` that passed schema validation. */
data class MailboxShape(val candidate: WorkoutReplica?, val watchReceipt: WorkoutReceipt?)

object ContractShapes {
    /** `#/definitions/WorkoutReplica`: the typed replica, or null when the JSON violates the schema. */
    fun parseWorkoutReplica(element: JsonElement?): WorkoutReplica? = shape { parseReplicaOrThrow(element) }

    /** `#/definitions/WorkoutReceipt`. */
    fun parseWorkoutReceipt(element: JsonElement?): WorkoutReceipt? = shape { parseReceiptOrThrow(element) }

    /** `#/definitions/WorkoutMailbox`: protocol_version 1, candidate (replica or null), receipt (receipt or null). */
    fun parseWorkoutMailbox(element: JsonElement?): MailboxShape? = shape {
        val o = element.obj().exactly("protocol_version", "candidate", "watch_receipt")
        if (o.getValue("protocol_version").long() != 1L) invalid()
        MailboxShape(
            candidate = o.getValue("candidate").nullable { parseReplicaOrThrow(this) },
            watchReceipt = o.getValue("watch_receipt").nullable { parseReceiptOrThrow(this) },
        )
    }

    fun isValidWorkoutMailbox(element: JsonElement?): Boolean = parseWorkoutMailbox(element) != null

    /** `#/definitions/SyncSnapshot` (these DTO definitions allow additional properties). */
    fun isValidSyncSnapshot(element: JsonElement?): Boolean = shape {
        val o = element.obj()
        if (o.getValue("protocol_version").long() != 2L) invalid()
        o.getValue("routines").array().forEach(::checkRoutineDetail)
        o.getValue("personalRecords").array().forEach(::checkPersonalRecord)
        checkProfile(o.getValue("profile"))
        true
    } ?: false

    private fun JsonObject.required(key: String): JsonElement = this[key] ?: invalid()

    private fun JsonObject.optional(key: String, check: JsonElement.() -> Unit) {
        val value = this[key] ?: return
        value.check()
    }

    private fun checkRoutineDetail(element: JsonElement) {
        val o = element.obj()
        o.required("id").string()
        o.required("name").string()
        o.required("position").long()
        o.required("exercises").array().forEach { exercise ->
            val e = exercise.obj()
            e.required("id").string()
            e.required("routine_id").string()
            e.required("exercise_id").string()
            e.required("position").long()
            e.optional("superset_group_id") { nullable { string() } }
            e.required("exercise_type").exerciseType()
            val dto = e.required("exercise").obj()
            dto.required("id").string()
            dto.required("name").string()
            dto.required("exercise_type").exerciseType()
            e.required("sets").array().forEach { set ->
                val s = set.obj()
                s.required("id").string()
                s.required("routine_exercise_id").string()
                s.required("position").long()
                s.required("set_type").setType()
                s.optional("target_weight") { nullable { number() } }
                s.optional("target_reps") { nullable { long() } }
                s.optional("target_duration_seconds") { nullable { long() } }
                s.optional("target_distance_meters") { nullable { number() } }
            }
        }
    }

    private fun checkPersonalRecord(element: JsonElement) {
        val o = element.obj()
        o.required("id").string()
        o.required("exercise_id").string()
        val type = o.required("record_type").string()
        if (type !in setOf("max_weight", "max_reps", "max_volume", "est_1rm")) invalid()
        o.required("value").number()
        o.optional("logged_set_id") { nullable { string() } }
        o.required("achieved_at").string()
    }

    private fun checkProfile(element: JsonElement) {
        val o = element.obj()
        o.required("name").string()
        o.required("sex").nullable {
            if (string() !in setOf("male", "female", "prefer_not_to_say")) invalid()
        }
        o.required("birth_date").nullable { string() }
        o.required("height_cm").nullable { number() }
        o.required("bodyweight_kg").nullable { number() }
    }
}
