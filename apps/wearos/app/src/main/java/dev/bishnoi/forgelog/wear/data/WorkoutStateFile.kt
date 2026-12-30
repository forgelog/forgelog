package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.decodeWorkout
import dev.bishnoi.forgelog.sync.encodeWorkout
import kotlinx.serialization.Serializable

/** Format 1 of workouts.json. Records are stored as their wire JSON, as strings. */
@Serializable
internal class WorkoutStateFile(
    val formatVersion: Int = WORKOUT_STATE_FORMAT_VERSION,
    val open: List<String> = emptyList(),
    val acknowledged: Map<String, Long> = emptyMap(),
    val savedPeerRevisions: Map<String, Long> = emptyMap(),
    val closed: List<ClosedWorkout> = emptyList(),
    val uiOverlay: Map<String, WorkoutUiOverlay> = emptyMap(),
    val inUseId: String? = null,
)

private fun WorkoutState.toFile() = WorkoutStateFile(
    open = open.values.sortedBy { it.workoutId }.map(::encodeWorkout),
    acknowledged = acknowledged,
    savedPeerRevisions = savedPeerRevisions,
    closed = closed,
    uiOverlay = uiOverlay,
    inUseId = inUseId,
)

private fun WorkoutStateFile.toState() = WorkoutState(
    open = open.map { payload ->
        when (val result = decodeWorkout(payload)) {
            is DecodeResult.Ok -> result.value
            is DecodeResult.Rejected -> throw CorruptionException("Unreadable stored workout: ${result.reason}")
        }
    }.associateBy { it.workoutId },
    acknowledged = acknowledged,
    savedPeerRevisions = savedPeerRevisions,
    closed = closed,
    uiOverlay = uiOverlay,
    inUseId = inUseId,
)

val WorkoutStateSerializer: Serializer<WorkoutState> = JsonStateSerializer(
    defaultValue = WorkoutState(),
    decode = { text, root, version ->
        if (version == WORKOUT_STATE_FORMAT_VERSION) stateJson.decodeFromString(WorkoutStateFile.serializer(), text).toState() else null
    },
    encode = { stateJson.encodeToString(WorkoutStateFile.serializer(), it.toFile()) },
)
