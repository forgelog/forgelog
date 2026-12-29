package dev.bishnoi.forgelog.wear.sync

import dev.bishnoi.forgelog.sync.Acks
import dev.bishnoi.forgelog.sync.PeerSnapshot
import dev.bishnoi.forgelog.sync.PeerTransport
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.encodeAcks
import dev.bishnoi.forgelog.sync.encodeWorkout
import java.io.IOException
import kotlinx.coroutines.withTimeoutOrNull

/** The sync engine's transport: this watch's items go out under `/watch/`, the phone's are read from `/phone/`. */
class DataLayerTransport(
    private val client: DataLayerClient,
    private val timeoutMs: Long = CALL_TIMEOUT_MS,
) : PeerTransport {
    override suspend fun publish(record: WorkoutRecord) = call {
        client.put(SyncPaths.workout(Writer.WATCH, record.workoutId), PayloadCodec.encode(encodeWorkout(record)))
    }

    override suspend fun withdraw(workoutId: String) = call {
        client.delete(SyncPaths.workout(Writer.WATCH, workoutId))
    }

    override suspend fun publishAcks(acks: Acks) = call {
        client.put(SyncPaths.acks(Writer.WATCH), PayloadCodec.encode(encodeAcks(acks)))
    }

    override suspend fun readPeer(): PeerSnapshot {
        val prefix = SyncPaths.workoutPrefix(Writer.PHONE)
        val workouts = call { client.items(prefix) }
            .filter { it.path.startsWith(prefix) && it.path.length > prefix.length }
            .associate { it.path.removePrefix(prefix) to payloadText(it) }
        val acksPath = SyncPaths.acks(Writer.PHONE)
        val acks = call { client.items(acksPath) }.firstOrNull { it.path == acksPath }?.let(::payloadText)
        return PeerSnapshot(workouts, acks)
    }

    override suspend fun ownPublished(): Set<String> {
        val prefix = SyncPaths.workoutPrefix(Writer.WATCH)
        // Another watch on the same phone uses the same paths: only this node's items are ours.
        val node = call { client.localNodeId() }
        return call { client.items(prefix) }
            .filter { it.nodeId == node && it.path.startsWith(prefix) && it.path.length > prefix.length }
            .mapTo(HashSet()) { it.path.removePrefix(prefix) }
    }

    // An unreadable payload becomes "", which the engine logs and leaves unacknowledged.
    private fun payloadText(item: RemoteItem): String =
        item.payload?.let { runCatching { PayloadCodec.decode(it) }.getOrNull() } ?: ""

    // A timeout must not surface as a CancellationException: the engine would take it for a stop.
    private suspend fun <T : Any> call(block: suspend () -> T): T =
        withTimeoutOrNull(timeoutMs) { block() } ?: throw IOException("Data Layer call timed out")

    companion object {
        const val CALL_TIMEOUT_MS = 20_000L
    }
}
