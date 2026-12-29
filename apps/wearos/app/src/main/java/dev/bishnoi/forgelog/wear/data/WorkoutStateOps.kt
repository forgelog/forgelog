package dev.bishnoi.forgelog.wear.data

import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.merge
import dev.bishnoi.forgelog.sync.revision

internal const val MAX_CLOSED_REMEMBERED = 200

internal fun WorkoutState.isClosedId(id: String): Boolean = closed.any { it.id == id }

/** True while the watch has an own revision the phone has not acknowledged. */
internal fun WorkoutState.isPending(record: WorkoutRecord): Boolean =
    record.revision(Writer.WATCH)?.let { it > (acknowledged[record.workoutId] ?: -1L) } ?: false

/**
 * Applies the phone's copy: merge, remember the revision received, and drop what is finished.
 * Returns the merged record, or null when the copy was ignored (a closed id, or a finished or
 * discarded workout the watch never had).
 */
internal fun WorkoutState.mergePeer(peer: WorkoutRecord): Pair<WorkoutState, WorkoutRecord?> {
    val id = peer.workoutId
    // From the received copy: merging in a deletion can lower a revision.
    val received = peer.revision(Writer.PHONE)
    val saved = if (received == null) savedPeerRevisions else savedPeerRevisions + (id to maxOf(received, savedPeerRevisions[id] ?: -1L))
    val existing = open[id]
    if (isClosedId(id)) return copy(savedPeerRevisions = saved).settled() to null
    if (existing == null && !peer.isActive) {
        val next = copy(savedPeerRevisions = saved, closed = closed + ClosedWorkout(id, peer.lifecycle.stamp.ms))
        return next.settled() to null
    }
    val merged = existing?.let { merge(it, peer) } ?: peer
    return copy(open = open + (id to merged), savedPeerRevisions = saved).settled() to merged
}

internal fun WorkoutState.withAcknowledged(acks: Map<String, Long>): WorkoutState {
    val known = acks.filterKeys { it in open }
    val merged = acknowledged.toMutableMap()
    for ((id, revision) in known) merged[id] = maxOf(revision, merged[id] ?: -1L)
    return copy(acknowledged = merged).settled()
}

/**
 * Drops closed workouts the phone has acknowledged (remembering their ids) and bounds everything
 * that outlives a record: the closed ids, saved peer revisions and per-workout bookkeeping.
 */
internal fun WorkoutState.settled(): WorkoutState {
    val dropped = open.values.filter { !it.isActive && !isPending(it) }
    val remaining = open - dropped.map { it.workoutId }.toSet()
    val known = closed.mapTo(HashSet()) { it.id }
    val newlyClosed = dropped.filter { known.add(it.workoutId) }.map { ClosedWorkout(it.workoutId, it.lifecycle.stamp.ms) }
    val remembered = (closed + newlyClosed)
        .sortedWith(compareByDescending<ClosedWorkout> { it.closedAtMs }.thenBy { it.id })
        .take(MAX_CLOSED_REMEMBERED)
    val tracked = remaining.keys + remembered.map { it.id }
    return copy(
        open = remaining,
        closed = remembered,
        acknowledged = acknowledged.filterKeys { it in remaining },
        savedPeerRevisions = savedPeerRevisions.filterKeys { it in tracked },
        uiOverlay = uiOverlay.filterKeys { id -> remaining[id]?.isActive == true },
    )
}
