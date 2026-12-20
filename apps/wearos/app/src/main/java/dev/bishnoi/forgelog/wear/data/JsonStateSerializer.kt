package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import dev.bishnoi.forgelog.wear.sync.syncJson
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException

private class JsonStateSerializer<T>(
    override val defaultValue: T,
    private val serializer: KSerializer<T>,
    private val isSupported: (T) -> Boolean,
    private val upgradeLegacy: (String) -> T? = { null },
) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T {
        val text = input.bufferedReader(Charsets.UTF_8).readText()
        val state = try {
            syncJson.decodeFromString(serializer, text)
        } catch (error: SerializationException) {
            upgradeLegacy(text)?.let { return it }
            throw CorruptionException("Unable to decode JSON state", error)
        }
        if (!isSupported(state)) {
            upgradeLegacy(text)?.let { return it }
            throw CorruptionException("Unsupported JSON state format")
        }
        return state
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        val writer = output.bufferedWriter(Charsets.UTF_8)
        writer.write(syncJson.encodeToString(serializer, t))
        writer.flush()
    }
}

val ReferenceStateSerializer: Serializer<ReferenceState> =
    JsonStateSerializer(
        defaultValue = ReferenceState(),
        serializer = ReferenceState.serializer(),
        isSupported = { it.formatVersion == REFERENCE_STATE_FORMAT_VERSION },
    )

val WorkoutStateSerializer: Serializer<WorkoutState> =
    JsonStateSerializer(
        defaultValue = WorkoutState(),
        serializer = WorkoutState.serializer(),
        isSupported = { it.formatVersion == WORKOUT_STATE_FORMAT_VERSION },
        upgradeLegacy = { upgradeLegacyWorkoutState(it, System.currentTimeMillis()) },
    )
