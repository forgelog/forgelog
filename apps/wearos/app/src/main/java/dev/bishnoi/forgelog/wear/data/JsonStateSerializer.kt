package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal val stateJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "kind"
}

/**
 * A JSON file in a versioned format. [decode] gets the text, its parsed root and its
 * `formatVersion` and returns null for a version it does not know. Reading never writes: an
 * upgraded file is stored by the next update.
 */
internal class JsonStateSerializer<T>(
    override val defaultValue: T,
    private val decode: (text: String, root: JsonObject, version: Int) -> T?,
    private val encode: (T) -> String,
) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T {
        val text = input.bufferedReader(Charsets.UTF_8).readText()
        return try {
            val root = stateJson.parseToJsonElement(text) as? JsonObject ?: throw CorruptionException("State is not a JSON object")
            val version = (root["formatVersion"] as? JsonPrimitive)?.intOrNull
            decode(text, root, version ?: -1) ?: throw CorruptionException("Unsupported state format $version")
        } catch (error: IllegalArgumentException) { // includes SerializationException
            throw CorruptionException("Unable to decode JSON state", error)
        }
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        val writer = output.bufferedWriter(Charsets.UTF_8)
        writer.write(encode(t))
        writer.flush()
    }
}
