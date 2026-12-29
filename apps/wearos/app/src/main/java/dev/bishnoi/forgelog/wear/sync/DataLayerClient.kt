package dev.bishnoi.forgelog.wear.sync

/** A Data Layer item as read: [payload] is the raw `payload_gz` bytes, or null if it has none. */
class RemoteItem(val path: String, val nodeId: String, val payload: ByteArray?)

/**
 * The few Data Layer calls the watch uses, so everything above them runs on the JVM in tests.
 * Implementations suspend without blocking, release every buffer, and throw on failure.
 */
interface DataLayerClient {
    suspend fun localNodeId(): String

    /** Writes (replaces) this node's item at [path], urgent. */
    suspend fun put(path: String, payload: ByteArray)

    /** Deletes this node's item at [path]; a missing one is not an error. */
    suspend fun delete(path: String)

    /** All items, from any node, whose path starts with [pathPrefix]. */
    suspend fun items(pathPrefix: String): List<RemoteItem>

    /** Sends an empty message to every connected node and returns how many it was sent to. */
    suspend fun send(path: String): Int
}
