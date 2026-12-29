package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.db.repositories.WorkoutMerge
import dev.bishnoi.forgelog.core.db.repositories.WorkoutRecords
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.WorkoutStore
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeWorkout
import kotlinx.coroutines.CancellationException

/**
 * The phone's storage for the sync engine. Every query touches only the workouts that can matter
 * (active, or with phone edits the watch has not saved), never the whole history.
 *
 * [onMerged] runs after a watch copy changed what is stored, so the UI can reload. [log] gets ids
 * and reasons only, never workout content.
 */
class PhoneWorkoutStore(
    private val store: MobileStore,
    private val onMerged: () -> Unit = {},
    private val log: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
) : WorkoutStore {
    private val db get() = store.database

    override suspend fun mergePeer(peer: WorkoutRecord): WorkoutRecord {
        val merged = db.transaction { WorkoutMerge.mergePeer(it, peer) }
        if (merged.changed) onMerged()
        return merged.record
    }

    override suspend fun outgoing(): List<WorkoutRecord> = WorkoutRecords.outgoing(db).mapNotNull { json ->
        when (val result = decodeWorkout(json)) {
            is DecodeResult.Ok -> result.value
            is DecodeResult.Rejected -> {
                log("Skipped an unreadable stored workout (${result.reason})", null)
                null
            }
        }
    }

    // Only for the workouts in [outgoing], which is all the engine looks up.
    override suspend fun acknowledged(): Map<String, Long> = WorkoutRecords.acknowledged(db)

    override suspend fun markAcknowledged(acks: Map<String, Long>) {
        if (acks.isEmpty()) return
        db.transaction { tx -> for ((id, revision) in acks) WorkoutRecords.markAcknowledged(tx, id, revision) }
    }

    override suspend fun savedPeerRevisions(): Map<String, Long> = WorkoutRecords.savedPeerRevisions(db)
}
