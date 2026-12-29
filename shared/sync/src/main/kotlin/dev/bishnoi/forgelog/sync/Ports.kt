package dev.bishnoi.forgelog.sync

/**
 * An app's storage for workouts, as the [WorkoutSyncEngine] needs it. All calls may be slow and
 * may throw; the engine treats a throw as "not done" and retries on the next event or refresh.
 */
interface WorkoutStore {
    /**
     * Atomically loads this device's copy of [peer]'s workout, merges, and saves. Returns the saved
     * record. Throws if it could not save, in which case nothing was saved.
     *
     * A device that has already closed, acknowledged and dropped this workout returns null and
     * saves nothing: a late copy must not reopen it. Either way, when this returns normally
     * `savedPeerRevisions()[workoutId]` is at least `peer.revision(peerWriter)` of the copy that
     * was received. Take it from [peer], not from the merged record: merging can lower a revision
     * (a deleted exercise drops the stamps inside it), and an ack below what the peer sent would
     * keep it publishing for ever.
     */
    suspend fun mergePeer(peer: WorkoutRecord): WorkoutRecord?

    /** Records that are active, or whose own revision is above [acknowledged]. Records that are closed and acknowledged may be left out. */
    suspend fun outgoing(): List<WorkoutRecord>

    /** For each workout, the highest own revision the peer has acknowledged. Durable. */
    suspend fun acknowledged(): Map<String, Long>

    /** Remembers [acks] (workout id to own revision the peer saved), keeping the higher value per id. Durable. */
    suspend fun markAcknowledged(acks: Map<String, Long>)

    /**
     * For each workout, the highest peer revision this device has saved. Durable and updated in
     * the same step as the save in [mergePeer], so a crash between saving and acknowledging
     * loses nothing: the acknowledgement is simply sent after the restart.
     */
    suspend fun savedPeerRevisions(): Map<String, Long>
}

/** What the peer has written, as raw payloads. */
class PeerSnapshot(
    /** Workout id to the payload of the peer's copy. */
    val workouts: Map<String, String>,
    /** The peer's acks item, or null if it has none. */
    val acks: String?,
)

/**
 * Moves records between the two devices. It works on records, not paths, so a transport without
 * paths (Apple's WatchConnectivity) can implement it too. Implementations encode with
 * [encodeWorkout] and [encodeAcks], should time out rather than hang, and throw on failure.
 */
interface PeerTransport {
    /** Writes (replaces) this device's copy of the workout. */
    suspend fun publish(record: WorkoutRecord)

    /** Removes this device's copy of the workout; removing a missing one is not an error. */
    suspend fun withdraw(workoutId: String)

    /** Replaces this device's acks item. */
    suspend fun publishAcks(acks: Acks)

    /** Reads everything the peer has written. */
    suspend fun readPeer(): PeerSnapshot

    /** Ids of this device's own published workout items. */
    suspend fun ownPublished(): Set<String>
}

data class SyncStatus(
    /** Clock reading of the last successful exchange with the peer's data, or null if none yet. */
    val lastPeerContactMs: Long? = null,
    /** The most recent failure, cleared by the next fully successful refresh. */
    val lastError: String? = null,
)
