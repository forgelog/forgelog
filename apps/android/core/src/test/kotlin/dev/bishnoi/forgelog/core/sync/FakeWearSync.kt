package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.core.db.repositories.SyncProfile
import dev.bishnoi.forgelog.core.db.repositories.SyncSnapshot
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutReceipt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonElement

/** A recognisable mailbox: the receipt's changed time identifies which desired state it carries. */
fun markerMailbox(marker: Long) = WorkoutMailbox(1, null, WorkoutReceipt("marker", 1, marker))

fun WorkoutMailbox.marker(): Long = watchReceipt!!.watchChangedAtMs

val emptySnapshot = SyncSnapshot(2, emptyList(), emptyList(), SyncProfile("", null as Sex?, null, null, null))

class FakeTransport : WearSyncTransport {
    val publishedMailboxes = mutableListOf<String>()
    val publishedSnapshots = mutableListOf<String>()
    var peer: String? = null
    var getPeerCalls = 0
    var getPeerFailure: Exception? = null
    var publishFailure: Exception? = null

    /** When set, every mailbox publish suspends until it completes. */
    var publishGate: CompletableDeferred<Unit>? = null
    var inFlight = 0
    var maxInFlight = 0

    /** When set, every snapshot publish suspends until it completes. */
    var snapshotGate: CompletableDeferred<Unit>? = null

    override suspend fun publishSnapshot(json: String) {
        snapshotGate?.await()
        publishFailure?.let { throw it }
        publishedSnapshots += json
    }

    override suspend fun publishWorkoutMailbox(json: String) {
        inFlight++
        maxInFlight = maxOf(maxInFlight, inFlight)
        try {
            publishGate?.await()
            publishFailure?.let { throw it }
            publishedMailboxes += json
        } finally {
            inFlight--
        }
    }

    override suspend fun getPeerWorkoutMailbox(): String? {
        getPeerCalls++
        getPeerFailure?.let { throw it }
        return peer
    }
}

class FakeSyncStore : SyncStore {
    var desired = markerMailbox(0)
    var desiredReadFailure: Exception? = null
    var applyResult = true
    var applyFailure: Exception? = null
    val applied = mutableListOf<JsonElement>()
    var applyInFlight = 0
    var maxApplyInFlight = 0
    var applyGate: CompletableDeferred<Unit>? = null
    var snapshotFailure: Exception? = null
    var snapshot = emptySnapshot

    override suspend fun getSnapshot(): SyncSnapshot {
        snapshotFailure?.let { throw it }
        return snapshot
    }

    override suspend fun applyWatchWorkoutMailbox(rawMailbox: JsonElement): Boolean {
        applyInFlight++
        maxApplyInFlight = maxOf(maxApplyInFlight, applyInFlight)
        try {
            applyGate?.await()
            applyFailure?.let { throw it }
            applied += rawMailbox
            return applyResult
        } finally {
            applyInFlight--
        }
    }

    var rejectedToRecover = 0

    override suspend fun retryRejectedWatchWorkouts(): Int = rejectedToRecover.also { rejectedToRecover = 0 }

    override suspend fun getDesiredWorkoutMailbox(): WorkoutMailbox {
        desiredReadFailure?.let { throw it }
        return desired
    }
}
