package dev.bishnoi.forgelog.mobile.sync

import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import dev.bishnoi.forgelog.mobile.ForgeLogApplication
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val TAG = "WearSyncListener"
internal const val REQUEST_SYNC_PATH = "/request-sync"

/**
 * Woken by Play Services when the watch writes its workout mailbox or asks for a snapshot, even
 * when the app is not running (the process may then exist only for this callback, with no UI).
 * Callbacks run on a background thread, so each one finishes its database work (bounded by
 * [callbackTimeout]) before returning, and nothing is thrown back into Play Services.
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
        for (event in events) {
            try {
                handleDataEvent(event)
            } catch (error: Exception) {
                // One bad event must not stop the rest of the batch.
                Log.w(TAG, "Skipping unreadable data event", error)
            }
        }
    }

    private fun handleDataEvent(event: DataEvent) {
        if (event.type != DataEvent.TYPE_CHANGED) return
        val item = event.dataItem
        if (item.uri.path != WATCH_WORKOUT_MAILBOX_PATH) return
        val payload = item.payloadOrNull() ?: return
        wearSync().applyPeerMailboxPayloadBlocking(payload, callbackTimeout)
    }

    internal fun handleMessage(path: String) {
        if (path != REQUEST_SYNC_PATH) return
        wearSync().publishSyncSnapshotBlocking(callbackTimeout)
    }

    private fun wearSync() = (application as ForgeLogApplication).container.wearSync
}
