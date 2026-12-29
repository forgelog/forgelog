package dev.bishnoi.forgelog.sync

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Decoding never throws for bad input; it returns one of these. */
sealed interface DecodeResult<out T> {
    data class Ok<T>(val value: T) : DecodeResult<T>

    /** [tooNew] is true when the payload needs a newer reader than [PROTOCOL_VERSION]. */
    data class Rejected(val reason: String, val tooNew: Boolean = false) : DecodeResult<Nothing>
}

// Unknown keys are ignored; absent nullable values are null and null values are not written.
internal val wireJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

/**
 * Parses [payload], refuses it when `min_reader_version` is too new (before looking at anything
 * else, since a newer shape may not fit [serializer]), then decodes and converts it. [convert] may
 * throw IllegalArgumentException (use `require`) for a payload that parses but breaks a rule.
 */
internal fun <D, T> decodePayload(payload: String, serializer: KSerializer<D>, convert: (D) -> T): DecodeResult<T> {
    return try {
        val root = wireJson.parseToJsonElement(payload) as? JsonObject
            ?: return DecodeResult.Rejected("payload is not a JSON object")
        val minReader = (root["min_reader_version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: return DecodeResult.Rejected("min_reader_version is missing or not an integer")
        if (minReader > PROTOCOL_VERSION) {
            return DecodeResult.Rejected("needs reader version $minReader, this is $PROTOCOL_VERSION", tooNew = true)
        }
        requireUnquotedPrimitives(root, serializer.descriptor, "payload")
        DecodeResult.Ok(convert(wireJson.decodeFromJsonElement(serializer, root)))
    } catch (e: IllegalArgumentException) { // includes SerializationException
        DecodeResult.Rejected(e.message ?: "malformed payload")
    }
}

// kotlinx.serialization accepts "5" where a number or boolean is expected; the contract does not.
@OptIn(ExperimentalSerializationApi::class) // SerialDescriptor.kind inspection
private fun requireUnquotedPrimitives(element: JsonElement, descriptor: SerialDescriptor, path: String) {
    if (element is JsonNull) return
    when (descriptor.kind) {
        PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG,
        PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE, PrimitiveKind.BOOLEAN,
        -> require(element is JsonPrimitive && !element.isString) { "$path must not be a quoted string" }
        StructureKind.CLASS -> if (element is JsonObject) {
            for ((key, value) in element) {
                val index = descriptor.getElementIndex(key)
                if (index >= 0) requireUnquotedPrimitives(value, descriptor.getElementDescriptor(index), "$path.$key")
            }
        }
        StructureKind.LIST -> if (element is JsonArray) {
            element.forEachIndexed { i, value -> requireUnquotedPrimitives(value, descriptor.getElementDescriptor(0), "$path[$i]") }
        }
        StructureKind.MAP -> if (element is JsonObject) {
            for ((key, value) in element) requireUnquotedPrimitives(value, descriptor.getElementDescriptor(1), "$path.$key")
        }
        else -> Unit
    }
}

internal fun requireFinite(value: Double?, what: String) {
    require(value == null || value.isFinite()) { "$what is not a finite number" }
}

internal fun requireNotNegative(value: Long?, what: String) {
    require(value == null || value >= 0) { "$what is negative" }
}
