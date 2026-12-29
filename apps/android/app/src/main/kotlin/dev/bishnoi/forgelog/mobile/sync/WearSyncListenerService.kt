package dev.bishnoi.forgelog.mobile.sync

import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import dev.bishnoi.forgelog.mobile.ForgeLogApplication
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.Writer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "WearSyncListener"

/**
 * Woken by Play Services when the watch writes or removes a workout, writes its acks, or asks for
 * the reference data, even when the app is not running (the process may then exist only for this
 * callback, with no UI). Callbacks run on a background thread, so each one finishes its work
 * (bounded by [callbackTimeout]) before returning, and nothing is thrown back into Play Services.
 */
class WearSyncListenerService : WearableListenerService() {
    internal var callbackTimeout: Duration = 20.seconds

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        try {
            handleDataEvents(dataEvents)
        } catch (error: Exception) {
            Log.w(TAG, "onDataChanged failed", error)
        } finally {
            dataEvents.release()
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        try {
            handleMessage(messageEvent.path)
        } catch (error: Exception) {
            Log.w(TAG, "onMessageReceived failed", error)
        }
    }

    internal fun handleDataEvents(events: Iterable<DataEvent>) {
        var savedWorkout = false
        for (event in events) {
            try {
                savedWorkout = handleDataEvent(event) || savedWorkout
            } catch (error: Exception) {
                // One bad event must not stop the rest of the batch.
                Log.w(TAG, "Skipping unreadable data event", error)
            }
        }
        // A finished watch workout can set new records, which the watch compares its next one with.
        // Without the UI nothing else would publish them.
        if (savedWorkout) bounded { container().referencePublisher.publish() }
    }

    /** Returns true if a watch workout was saved. */
    private fun handleDataEvent(event: DataEvent): Boolean {
        val item = event.dataItem
        val path = item.uri.path ?: return false
        val engine = container().engine
        val workoutPrefix = SyncPaths.workoutPrefix(Writer.WATCH)
        val changed = event.type == DataEvent.TYPE_CHANGED
        when {
            path.startsWith(workoutPrefix) -> {
                val id = path.removePrefix(workoutPrefix)
                if (id.isEmpty() || '/' in id) return false
                if (changed) {
                    val json = payloadOf(item, path) ?: return false
                    return bounded { engine.handlePeerWorkout(json) } == true
                } else {
                    bounded { engine.handlePeerWorkoutRemoved(id) }
                }
            }
            path == SyncPaths.acks(Writer.WATCH) && changed -> {
                val json = payloadOf(item, path) ?: return false
                bounded { engine.handlePeerAcks(json) }
            }
        }
        return false
    }

    private fun payloadOf(item: com.google.android.gms.wearable.DataItem, path: String): String? = try {
        val bytes = com.google.android.gms.wearable.DataMapItem.fromDataItem(item).dataMap.getByteArray(PayloadCodec.KEY)
        bytes?.let(PayloadCodec::decode).also { if (it == null) Log.w(TAG, "No payload at $path") }
    } catch (error: Exception) {
        Log.w(TAG, "Unreadable payload at $path", error)
        null
    }

    internal fun handleMessage(path: String) {
        if (path != SyncPaths.REQUEST_SYNC) return
        bounded { container().referencePublisher.publish(everything = true) }
        bounded { container().engine.refreshNow() }
    }

    private fun <T : Any> bounded(block: suspend () -> T): T? {
        val finished = runBlocking { withTimeoutOrNull(callbackTimeout) { block() } }
        if (finished == null) Log.w(TAG, "Callback did not finish within $callbackTimeout")
        return finished
    }

    private fun container() = (application as ForgeLogApplication).container
}
