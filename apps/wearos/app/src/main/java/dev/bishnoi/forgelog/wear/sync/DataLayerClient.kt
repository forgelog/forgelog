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

    /** The items at exactly [path], one per node that wrote it. */
    suspend fun itemsAt(path: String): List<RemoteItem>

    /** All items, from any node, below [pathPrefix]. An item at exactly that path is not included. */
    suspend fun itemsUnder(pathPrefix: String): List<RemoteItem>

    /** Sends an empty message to every connected node and returns how many it was sent to. */
    suspend fun send(path: String): Int
}
