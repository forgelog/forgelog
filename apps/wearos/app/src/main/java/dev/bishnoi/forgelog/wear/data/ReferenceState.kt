package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.Serializer
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.ProfilePayload
import dev.bishnoi.forgelog.sync.RoutineList
import dev.bishnoi.forgelog.sync.RoutinePayload
import dev.bishnoi.forgelog.sync.decodeProfile
import dev.bishnoi.forgelog.sync.decodeRoutine
import dev.bishnoi.forgelog.sync.decodeRoutineList
import dev.bishnoi.forgelog.sync.encodeProfile
import dev.bishnoi.forgelog.sync.encodeRoutine
import dev.bishnoi.forgelog.sync.encodeRoutineList
import kotlinx.serialization.Serializable

const val REFERENCE_STATE_FORMAT_VERSION = 1

/** What the phone has sent for the watch to show and to start workouts from. */
data class ReferenceState(
    /** Routine ids in display order. */
    val list: RoutineList? = null,
    val routines: Map<String, RoutinePayload> = emptyMap(),
    val profile: ProfilePayload? = null,
    /** When anything was last received from the phone. */
    val receivedAtMs: Long? = null,
)

/** Format 1 of reference.json: payloads are kept in their wire form, so one bad routine cannot spoil the rest. */
@Serializable
internal class ReferenceStateFile(
    val formatVersion: Int = REFERENCE_STATE_FORMAT_VERSION,
    val routineList: String? = null,
    val routines: Map<String, String> = emptyMap(),
    val profile: String? = null,
    val receivedAtMs: Long? = null,
)

private fun ReferenceState.toFile() = ReferenceStateFile(
    routineList = list?.let(::encodeRoutineList),
    routines = routines.mapValues { encodeRoutine(it.value) },
    profile = profile?.let(::encodeProfile),
    receivedAtMs = receivedAtMs,
)

private fun ReferenceStateFile.toState() = ReferenceState(
    list = routineList?.let { (decodeRoutineList(it) as? DecodeResult.Ok)?.value },
    routines = routines.mapNotNull { (id, payload) -> (decodeRoutine(payload) as? DecodeResult.Ok)?.value?.let { id to it } }.toMap(),
    profile = profile?.let { (decodeProfile(it) as? DecodeResult.Ok)?.value },
    receivedAtMs = receivedAtMs,
)

val ReferenceStateSerializer: Serializer<ReferenceState> = JsonStateSerializer(
    defaultValue = ReferenceState(),
    decode = { text, root, version ->
        if (version == REFERENCE_STATE_FORMAT_VERSION) stateJson.decodeFromString(ReferenceStateFile.serializer(), text).toState() else null
    },
    encode = { stateJson.encodeToString(ReferenceStateFile.serializer(), it.toFile()) },
)
