package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeWorkout
import dev.bishnoi.forgelog.sync.encodeWorkout
import dev.bishnoi.forgelog.sync.merge
import dev.bishnoi.forgelog.sync.revision

internal object WorkoutMerge {
    /**
     * Merges the watch's copy into the stored one and saves the result with what is derived from
     * it. Meant to run inside one transaction: a failure (for example a finished workout with an
     * exercise type this version does not know) leaves nothing saved, and so nothing acknowledged.
     * The peer revision recorded is the received copy's, not the merged one's, which merging a
     * deletion can lower.
     */
    suspend fun mergePeer(db: DatabaseExecutor, peer: WorkoutRecord): MergeResult {
        val local = WorkoutRecords.find(db, peer.workoutId)
        val merged = if (local != null) merge(local, peer) else peer
        WorkoutRecords.save(db, merged, peer.revision(Writer.WATCH))
        val changed = merged != local
        if (changed) WorkoutProjection.apply(db, merged)
        return MergeResult(merged, changed)
    }

    class MergeResult(val record: WorkoutRecord, val changed: Boolean)
}
