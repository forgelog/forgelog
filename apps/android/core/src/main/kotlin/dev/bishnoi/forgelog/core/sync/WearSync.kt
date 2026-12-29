package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.db.repositories.SyncSnapshot
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Byte mover between the Wear Data Layer and the mailbox reducer; the Android implementation
 * (Play Services Wearable) lives in the app module. Incoming watch data does not come through
 * here: the app's listener service calls [WearSyncService] directly.
 */
interface WearSyncTransport {
    suspend fun publishSnapshot(json: String)

    suspend fun publishWorkoutMailbox(json: String)

    /** The watch's last durable mailbox, or null when it has not written one. */
    suspend fun getPeerWorkoutMailbox(): String?
}

/** The persistence operations the sync service needs (implemented by `MobileStore.sync`). */
interface SyncStore {
    suspend fun getSnapshot(): SyncSnapshot

    suspend fun applyWatchWorkoutMailbox(rawMailbox: JsonElement): Boolean

    /** Gives finished watch workouts that could not be saved earlier another try; returns how many now are. */
    suspend fun retryRejectedWatchWorkouts(): Int

    suspend fun getDesiredWorkoutMailbox(): WorkoutMailbox
}

/**
 * @param databaseChanges emits after every committed write. The reference snapshot (routines,
 * records, profile) follows from it, so no screen has to remember to tell the watch.
 */
class WearSyncService(
    private val store: SyncStore,
    private val transport: WearSyncTransport,
    private val signal: WorkoutMailboxSignal,
    private val scope: CoroutineScope,
    private val databaseChanges: Flow<Unit>,
) {
    private val lock = Any()
    private var started = false

    // Publish pump state, all guarded by [lock]. A request gets the next generation number and
    // is complete once a pass that began after it has finished.
    private var requestedGeneration = 0L
    private var publishedGeneration = 0L
    private var publishPump: Job? = null
    private val waiters = ArrayList<Pair<Long, CompletableDeferred<Unit>>>()

    /** Serialises applying peer mailboxes, so the same payload from two sources never interleaves. */
    private val applyLock = Mutex()

    /** Serialises snapshot publishes, so an older snapshot never lands after a newer one. */
    private val snapshotLock = Mutex()

    /** The snapshot the watch is known to have, or null when unsure. Guarded by [snapshotLock]. */
    private var lastPublishedSnapshot: String? = null

    /** Wires the local publish signal (once) and refreshes from the watch. Returns immediately. */
    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
        }
        signal.registerPublisher { requestPublish() }
        scope.launch {
            val recovered = runQuietly { applyLock.withLock { store.retryRejectedWatchWorkouts() } } ?: 0
            if (recovered > 0) signal.notifyApplied()
            refreshWorkoutMailbox()
        }
        scope.launch {
            // Quietly, because the flow itself fails when the database could not be opened.
            runQuietly {
                // Wait for writes to settle: finishing a set or saving a routine commits in bursts.
                databaseChanges.collectLatest {
                    delay(SNAPSHOT_SETTLE_TIME)
                    runQuietly { publishSnapshot(onlyIfChanged = true) }
                }
            }
        }
    }

    /** Fire-and-forget [refreshWorkoutMailbox]; never fails the caller. */
    fun requestRefresh(): Job = scope.launch { refreshWorkoutMailbox() }

    /** Fire-and-forget [publishSyncSnapshot]; a failure to read the snapshot is dropped. */
    fun requestSnapshotPublish(): Job = scope.launch { runQuietly { publishSyncSnapshot() } }

    /**
     * For callbacks that must finish their work before returning (Play Services may stop the
     * process right afterwards): applies [payload] and waits at most [timeout] on the calling
     * (non-UI) thread. The work is not cancelled on timeout; it carries on in the service scope.
     * Returns whether the payload was accepted; false on failure or timeout.
     */
    fun applyPeerMailboxPayloadBlocking(payload: String, timeout: Duration): Boolean =
        awaitBlocking(timeout) { applyPeerMailboxPayload(payload) } ?: false

    /** Blocking counterpart of [requestSnapshotPublish] with the same bounded-wait semantics. */
    fun publishSyncSnapshotBlocking(timeout: Duration) {
        awaitBlocking(timeout) { publishSyncSnapshot() }
    }

    private fun <T> awaitBlocking(timeout: Duration, block: suspend () -> T): T? {
        val work = scope.async { runQuietly(block) }
        return runBlocking { withTimeoutOrNull(timeout) { work.await() } }
    }

    private suspend fun <T> runQuietly(block: suspend () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /**
     * Applies the watch's mailbox through the persisted reducer, then publishes the committed
     * desired state. Returns false for an unparseable or rejected payload.
     */
    suspend fun applyPeerMailboxPayload(payload: String): Boolean {
        val raw: JsonElement = try {
            Json.parseToJsonElement(payload)
        } catch (_: SerializationException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false
        }
        val accepted = applyLock.withLock {
            store.applyWatchWorkoutMailbox(raw).also { if (it) signal.notifyApplied() }
        }
        if (accepted) publishWorkoutMailbox()
        return accepted
    }

    suspend fun refreshWorkoutMailbox() {
        var published = false
        try {
            val peer = transport.getPeerWorkoutMailbox()
            if (peer != null) published = applyPeerMailboxPayload(peer)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // A missing or unreachable watch is normal; the next foreground/live event retries.
        }
        if (!published) publishWorkoutMailbox()
    }

    /** Publishes the durable desired mailbox. Concurrent requests coalesce into one more pass. */
    suspend fun publishWorkoutMailbox() {
        requestPublish().await()
    }

    private fun requestPublish(): CompletableDeferred<Unit> {
        val done = CompletableDeferred<Unit>()
        synchronized(lock) {
            requestedGeneration++
            waiters.add(requestedGeneration to done)
            if (publishPump == null) {
                val pump = scope.launch { runPublishPump() }
                publishPump = pump
                // Also runs when the scope is already cancelled and the pump never starts.
                pump.invokeOnCompletion { abandonPublishPump(pump) }
            }
        }
        return done
    }

    /** A pump that ended normally already cleared itself; only a cancelled one is still registered. */
    private fun abandonPublishPump(pump: Job) {
        val released = synchronized(lock) {
            if (publishPump !== pump) return
            publishPump = null
            waiters.map { it.second }.also { waiters.clear() }
        }
        released.forEach { it.complete(Unit) }
    }

    private suspend fun runPublishPump() {
        while (true) {
            val target = synchronized(lock) {
                if (publishedGeneration == requestedGeneration) {
                    publishPump = null
                    return
                }
                requestedGeneration
            }
            try {
                val mailbox = store.getDesiredWorkoutMailbox()
                transport.publishWorkoutMailbox(WorkoutSyncJson.encodeToString(WorkoutMailbox.serializer(), mailbox))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Desired state is durable; startup or a later local/peer event retries it.
            }
            val finished = synchronized(lock) {
                publishedGeneration = target
                val (done, pending) = waiters.partition { it.first <= target }
                waiters.clear()
                waiters.addAll(pending)
                done
            }
            finished.forEach { it.second.complete(Unit) }
        }
    }

    /**
     * Best-effort publication of the reference snapshot (read failures propagate, transport
     * failures do not). Always sends, because the watch asks for it when it may have lost its copy.
     */
    suspend fun publishSyncSnapshot() = publishSnapshot(onlyIfChanged = false)

    private suspend fun publishSnapshot(onlyIfChanged: Boolean) = snapshotLock.withLock {
        val json = store.getSnapshot().toJsonString()
        if (onlyIfChanged && json == lastPublishedSnapshot) return@withLock
        // Unknown until the send returns: one that is cancelled or times out may still go through.
        lastPublishedSnapshot = null
        try {
            transport.publishSnapshot(json)
            lastPublishedSnapshot = json
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // No reachable watch — nothing to sync to right now.
        }
    }

    private companion object {
        val SNAPSHOT_SETTLE_TIME = 1.seconds
    }
}
