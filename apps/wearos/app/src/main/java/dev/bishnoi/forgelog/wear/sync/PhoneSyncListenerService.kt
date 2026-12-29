package dev.bishnoi.forgelog.wear.sync

import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService
import dev.bishnoi.forgelog.wear.data.WearStoreProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "PhoneSyncListener"
private const val SAVE_TIMEOUT_MS = 20_000L

/**
 * Receives the phone's items. Play Services calls this on a background thread and the system may
 * stop the process as soon as it returns, so everything is saved (and acknowledged) before that.
 */
class PhoneSyncListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        val changes = try {
            dataEvents.mapNotNull(::toChange)
        } finally {
            dataEvents.release()
        }
        if (changes.isEmpty()) return
        try {
            val handler = WearStoreProvider.get(applicationContext).phoneItems
            val finished = runBlocking { withTimeoutOrNull(SAVE_TIMEOUT_MS) { handler.handle(changes) } }
            if (finished == null) Log.w(TAG, "Saving the phone's items took longer than ${SAVE_TIMEOUT_MS}ms")
        } catch (e: Exception) {
            Log.e(TAG, "Could not apply the phone's items", e)
        }
    }

    private fun toChange(event: DataEvent): ItemChange? = try {
        val deleted = event.type == DataEvent.TYPE_DELETED
        val uri = event.dataItem.uri
        val payload = if (deleted) null else DataMapItem.fromDataItem(event.dataItem).dataMap.getByteArray(PayloadCodec.KEY)
        ItemChange(deleted, uri.path.orEmpty(), uri.host.orEmpty(), payload)
    } catch (e: Exception) {
        Log.w(TAG, "Skipped an unreadable data event", e)
        null
    }
}
