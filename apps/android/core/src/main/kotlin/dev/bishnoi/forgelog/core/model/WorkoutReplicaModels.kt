package dev.bishnoi.forgelog.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator

/*
 * Wire / persisted JSON for the phone <-> watch workout replica protocol.
 *
 * Contract (data/contracts/sync.schema.json): every key is required and absent values are
 * explicit JSON nulls, so none of these properties has a default and [WorkoutSyncJson]
 * keeps explicitNulls on. Whole numbers: reps/durations/positions are integers (Int);
 * weight/distance/rpe/bodyweight are Doubles, which serialize as `80.0` and are accepted by
 * both the Ajv "number" readers and the Wear OS kotlinx readers.
 */

/** Json configuration matching the Wear OS side: `kind` discriminator, nulls always written. */
val WorkoutSyncJson: Json = Json {
    ignoreUnknownKeys = false
    encodeDefaults = true
    explicitNulls = true
    classDiscriminator = "kind"
}

const val WORKOUT_MAILBOX_PROTOCOL_VERSION: Int = 1

@Serializable
enum class WorkoutWriter(val wireName: String) {
    @SerialName("phone") PHONE("phone"),
    @SerialName("watch") WATCH("watch"),
}

@Serializable
data class EntryVersion(
    @SerialName("changed_at_ms") val changedAtMs: Long,
    val writer: WorkoutWriter,
)

@Serializable
data class VersionedValue<T>(val version: EntryVersion, val value: T)

@Serializable
data class ActiveWorkoutFields(
    @SerialName("routine_id") val routineId: VersionedValue<String?>,
    @SerialName("routine_structure_version") val routineStructureVersion: VersionedValue<Long?>,
    val name: VersionedValue<String>,
    val notes: VersionedValue<String?>,
    @SerialName("bodyweight_kg") val bodyweightKg: VersionedValue<Double?>,
)

@Serializable
data class WorkoutExerciseFields(
    @SerialName("exercise_id") val exerciseId: String,
    @SerialName("exercise_name") val exerciseName: String,
    @SerialName("source_routine_exercise_id") val sourceRoutineExerciseId: String?,
    @SerialName("superset_group_id") val supersetGroupId: String?,
    @SerialName("exercise_type") val exerciseType: String,
    val notes: String?,
)

@Serializable
data class LoggedSetFields(
    @SerialName("source_routine_set_id") val sourceRoutineSetId: String?,
    @SerialName("set_type") val setType: String,
    val weight: Double?,
    val reps: Int?,
    @SerialName("duration_seconds") val durationSeconds: Int?,
    @SerialName("distance_meters") val distanceMeters: Double?,
    val rpe: Double?,
    val completed: Boolean,
    @SerialName("completed_at_ms") val completedAtMs: Long?,
)

@Serializable
data class ActiveLoggedSet(
    val id: String,
    val version: EntryVersion,
    val deleted: Boolean,
    val position: Int?,
    val value: LoggedSetFields?,
)

@Serializable
data class ActiveWorkoutExercise(
    val id: String,
    val version: EntryVersion,
    val deleted: Boolean,
    val position: Int?,
    val value: WorkoutExerciseFields?,
    val sets: List<ActiveLoggedSet>,
)

@Serializable
data class ActiveWorkoutBody(
    val fields: ActiveWorkoutFields,
    val exercises: List<ActiveWorkoutExercise>,
)

/** TS `LoggedSetFields & { id }`; key order on the wire is not significant. */
@Serializable
data class LoggedSetBody(
    val id: String,
    @SerialName("source_routine_set_id") val sourceRoutineSetId: String?,
    @SerialName("set_type") val setType: String,
    val weight: Double?,
    val reps: Int?,
    @SerialName("duration_seconds") val durationSeconds: Int?,
    @SerialName("distance_meters") val distanceMeters: Double?,
    val rpe: Double?,
    val completed: Boolean,
    @SerialName("completed_at_ms") val completedAtMs: Long?,
)

/** TS `WorkoutExerciseFields & { id; sets }`. */
@Serializable
data class WorkoutExerciseBody(
    val id: String,
    @SerialName("exercise_id") val exerciseId: String,
    @SerialName("exercise_name") val exerciseName: String,
    @SerialName("source_routine_exercise_id") val sourceRoutineExerciseId: String?,
    @SerialName("superset_group_id") val supersetGroupId: String?,
    @SerialName("exercise_type") val exerciseType: String,
    val notes: String?,
    val sets: List<LoggedSetBody>,
)

@Serializable
data class WorkoutBody(
    @SerialName("routine_id") val routineId: String?,
    @SerialName("routine_structure_version") val routineStructureVersion: Long?,
    val name: String,
    val notes: String?,
    @SerialName("bodyweight_kg") val bodyweightKg: Double?,
    val exercises: List<WorkoutExerciseBody>,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed interface WorkoutReplicaState {
    @Serializable
    @SerialName("active")
    data class Active(val workout: ActiveWorkoutBody) : WorkoutReplicaState

    @Serializable
    @SerialName("finished")
    data class Finished(
        @SerialName("ended_at_ms") val endedAtMs: Long,
        val workout: WorkoutBody,
    ) : WorkoutReplicaState

    @Serializable
    @SerialName("discarded")
    data object Discarded : WorkoutReplicaState
}

@Serializable
data class WorkoutReplica(
    @SerialName("workout_id") val workoutId: String,
    @SerialName("started_at_ms") val startedAtMs: Long,
    @SerialName("changed_at_ms") val changedAtMs: Long,
    val state: WorkoutReplicaState,
)

@Serializable
data class AuthoredWorkoutReplica(val writer: WorkoutWriter, val replica: WorkoutReplica)

@Serializable
data class WorkoutReceipt(
    @SerialName("workout_id") val workoutId: String,
    @SerialName("watch_started_at_ms") val watchStartedAtMs: Long,
    @SerialName("watch_changed_at_ms") val watchChangedAtMs: Long,
)

@Serializable
data class WorkoutMailbox(
    @SerialName("protocol_version") val protocolVersion: Int,
    val candidate: WorkoutReplica?,
    @SerialName("watch_receipt") val watchReceipt: WorkoutReceipt?,
)
