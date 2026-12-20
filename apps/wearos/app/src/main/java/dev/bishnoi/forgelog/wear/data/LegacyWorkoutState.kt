package dev.bishnoi.forgelog.wear.data

import dev.bishnoi.forgelog.wear.logic.selectOutboundCandidate
import dev.bishnoi.forgelog.wear.sync.ActiveWorkoutBody
import dev.bishnoi.forgelog.wear.sync.ActiveWorkoutFields
import dev.bishnoi.forgelog.wear.sync.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.wear.sync.EntryVersion
import dev.bishnoi.forgelog.wear.sync.LoggedSetBody
import dev.bishnoi.forgelog.wear.sync.LoggedSetFields
import dev.bishnoi.forgelog.wear.sync.VersionedValue
import dev.bishnoi.forgelog.wear.sync.WorkoutBody
import dev.bishnoi.forgelog.wear.sync.WorkoutExerciseBody
import dev.bishnoi.forgelog.wear.sync.WorkoutExerciseFields
import dev.bishnoi.forgelog.wear.sync.WorkoutMailbox
import dev.bishnoi.forgelog.wear.sync.WorkoutReplica
import dev.bishnoi.forgelog.wear.sync.WorkoutReplicaState
import dev.bishnoi.forgelog.wear.sync.WorkoutWriter
import dev.bishnoi.forgelog.wear.sync.syncJson
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import dev.bishnoi.forgelog.wear.sync.ActiveLoggedSet as ReplicaLoggedSet
import dev.bishnoi.forgelog.wear.sync.ActiveWorkoutExercise as ReplicaWorkoutExercise

private const val LEGACY_WORKOUT_STATE_FORMAT_VERSION = 1

// Used when a queued v1 upload has no exercise name. The phone only uses it to
// create a placeholder for an exercise it does not already know.
private const val UNKNOWN_EXERCISE_NAME = "Exercise"

/**
 * Converts the pre-mailbox (format 1) watch workout state into format 2, so
 * upgrading the watch keeps an in-progress workout and every finished workout
 * still waiting to reach the phone. Returns null when [json] is not format 1.
 *
 * The result depends only on [json]. DataStore does not write the converted
 * state back until the next edit, so the same file may be converted on several
 * launches; deriving every stamp from workout data keeps those conversions
 * identical instead of publishing a newer stamp each launch.
 */
internal fun upgradeLegacyWorkoutState(json: String): WorkoutState? {
    val legacy = try {
        syncJson.decodeFromString(LegacyWorkoutStateV1.serializer(), json)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (legacy.formatVersion != LEGACY_WORKOUT_STATE_FORMAT_VERSION) return null

    val finished = legacy.pendingUploads.map { it.toFinishedReplica() }
    val active = legacy.activeWorkout
        ?.takeUnless { workout -> finished.any { it.workoutId == workout.id } }
        ?.toActiveReplica(startsAfterMs = finished.maxOfOrNull { it.startedAtMs })
    val resolved = (finished + listOfNotNull(active))
        .map { AuthoredWorkoutReplica(WorkoutWriter.WATCH, it) }
        .sortedWith(compareBy({ it.replica.startedAtMs }, { it.replica.workoutId }))
    val overlay = legacy.activeWorkout?.takeIf { active != null }?.let { workout ->
        WorkoutUiOverlay(
            initialRecords = workout.exercises.associate { it.id to it.initialRecords },
            alertedRecordTypes = workout.exercises.associate { it.id to it.alertedRecordTypes },
        )
    } ?: WorkoutUiOverlay()

    return WorkoutState(
        resolvedReplicas = resolved,
        pendingFinished = finished,
        transportIntent = active,
        desiredMailbox = WorkoutMailbox(
            candidate = selectOutboundCandidate(WorkoutWriter.WATCH, finished, active),
            watchReceipt = null,
        ),
        uiOverlay = overlay,
    )
}

private fun parseEpochMs(iso: String?): Long? =
    iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }?.takeIf { it >= 0 }

// [startsAfterMs] is the newest queued finished workout's start. The active
// workout must be the newest generation to stay current and resumable, which a
// backward clock change during format 1 could have broken.
private fun LegacyActiveWorkoutV1.toActiveReplica(startsAfterMs: Long?): WorkoutReplica {
    val completedAtMs = exercises.flatMap { it.sets }.mapNotNull { set ->
        set.completedAt.takeIf { set.completed }?.let(::parseEpochMs)
    }
    val recordedStartMs = parseEpochMs(startedAt) ?: completedAtMs.minOrNull() ?: 0L
    val startedAtMs = maxOf(recordedStartMs, startsAfterMs?.plus(1) ?: recordedStartMs)
    val changedAtMs = maxOf(startedAtMs, completedAtMs.maxOrNull() ?: startedAtMs)
    val stamp = EntryVersion(changedAtMs, WorkoutWriter.WATCH)
    return WorkoutReplica(
        workoutId = id,
        startedAtMs = startedAtMs,
        changedAtMs = changedAtMs,
        state = WorkoutReplicaState.Active(
            ActiveWorkoutBody(
                fields = ActiveWorkoutFields(
                    routineId = VersionedValue(stamp, routineId),
                    routineStructureVersion = VersionedValue(stamp, null),
                    name = VersionedValue(stamp, name),
                    notes = VersionedValue(stamp, null),
                    bodyweightKg = VersionedValue(stamp, null),
                ),
                exercises = exercises.map { exercise ->
                    ReplicaWorkoutExercise(
                        id = exercise.id,
                        version = stamp,
                        deleted = false,
                        position = exercise.position,
                        value = WorkoutExerciseFields(
                            exerciseId = exercise.exerciseId,
                            exerciseName = exercise.exerciseName,
                            supersetGroupId = exercise.supersetGroupId,
                            exerciseType = exercise.exerciseType,
                        ),
                        sets = exercise.sets.map { set ->
                            ReplicaLoggedSet(
                                id = set.id,
                                version = stamp,
                                deleted = false,
                                position = set.position,
                                value = LoggedSetFields(
                                    setType = set.setType,
                                    weight = set.weight,
                                    reps = set.reps,
                                    durationSeconds = set.durationSeconds,
                                    distanceMeters = set.distanceMeters,
                                    rpe = set.rpe,
                                    completed = set.completed,
                                    completedAtMs = if (set.completed) parseEpochMs(set.completedAt) else null,
                                ),
                            )
                        }.sortedBy { it.id },
                    )
                }.sortedBy { it.id },
            ),
        ),
    )
}

private fun LegacyPendingWorkoutV1.toFinishedReplica(): WorkoutReplica {
    val startedAtMs = parseEpochMs(payload.startedAt) ?: queuedAtEpochMillis
    val endedAtMs = maxOf(parseEpochMs(payload.endedAt) ?: queuedAtEpochMillis, startedAtMs)
    return WorkoutReplica(
        workoutId = payload.id,
        startedAtMs = startedAtMs,
        changedAtMs = endedAtMs,
        state = WorkoutReplicaState.Finished(
            endedAtMs = endedAtMs,
            workout = WorkoutBody(
                routineId = payload.routineId,
                name = payload.name,
                notes = payload.notes,
                exercises = payload.exercises.sortedWith(compareBy({ it.position }, { it.id })).map { exercise ->
                    WorkoutExerciseBody(
                        id = exercise.id,
                        exerciseId = exercise.exerciseId,
                        exerciseName = UNKNOWN_EXERCISE_NAME,
                        supersetGroupId = exercise.supersetGroupId,
                        exerciseType = exercise.exerciseType,
                        notes = exercise.notes,
                        sets = exercise.sets.sortedWith(compareBy({ it.position }, { it.id })).map { set ->
                            LoggedSetBody(
                                id = set.id,
                                setType = set.setType,
                                weight = set.weight,
                                reps = set.reps,
                                durationSeconds = set.durationSeconds,
                                distanceMeters = set.distanceMeters,
                                rpe = set.rpe,
                                completed = set.completed,
                                completedAtMs = if (set.completed) parseEpochMs(set.completedAt) else null,
                            )
                        },
                    )
                },
            ),
        ),
    )
}

// Frozen copies of the format-1 shapes. Do not change them to follow newer models.

@Serializable
private data class LegacyWorkoutStateV1(
    val formatVersion: Int,
    val activeWorkout: LegacyActiveWorkoutV1? = null,
    val pendingUploads: List<LegacyPendingWorkoutV1> = emptyList(),
)

@Serializable
private data class LegacyPendingWorkoutV1(
    val payload: LegacyWorkoutPayloadV1,
    val queuedAtEpochMillis: Long,
)

@Serializable
private data class LegacyWorkoutPayloadV1(
    val id: String,
    @SerialName("routine_id") val routineId: String? = null,
    val name: String,
    @SerialName("started_at") val startedAt: String,
    @SerialName("ended_at") val endedAt: String? = null,
    val notes: String? = null,
    val exercises: List<LegacyWorkoutExercisePayloadV1>,
)

@Serializable
private data class LegacyWorkoutExercisePayloadV1(
    val id: String,
    @SerialName("exercise_id") val exerciseId: String,
    val position: Int,
    @SerialName("superset_group_id") val supersetGroupId: String? = null,
    @SerialName("exercise_type") val exerciseType: String,
    val notes: String? = null,
    val sets: List<LegacyLoggedSetPayloadV1>,
)

@Serializable
private data class LegacyLoggedSetPayloadV1(
    val id: String,
    val position: Int,
    @SerialName("set_type") val setType: String,
    val weight: Double? = null,
    val reps: Int? = null,
    @SerialName("duration_seconds") val durationSeconds: Int? = null,
    @SerialName("distance_meters") val distanceMeters: Double? = null,
    val rpe: Double? = null,
    val completed: Boolean,
    @SerialName("completed_at") val completedAt: String? = null,
)

@Serializable
private data class LegacyActiveWorkoutV1(
    val id: String,
    val routineId: String?,
    val name: String,
    val startedAt: String,
    val exercises: List<LegacyActiveWorkoutExerciseV1>,
)

@Serializable
private data class LegacyActiveWorkoutExerciseV1(
    val id: String,
    val exerciseId: String,
    val exerciseName: String,
    val position: Int,
    val supersetGroupId: String? = null,
    val exerciseType: String,
    val initialRecords: Map<String, Double> = emptyMap(),
    val alertedRecordTypes: Set<String> = emptySet(),
    val sets: List<LegacyActiveLoggedSetV1> = emptyList(),
)

@Serializable
private data class LegacyActiveLoggedSetV1(
    val id: String,
    val position: Int,
    val setType: String,
    val weight: Double? = null,
    val reps: Int? = null,
    val durationSeconds: Int? = null,
    val distanceMeters: Double? = null,
    val rpe: Double? = null,
    val completed: Boolean = false,
    val completedAt: String? = null,
)
