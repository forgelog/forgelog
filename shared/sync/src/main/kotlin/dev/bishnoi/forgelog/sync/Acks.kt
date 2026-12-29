package dev.bishnoi.forgelog.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What one device has merged and saved from the other: workout id to the other device's revision.
 * A device writes only its own acks item, and always replaces it whole.
 */
data class Acks(val revisions: Map<String, Long>)

@Serializable
internal class AcksDto(
    @SerialName("protocol_version") val protocolVersion: Int,
    @SerialName("min_reader_version") val minReaderVersion: Int,
    val acks: Map<String, Long> = emptyMap(),
)

fun encodeAcks(acks: Acks): String = wireJson.encodeToString(
    AcksDto.serializer(),
    AcksDto(PROTOCOL_VERSION, PROTOCOL_VERSION, acks.revisions.toSortedMap()),
)

fun decodeAcks(payload: String): DecodeResult<Acks> = decodePayload(payload, AcksDto.serializer()) { dto ->
    for ((id, revision) in dto.acks) {
        require(id.isNotBlank()) { "blank workout id in acks" }
        requireNotNegative(revision, "ack revision for $id")
    }
    Acks(dto.acks)
}
