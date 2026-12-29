package dev.bishnoi.forgelog.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Compact wire form of a WorkoutRecord. An entry (the workout's `fields`, an exercise, a set)
// carries `at`, the lowest stamp among its values, and `changes`, the stamps of the values that
// differ from `at`; a value missing from `changes` has stamp `at`. Equal states therefore encode
// to identical text. A deleted exercise or set is just `id` and `deleted_at`.

@Serializable
internal class WorkoutDto(
    @SerialName("protocol_version") val protocolVersion: Int,
    @SerialName("min_reader_version") val minReaderVersion: Int,
    @SerialName("workout_id") val workoutId: String,
    @SerialName("started_at_ms") val startedAtMs: Long,
    val lifecycle: LifecycleDto,
    val fields: FieldsDto,
    val exercises: List<ExerciseDto> = emptyList(),
    @SerialName("seen_ms") val seenMs: Long? = null,
)

@Serializable
internal class LifecycleDto(
    val state: String,
    @SerialName("ended_at_ms") val endedAtMs: Long? = null,
    val at: String,
)

@Serializable
internal class FieldsDto(
    val at: String,
    @SerialName("routine_id") val routineId: String? = null,
    @SerialName("routine_structure_version") val routineStructureVersion: Long? = null,
    val name: String,
    val notes: String? = null,
    @SerialName("bodyweight_kg") val bodyweightKg: Double? = null,
    val changes: Map<String, String>? = null,
)

@Serializable
internal class ExerciseDto(
    val id: String,
    val at: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("exercise_id") val exerciseId: String? = null,
    @SerialName("exercise_name") val exerciseName: String? = null,
    @SerialName("exercise_type") val exerciseType: String? = null,
    @SerialName("source_routine_exercise_id") val sourceRoutineExerciseId: String? = null,
    val position: Int? = null,
    @SerialName("superset_group_id") val supersetGroupId: String? = null,
    val notes: String? = null,
    val changes: Map<String, String>? = null,
    val sets: List<SetDto>? = null,
)

@Serializable
internal class SetDto(
    val id: String,
    val at: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("source_routine_set_id") val sourceRoutineSetId: String? = null,
    val position: Int? = null,
    @SerialName("set_type") val setType: String? = null,
    val weight: Double? = null,
    val reps: Int? = null,
    @SerialName("duration_seconds") val durationSeconds: Int? = null,
    @SerialName("distance_meters") val distanceMeters: Double? = null,
    val rpe: Double? = null,
    val completed: Boolean? = null,
    @SerialName("completed_at_ms") val completedAtMs: Long? = null,
    val changes: Map<String, String>? = null,
)

fun encodeWorkout(record: WorkoutRecord): String = wireJson.encodeToString(WorkoutDto.serializer(), record.toDto())

fun decodeWorkout(payload: String): DecodeResult<WorkoutRecord> =
    decodePayload(payload, WorkoutDto.serializer()) { it.toRecord() }

// --- model to wire ---

/** Lowest stamp as `at`, plus the stamps that differ from it (in the order given, so output is stable). */
private fun group(stamps: List<Pair<String, Stamp>>): Pair<String, Map<String, String>?> {
    val at = stamps.minOf { it.second }
    val changes = LinkedHashMap<String, String>()
    for ((key, stamp) in stamps) if (stamp != at) changes[key] = stamp.encode()
    return at.encode() to changes.ifEmpty { null }
}

private fun WorkoutRecord.toDto(): WorkoutDto {
    val (lifecycleState, endedAt) = when (val state = lifecycle.value) {
        Lifecycle.Active -> "active" to null
        Lifecycle.Discarded -> "discarded" to null
        is Lifecycle.Finished -> "finished" to state.endedAtMs
    }
    val (fieldsAt, fieldsChanges) = group(
        listOf(
            "routine_id" to fields.routineId.stamp,
            "routine_structure_version" to fields.routineStructureVersion.stamp,
            "name" to fields.name.stamp,
            "notes" to fields.notes.stamp,
            "bodyweight_kg" to fields.bodyweightKg.stamp,
        ),
    )
    return WorkoutDto(
        protocolVersion = PROTOCOL_VERSION,
        minReaderVersion = PROTOCOL_VERSION,
        workoutId = workoutId,
        startedAtMs = startedAtMs,
        lifecycle = LifecycleDto(lifecycleState, endedAt, lifecycle.stamp.encode()),
        fields = FieldsDto(
            at = fieldsAt,
            routineId = fields.routineId.value,
            routineStructureVersion = fields.routineStructureVersion.value,
            name = fields.name.value,
            notes = fields.notes.value,
            bodyweightKg = fields.bodyweightKg.value,
            changes = fieldsChanges,
        ),
        exercises = exercises.sortedBy { it.id }.map { it.toDto() },
        seenMs = seenMs,
    )
}

private fun ExerciseEntry.toDto(): ExerciseDto = when (this) {
    is ExerciseEntry.Deleted -> ExerciseDto(id = id, deletedAt = deletedAt.encode())
    is ExerciseEntry.Live -> {
        val (at, changes) = group(
            listOf("position" to position.stamp, "superset_group_id" to supersetGroupId.stamp, "notes" to notes.stamp),
        )
        ExerciseDto(
            id = id,
            at = at,
            exerciseId = exerciseId,
            exerciseName = exerciseName,
            exerciseType = exerciseType,
            sourceRoutineExerciseId = sourceRoutineExerciseId,
            position = position.value,
            supersetGroupId = supersetGroupId.value,
            notes = notes.value,
            changes = changes,
            sets = sets.sortedBy { it.id }.map { it.toDto() },
        )
    }
}

private fun SetEntry.toDto(): SetDto = when (this) {
    is SetEntry.Deleted -> SetDto(id = id, deletedAt = deletedAt.encode())
    is SetEntry.Live -> {
        val (at, changes) = group(
            listOf(
                "position" to position.stamp,
                "set_type" to setType.stamp,
                "weight" to weight.stamp,
                "reps" to reps.stamp,
                "duration_seconds" to durationSeconds.stamp,
                "distance_meters" to distanceMeters.stamp,
                "rpe" to rpe.stamp,
                "completion" to completion.stamp,
            ),
        )
        SetDto(
            id = id,
            at = at,
            sourceRoutineSetId = sourceRoutineSetId,
            position = position.value,
            setType = setType.value,
            weight = weight.value,
            reps = reps.value,
            durationSeconds = durationSeconds.value,
            distanceMeters = distanceMeters.value,
            rpe = rpe.value,
            completed = completion.value.completed,
            completedAtMs = completion.value.completedAtMs,
            changes = changes,
        )
    }
}

// --- wire to model ---

private fun parseStamp(text: String?, what: String): Stamp {
    require(text != null) { "$what is missing" }
    return requireNotNull(Stamp.parse(text)) { "$what is not a stamp: $text" }
}

/** Resolves the stamp of each named value: its entry in `changes`, else `at`. */
private class StampSource(at: String?, private val changes: Map<String, String>?, private val what: String) {
    private val base = parseStamp(at, "$what.at")
    fun of(key: String): Stamp = changes?.get(key)?.let { parseStamp(it, "$what.changes.$key") } ?: base
}

private fun WorkoutDto.toRecord(): WorkoutRecord {
    require(workoutId.isNotBlank()) { "blank workout_id" }
    requireNotNegative(startedAtMs, "started_at_ms")
    requireNotNegative(seenMs, "seen_ms")
    val lifecycleStamp = parseStamp(lifecycle.at, "lifecycle.at")
    val state = when (lifecycle.state) {
        "active" -> Lifecycle.Active
        "discarded" -> Lifecycle.Discarded
        "finished" -> {
            val endedAt = requireNotNull(lifecycle.endedAtMs) { "finished lifecycle without ended_at_ms" }
            require(endedAt >= startedAtMs) { "ended_at_ms is before started_at_ms" }
            Lifecycle.Finished(endedAt)
        }
        else -> throw IllegalArgumentException("unknown lifecycle state: ${lifecycle.state}")
    }
    requireFinite(fields.bodyweightKg, "bodyweight_kg")
    val fieldStamps = StampSource(fields.at, fields.changes, "fields")
    val exerciseEntries = exercises.map { it.toEntry() }.sortedBy { it.id }
    require(exerciseEntries.map { it.id }.toSet().size == exerciseEntries.size) { "duplicate exercise id" }
    val setIds = exerciseEntries.filterIsInstance<ExerciseEntry.Live>().flatMap { e -> e.sets.map { it.id } }
    require(setIds.toSet().size == setIds.size) { "duplicate set id" }
    return WorkoutRecord(
        workoutId = workoutId,
        startedAtMs = startedAtMs,
        lifecycle = Stamped(state, lifecycleStamp),
        fields = WorkoutFields(
            routineId = Stamped(fields.routineId, fieldStamps.of("routine_id")),
            routineStructureVersion = Stamped(fields.routineStructureVersion, fieldStamps.of("routine_structure_version")),
            name = Stamped(fields.name, fieldStamps.of("name")),
            notes = Stamped(fields.notes, fieldStamps.of("notes")),
            bodyweightKg = Stamped(fields.bodyweightKg, fieldStamps.of("bodyweight_kg")),
        ),
        exercises = exerciseEntries,
    ).havingSeen(seenMs ?: -1L)
}

private fun ExerciseDto.toEntry(): ExerciseEntry {
    require(id.isNotBlank()) { "blank exercise id" }
    if (deletedAt != null) return ExerciseEntry.Deleted(id, parseStamp(deletedAt, "exercise $id deleted_at"))
    val stamps = StampSource(at, changes, "exercise $id")
    require(!exerciseId.isNullOrBlank()) { "exercise $id has no exercise_id" }
    requireNotNull(exerciseName) { "exercise $id has no exercise_name" }
    requireNotNull(exerciseType) { "exercise $id has no exercise_type" }
    val position = requireNotNull(position) { "exercise $id has no position" }
    require(position >= 0) { "exercise $id position is negative" }
    return ExerciseEntry.Live(
        id = id,
        exerciseId = exerciseId,
        exerciseName = exerciseName,
        exerciseType = exerciseType,
        sourceRoutineExerciseId = sourceRoutineExerciseId,
        position = Stamped(position, stamps.of("position")),
        supersetGroupId = Stamped(supersetGroupId, stamps.of("superset_group_id")),
        notes = Stamped(notes, stamps.of("notes")),
        sets = requireNotNull(sets) { "exercise $id has no sets" }.map { it.toEntry() }.sortedBy { it.id },
    )
}

private fun SetDto.toEntry(): SetEntry {
    require(id.isNotBlank()) { "blank set id" }
    if (deletedAt != null) return SetEntry.Deleted(id, parseStamp(deletedAt, "set $id deleted_at"))
    val stamps = StampSource(at, changes, "set $id")
    val position = requireNotNull(position) { "set $id has no position" }
    require(position >= 0) { "set $id position is negative" }
    val completed = requireNotNull(completed) { "set $id has no completed" }
    require(completed || completedAtMs == null) { "set $id has completed_at_ms but is not completed" }
    requireNotNegative(completedAtMs, "set $id completed_at_ms")
    requireFinite(weight, "set $id weight")
    requireFinite(distanceMeters, "set $id distance_meters")
    requireFinite(rpe, "set $id rpe")
    return SetEntry.Live(
        id = id,
        sourceRoutineSetId = sourceRoutineSetId,
        position = Stamped(position, stamps.of("position")),
        setType = Stamped(requireNotNull(setType) { "set $id has no set_type" }, stamps.of("set_type")),
        weight = Stamped(weight, stamps.of("weight")),
        reps = Stamped(reps, stamps.of("reps")),
        durationSeconds = Stamped(durationSeconds, stamps.of("duration_seconds")),
        distanceMeters = Stamped(distanceMeters, stamps.of("distance_meters")),
        rpe = Stamped(rpe, stamps.of("rpe")),
        completion = Stamped(Completion(completed, completedAtMs), stamps.of("completion")),
    )
}
