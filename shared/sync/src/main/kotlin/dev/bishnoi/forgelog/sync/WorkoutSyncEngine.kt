package dev.bishnoi.forgelog.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * Keeps this device's workouts and the peer's in step (rules in data/contracts/README.md):
 *
 * - A peer copy is merged and saved first, and only then acknowledged.
 * - This device's copy is published only while its own revision is above what the peer
 *   acknowledged, so edits that came from the peer are never echoed back.
 * - An active workout's item stays published; a closed one is withdrawn once acknowledged.
 * - A copy that cannot be read or saved is logged and left unacknowledged; it never blocks others.
 *
 * One worker coroutine on [scope] does everything in turn: peer events are applied one at a time
 * and any number of [onLocalChange] calls before the next pass become a single publish pass.
 * Failures are logged and retried on the next event or [refresh]; there are no timers.
 * CancellationException is always rethrown. Calls to the engine after [scope] ends throw
 * CancellationException (suspending) or do nothing (the non-suspending ones).
 */
class WorkoutSyncEngine(
    private val writer: Writer,
    private val scope: CoroutineScope,
    private val store: WorkoutStore,
    private val transport: PeerTransport,
    private val clock: () -> Long,
    private val log: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
) {
    private val mutableStatus = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = mutableStatus.asStateFlow()

    private sealed interface Command {
        val done: CompletableDeferred<Boolean>
    }

    private class PeerWorkout(val payload: String, override val done: CompletableDeferred<Boolean>) : Command
    private class PeerAcks(val payload: String, override val done: CompletableDeferred<Boolean>) : Command
    private class PeerRemoved(val workoutId: String, override val done: CompletableDeferred<Boolean>) : Command
    private class Refresh(override val done: CompletableDeferred<Boolean>) : Command

    private val inbox = Channel<Command>(Channel.UNLIMITED)
    private val localChanged = Channel<Unit>(Channel.CONFLATED)
    private val worker: Job = scope.launch(start = CoroutineStart.LAZY) { runWorker() }

    // State below is touched only by the worker.
    private val lastPublished = HashMap<String, Long>() // workout id to the revision published this run
    private var ownItems: MutableSet<String>? = null // our published ids, null until read
    private var peerItems: MutableSet<String>? = null // the peer's published ids, null until known
    private var lastAcks: Map<String, Long>? = null

    /** Starts the worker and reads everything the peer has written. Safe to call again. */
    fun start() {
        refresh()
    }

    /** Re-reads the peer's items and reconciles. */
    fun refresh() {
        submit(Refresh(CompletableDeferred()))
    }

    /** The peer's copy of a workout changed. Returns at once; see [handlePeerWorkout] to wait for the save. */
    fun onPeerWorkout(payload: String) {
        submit(PeerWorkout(payload, CompletableDeferred()))
    }

    fun onPeerAcks(payload: String) {
        submit(PeerAcks(payload, CompletableDeferred()))
    }

    fun onPeerWorkoutRemoved(workoutId: String) {
        submit(PeerRemoved(workoutId, CompletableDeferred()))
    }

    /** Something in the local store changed: publish what needs publishing. Calls coalesce. */
    fun onLocalChange() {
        worker.start()
        localChanged.trySend(Unit)
    }

    /**
     * Returns once [payload] is merged, saved and acknowledged as far as possible (true), or was unreadable, could not be saved
     * (false, logged), or was deliberately ignored (true). Meant for platform callbacks that must
     * not return before the data is safe.
     */
    suspend fun handlePeerWorkout(payload: String): Boolean = request { PeerWorkout(payload, it) }

    suspend fun handlePeerAcks(payload: String): Boolean = request { PeerAcks(payload, it) }

    suspend fun handlePeerWorkoutRemoved(workoutId: String): Boolean = request { PeerRemoved(workoutId, it) }

    /** Returns once the peer's items have been read and applied (true if all of them were saved). */
    suspend fun refreshNow(): Boolean = request { Refresh(it) }

    private suspend fun request(build: (CompletableDeferred<Boolean>) -> Command): Boolean {
        val command = build(CompletableDeferred())
        if (!submit(command)) throw CancellationException("Sync engine stopped")
        return command.done.await()
    }

    private fun submit(command: Command): Boolean {
        worker.start()
        return inbox.trySend(command).isSuccess
    }

    private suspend fun runWorker() {
        try {
            while (true) {
                // The first branch wins when both are ready: apply peer data before publishing.
                select<Unit> {
                    inbox.onReceive { execute(it) }
                    localChanged.onReceive {
                        readPeerOnce()
                        reconcile()
                    }
                }
            }
        } finally {
            inbox.close()
            while (true) inbox.tryReceive().getOrNull()?.done?.cancel() ?: break
        }
    }

    private suspend fun execute(command: Command) {
        val ok = try {
            if (command !is Refresh) readPeerOnce()
            when (command) {
                is PeerWorkout -> applyPeerWorkout(command.payload)
                is PeerAcks -> applyPeerAcks(command.payload)
                is PeerRemoved -> forgetPeerItem(command.workoutId)
                is Refresh -> readPeer()
            }
        } catch (e: CancellationException) {
            command.done.cancel(e)
            throw e
        } catch (e: Exception) {
            fail("Unexpected sync failure", e)
            false
        }
        val reconciled = try {
            reconcile()
        } finally {
            // Only now: the process may be stopped once a platform callback returns, and the peer is
            // waiting for the acknowledgement. The result still says only whether the data was saved.
            command.done.complete(ok)
        }
        if (command is Refresh && ok && reconciled) mutableStatus.update { it.copy(lastError = null) }
    }

    private fun fail(message: String, cause: Throwable?) {
        log(message, cause)
        val detail = cause?.message?.let { ": $it" } ?: ""
        mutableStatus.update { it.copy(lastError = message + detail) }
    }

    private fun contact() {
        val now = clock()
        mutableStatus.update { it.copy(lastPeerContactMs = now) }
    }

    // A process may be started just to deliver one event. Without knowing what both devices have
    // published it could neither withdraw a closed workout nor drop an old acknowledgement.
    private suspend fun readPeerOnce() {
        if (peerItems == null || ownItems == null) readPeer()
    }

    private suspend fun readPeer(): Boolean {
        val snapshot = try {
            transport.readPeer()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail("Could not read the peer's items", e)
            return false
        }
        contact()
        peerItems = snapshot.workouts.keys.toMutableSet()
        ownItems = try {
            transport.ownPublished().toMutableSet()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail("Could not list our published items", e)
            ownItems
        }
        var ok = true
        for ((_, payload) in snapshot.workouts) ok = applyPeerWorkout(payload) && ok
        snapshot.acks?.let { ok = applyPeerAcks(it) && ok }
        return ok
    }

    private suspend fun forgetPeerItem(workoutId: String): Boolean = try {
        // Before the first refresh the peer's items are unknown: start from what we have saved.
        val items = peerItems ?: store.savedPeerRevisions().keys.toMutableSet().also { peerItems = it }
        items.remove(workoutId)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fail("Could not read what was saved from the peer", e)
        false
    }

    private suspend fun applyPeerWorkout(payload: String): Boolean {
        val peer = when (val result = decodeWorkout(payload)) {
            is DecodeResult.Ok -> result.value
            is DecodeResult.Rejected -> {
                fail("Ignored an unreadable workout from the peer (${result.reason})", null)
                return false
            }
        }
        return try {
            store.mergePeer(peer)
            peerItems?.add(peer.workoutId)
            contact()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail("Could not save the peer's workout ${peer.workoutId}", e)
            false
        }
    }

    private suspend fun applyPeerAcks(payload: String): Boolean {
        val acks = when (val result = decodeAcks(payload)) {
            is DecodeResult.Ok -> result.value
            is DecodeResult.Rejected -> {
                fail("Ignored unreadable acks from the peer (${result.reason})", null)
                return false
            }
        }
        return try {
            store.markAcknowledged(acks.revisions)
            contact()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail("Could not save the peer's acks", e)
            false
        }
    }

    /** Publishes, withdraws and acknowledges as needed. Returns false if anything failed. */
    private suspend fun reconcile(): Boolean {
        var ok = true
        val outgoing: List<WorkoutRecord>
        val acknowledged: Map<String, Long>
        try {
            outgoing = store.outgoing()
            acknowledged = store.acknowledged()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail("Could not read the local workouts", e)
            return false
        }
        val keep = HashSet<String>() // ids whose published item must stay
        for (record in outgoing) {
            val id = record.workoutId
            val revision = record.revision(writer)
            val pending = revision != null && revision > (acknowledged[id] ?: -1L)
            if (pending) {
                keep += id
                if (lastPublished[id] != revision) ok = guarded("Could not publish workout $id") {
                    transport.publish(record)
                    lastPublished[id] = revision!!
                    ownItems?.add(id)
                } && ok
            } else if (record.isActive) {
                keep += id
            }
        }
        for (id in ownItems.orEmpty().toList()) {
            if (id in keep) continue
            ok = guarded("Could not withdraw workout $id") {
                transport.withdraw(id)
                ownItems?.remove(id)
                lastPublished.remove(id)
            } && ok
        }
        return publishAcks() && ok
    }

    private suspend fun publishAcks(): Boolean {
        val saved = try {
            store.savedPeerRevisions()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail("Could not read what was saved from the peer", e)
            return false
        }
        // An ack goes once the item it refers to is gone from the peer.
        val present = peerItems
        val desired = if (present == null) saved else saved.filterKeys { it in present }
        if (desired == lastAcks) return true
        return guarded("Could not publish acks") {
            transport.publishAcks(Acks(desired))
            lastAcks = desired
        }
    }

    private suspend fun guarded(message: String, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fail(message, e)
        false
    }
}
