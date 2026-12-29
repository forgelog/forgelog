package dev.bishnoi.forgelog.sync

/**
 * In-memory device storage. [dropClosed] mimics the watch: a closed workout whose revision is
 * acknowledged is dropped and only its id is remembered, so a late copy cannot reopen it.
 */
internal class FakeStore(private val writer: Writer, private val dropClosed: Boolean = false) : WorkoutStore {
    val records = LinkedHashMap<String, WorkoutRecord>()
    val closedIds = HashSet<String>()
    private val acked = HashMap<String, Long>()
    private val savedPeer = HashMap<String, Long>()

    /** Ids for which saving fails. */
    val failingIds = HashSet<String>()

    /** Called after a merge was saved but before mergePeer returns (to simulate a crash). */
    var afterSave: (() -> Unit)? = null

    fun put(record: WorkoutRecord) {
        records[record.workoutId] = record
    }

    override suspend fun mergePeer(peer: WorkoutRecord): WorkoutRecord? {
        val id = peer.workoutId
        if (id in failingIds) error("disk full")
        val peerRevision = peer.revision(writer.other)
        if (id in closedIds) {
            if (peerRevision != null) savedPeer[id] = maxOf(savedPeer[id] ?: -1, peerRevision)
            return null
        }
        val merged = records[id]?.let { merge(it, peer) } ?: peer
        records[id] = merged
        if (peerRevision != null) savedPeer[id] = maxOf(savedPeer[id] ?: -1, peerRevision)
        afterSave?.invoke()
        return merged
    }

    private fun pending(record: WorkoutRecord): Boolean =
        record.revision(writer)?.let { it > (acked[record.workoutId] ?: -1) } ?: false

    override suspend fun outgoing(): List<WorkoutRecord> = records.values.filter { it.isActive || pending(it) }

    override suspend fun acknowledged(): Map<String, Long> = acked.toMap()

    override suspend fun markAcknowledged(acks: Map<String, Long>) {
        for ((id, revision) in acks) acked[id] = maxOf(acked[id] ?: -1, revision)
        if (dropClosed) {
            for (record in records.values.toList()) {
                if (!record.isActive && !pending(record)) {
                    records.remove(record.workoutId)
                    closedIds += record.workoutId
                }
            }
        }
    }

    override suspend fun savedPeerRevisions(): Map<String, Long> = savedPeer.toMap()
}

/** The data layer between two devices: each side writes its own items. */
internal class Air {
    val workouts = mapOf(PHONE to LinkedHashMap<String, String>(), WATCH to LinkedHashMap<String, String>())
    val acks = HashMap<Writer, String>()
}

internal class FakeTransport(private val me: Writer, private val air: Air) : PeerTransport {
    val airForTest get() = air
    var publishes = 0
    var withdraws = 0
    val publishedIds = mutableListOf<String>()
    val failPublishFor = HashSet<String>()
    var failReads = false

    override suspend fun publish(record: WorkoutRecord) {
        if (record.workoutId in failPublishFor) error("link down")
        air.workouts.getValue(me)[record.workoutId] = encodeWorkout(record)
        publishes++
        publishedIds += record.workoutId
    }

    override suspend fun withdraw(workoutId: String) {
        air.workouts.getValue(me).remove(workoutId)
        withdraws++
    }

    override suspend fun publishAcks(acks: Acks) {
        air.acks[me] = encodeAcks(acks)
    }

    override suspend fun readPeer(): PeerSnapshot {
        if (failReads) error("peer unreachable")
        return PeerSnapshot(air.workouts.getValue(me.other).toMap(), air.acks[me.other])
    }

    override suspend fun ownPublished(): Set<String> = air.workouts.getValue(me).keys.toSet()
}
