package dev.bishnoi.forgelog.wear.sync

import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.WorkoutSyncEngine
import dev.bishnoi.forgelog.sync.Writer
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** A Data Layer event, already copied out of the callback's buffer. */
class ItemChange(val deleted: Boolean, val path: String, val nodeId: String, val payload: ByteArray?)

/**
 * Applies the phone's items as events report them. Each call returns only after the data is saved,
 * because the platform may stop the process once the listener service returns.
 */
class PhoneItemHandler(
    private val engine: WorkoutSyncEngine,
    private val reference: ReferenceSync,
    private val localNodeId: suspend () -> String?,
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) {
    /** One bad event is logged and skipped; the rest are still applied. */
    suspend fun handle(changes: List<ItemChange>) {
        val local = try {
            localNodeId()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        for (change in changes) {
            if (local != null && change.nodeId == local) continue
            try {
                apply(change)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Could not apply ${change.path}", e)
            }
        }
    }

    private suspend fun apply(change: ItemChange) {
        val path = change.path
        val workoutPrefix = SyncPaths.workoutPrefix(Writer.PHONE)
        when {
            path.startsWith(workoutPrefix) -> {
                val id = path.removePrefix(workoutPrefix)
                if (change.deleted) engine.handlePeerWorkoutRemoved(id) else text(change)?.let { engine.handlePeerWorkout(it) }
            }
            path == SyncPaths.acks(Writer.PHONE) -> if (!change.deleted) text(change)?.let { engine.handlePeerAcks(it) }
            path == SyncPaths.ROUTINES -> if (!change.deleted) text(change)?.let { reference.onList(it) }
            path.startsWith(SyncPaths.ROUTINE_PREFIX) ->
                if (change.deleted) reference.onRoutineRemoved(path) else text(change)?.let { reference.onRoutine(it) }
            path == SyncPaths.PROFILE -> if (!change.deleted) text(change)?.let { reference.onProfile(it) }
        }
    }

    private fun text(change: ItemChange): String? {
        val payload = change.payload
        if (payload == null) {
            log("No payload at ${change.path}", null)
            return null
        }
        return try {
            PayloadCodec.decode(payload)
        } catch (e: IOException) {
            log("Unreadable payload at ${change.path}", e)
            null
        }
    }
}
