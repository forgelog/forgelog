package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.DataStore
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.WorkoutStore
import kotlinx.coroutines.flow.first

/** The sync engine's view of the watch's workout file. Every change is one atomic update. */
class DataStoreWorkoutStore(private val store: DataStore<WorkoutState>) : WorkoutStore {
    override suspend fun mergePeer(peer: WorkoutRecord): WorkoutRecord? {
        var merged: WorkoutRecord? = null
        store.updateData { state ->
            val (next, record) = state.mergePeer(peer)
            merged = record
            next
        }
        return merged
    }

    override suspend fun outgoing(): List<WorkoutRecord> {
        val state = store.data.first()
        return state.open.values.filter { it.isActive || state.isPending(it) }
    }

    override suspend fun acknowledged(): Map<String, Long> = store.data.first().acknowledged

    override suspend fun markAcknowledged(acks: Map<String, Long>) {
        store.updateData { it.withAcknowledged(acks) }
    }

    override suspend fun savedPeerRevisions(): Map<String, Long> = store.data.first().savedPeerRevisions
}
