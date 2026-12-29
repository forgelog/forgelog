package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.db.repositories.SyncSnapshot
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Events pushed up from the Data Layer listener service. */
sealed interface WearSyncEvent {
    /** The watch wrote a new mailbox; [payload] is its opaque JSON text. */
    data class PeerWorkoutMailbox(val payload: String) : WearSyncEvent

    /** The watch asked for a fresh reference snapshot. */
    data object SyncRequested : WearSyncEvent
}

/**
 * Byte mover between the Wear Data Layer and the mailbox reducer; the Android implementation
 * (Play Services Wearable) lives in the app module. Mirrors apps/mobile/modules/wear-sync:
 * `publishSnapshot`, `publishWorkoutMailbox`, `getPeerWorkoutMailbox` and the two events.
 */
interface WearSyncTransport {
    suspend fun publishSnapshot(json: String)

    suspend fun publishWorkoutMailbox(json: String)

    /** The watch's last durable mailbox, or null when it has not written one. */
    suspend fun getPeerWorkoutMailbox(): String?

    val events: Flow<WearSyncEvent>
}

/** The persistence operations the sync service needs (implemented by `MobileStore.sync`). */
interface SyncStore {
    suspend fun getSnapshot(): SyncSnapshot

    suspend fun applyWatchWorkoutMailbox(rawMailbox: JsonElement): Boolean

    suspend fun getDesiredWorkoutMailbox(): WorkoutMailbox
}

class WearSyncService(
    private val store: SyncStore,
    private val transport: WearSyncTransport,
    private val signal: WorkoutMailboxSignal,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private var started = false

    @Volatile
    private var publishRequested = false
    private var publishPump: Job? = null

    /** Wires the transport events and the local publish signal (once) and refreshes from the watch. */
    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
        }
        signal.registerPublisher { requestPublish() }
        scope.launch {
            transport.events.collect { event ->
                when (event) {
                    is WearSyncEvent.PeerWorkoutMailbox -> try {
                        applyPeerMailboxPayload(event.payload)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        false
                    }
                    WearSyncEvent.SyncRequested -> scope.launch { publishSyncSnapshot() }
                }
            }
        }
        scope.launch { refreshWorkoutMailbox() }
    }

    /** Applies the watch's mailbox through the persisted reducer, then publishes the committed desired state. */
    suspend fun applyPeerMailboxPayload(payload: String): Boolean {
        val raw: JsonElement = try {
            Json.parseToJsonElement(payload)
        } catch (_: SerializationException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false
        }
        val accepted = store.applyWatchWorkoutMailbox(raw)
        if (accepted) {
            signal.notifyApplied()
            publishWorkoutMailbox()
        }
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
        requestPublish().join()
    }

    private fun requestPublish(): Job = synchronized(lock) {
        publishRequested = true
        publishPump ?: scope.launch { runPublishPump() }.also { pump ->
            publishPump = pump
            pump.invokeOnCompletion {
                val again = synchronized(lock) {
                    publishPump = null
                    publishRequested
                }
                if (again) requestPublish()
            }
        }
    }

    private suspend fun runPublishPump() {
        while (publishRequested) {
            publishRequested = false
            try {
                val mailbox = store.getDesiredWorkoutMailbox()
                transport.publishWorkoutMailbox(WorkoutSyncJson.encodeToString(WorkoutMailbox.serializer(), mailbox))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Desired state is durable; startup or a later local/peer event retries it.
            }
        }
    }

    /** Best-effort publication of the reference snapshot (read failures propagate, transport failures do not). */
    suspend fun publishSyncSnapshot() {
        val snapshot = store.getSnapshot()
        try {
            transport.publishSnapshot(snapshot.toJsonString())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // No reachable watch — nothing to sync to right now.
        }
    }
}
