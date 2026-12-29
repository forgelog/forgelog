package dev.bishnoi.forgelog.mobile.sync

import dev.bishnoi.forgelog.core.sync.ReferenceSink
import dev.bishnoi.forgelog.sync.Acks
import dev.bishnoi.forgelog.sync.PeerSnapshot
import dev.bishnoi.forgelog.sync.PeerTransport
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.encodeAcks
import dev.bishnoi.forgelog.sync.encodeWorkout

/** The phone's side of workout sync over the Wear Data Layer: one item per workout plus an acks item. */
internal class DataLayerPeerTransport(private val items: DataLayerItems) : PeerTransport {
    override suspend fun publish(record: WorkoutRecord) =
        items.put(SyncPaths.workout(Writer.PHONE, record.workoutId), encodeWorkout(record))

    override suspend fun withdraw(workoutId: String) = items.delete(SyncPaths.workout(Writer.PHONE, workoutId))

    override suspend fun publishAcks(acks: Acks) = items.put(SyncPaths.acks(Writer.PHONE), encodeAcks(acks))

    override suspend fun readPeer(): PeerSnapshot {
        val local = items.localNode()
        val prefix = SyncPaths.workoutPrefix(Writer.WATCH)
        val workouts = items.read(prefix, prefix = true)
            .filter { it.host != local }
            .associate { it.path.removePrefix(prefix) to it.json }
        val acks = items.read(SyncPaths.acks(Writer.WATCH), prefix = false)
            .firstOrNull { it.host != local }?.json
        return PeerSnapshot(workouts, acks)
    }

    override suspend fun ownPublished(): Set<String> {
        val local = items.localNode()
        val prefix = SyncPaths.workoutPrefix(Writer.PHONE)
        return items.read(prefix, prefix = true).filter { it.host == local }.map { it.path.removePrefix(prefix) }.toSet()
    }
}

internal class DataLayerReferenceSink(private val items: DataLayerItems) : ReferenceSink {
    override suspend fun put(path: String, json: String) = items.put(path, json)

    override suspend fun delete(path: String) = items.delete(path)

    override suspend fun readOwn(path: String): String? {
        val local = items.localNode()
        return items.read(path, prefix = false).firstOrNull { it.host == local }?.json
    }
}
