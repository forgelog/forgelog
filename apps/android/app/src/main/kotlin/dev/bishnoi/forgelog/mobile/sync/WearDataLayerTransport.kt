package dev.bishnoi.forgelog.mobile.sync

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataItemBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import dev.bishnoi.forgelog.core.sync.WearSyncTransport
import java.io.IOException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal const val SNAPSHOT_PATH = "/sync-snapshot"
internal const val PHONE_WORKOUT_MAILBOX_PATH = "/workout-mailbox/phone"
internal const val WATCH_WORKOUT_MAILBOX_PATH = "/workout-mailbox/watch"
internal const val PAYLOAD_KEY = "payload"
internal const val TIMESTAMP_KEY = "timestamp"

/** The two Data Layer calls the transport makes (a seam, because `DataClient` is a final-ish class). */
internal interface DataLayer {
    fun put(request: PutDataRequest): Task<*>

    fun peerItems(): Task<DataItemBuffer>
}

private class PlayServicesDataLayer(private val client: DataClient) : DataLayer {
    override fun put(request: PutDataRequest): Task<*> = client.putDataItem(request)

    override fun peerItems(): Task<DataItemBuffer> = client.dataItems
}

/** The payload string of a mailbox/snapshot data item, or null when it has none. */
internal fun DataItem.payloadOrNull(): String? = DataMapItem.fromDataItem(this).dataMap.getString(PAYLOAD_KEY)

/**
 * Wear Data Layer transport (Play Services Wearable). Data items persist on the node and reach
 * the watch whenever it next connects. Calls suspend instead of blocking, are cancellable, give
 * up after [timeout] with an [IOException], and always release the buffers Play Services hands
 * out. With no Play Services or no paired watch they fail with an exception the sync service
 * swallows.
 */
class WearDataLayerTransport internal constructor(
    private val dataLayer: Lazy<DataLayer>,
    private val timeout: Duration = 30.seconds,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : WearSyncTransport {
    constructor(context: Context) : this(lazy { PlayServicesDataLayer(Wearable.getDataClient(context.applicationContext)) })

    override suspend fun publishSnapshot(json: String) {
        put(buildSnapshotRequest(json, nowMs()))
    }

    override suspend fun publishWorkoutMailbox(json: String) {
        put(buildWorkoutMailboxRequest(json))
    }

    override suspend fun getPeerWorkoutMailbox(): String? {
        val items = awaitTask(dataLayer.value.peerItems(), timeout) { it.release() }
        try {
            return watchMailboxPayload(items)
        } finally {
            items.release()
        }
    }

    private suspend fun put(request: PutDataRequest) {
        awaitTask(dataLayer.value.put(request), timeout) {}
    }

    internal companion object {
        fun buildSnapshotRequest(json: String, timestamp: Long): PutDataRequest =
            PutDataMapRequest.create(SNAPSHOT_PATH).apply {
                dataMap.putString(PAYLOAD_KEY, json)
                dataMap.putLong(TIMESTAMP_KEY, timestamp)
            }.asPutDataRequest().setUrgent()

        /** Deliberately has no timestamp: an identical mailbox must not look like a new write. */
        fun buildWorkoutMailboxRequest(json: String): PutDataRequest =
            PutDataMapRequest.create(PHONE_WORKOUT_MAILBOX_PATH).apply {
                dataMap.putString(PAYLOAD_KEY, json)
            }.asPutDataRequest().setUrgent()
    }
}

/** The watch's mailbox payload among [items], or null when it has not written one. */
internal fun watchMailboxPayload(items: Iterable<DataItem>): String? =
    items.firstOrNull { it.uri.path == WATCH_WORKOUT_MAILBOX_PATH }?.payloadOrNull()

/**
 * Suspends until [task] completes. Cancelling the caller stops the wait (a result arriving
 * afterwards, or after a timeout, is passed to [dispose]); [timeout] turns into an
 * [IOException], never a cancellation, so callers cannot mistake it for their own being cancelled.
 */
internal suspend fun <T> awaitTask(task: Task<T>, timeout: Duration, dispose: (T) -> Unit): T {
    // Boxed so a task that legitimately completes with null is not mistaken for a timeout.
    val outcome = withTimeoutOrNull(timeout) {
        suspendCancellableCoroutine<Box<T>> { continuation ->
            task.addOnCompleteListener(DirectExecutor) { done ->
                val failure = done.exception
                when {
                    done.isCanceled -> continuation.resumeWithException(IOException("Data Layer call cancelled"))
                    failure != null -> continuation.resumeWithException(failure)
                    else -> continuation.resume(Box(done.result)) { _, boxed, _ -> dispose(boxed.value) }
                }
            }
        }
    }
    return (outcome ?: throw IOException("Data Layer call timed out after $timeout")).value
}

private class Box<T>(val value: T)

private object DirectExecutor : Executor {
    override fun execute(command: Runnable) = command.run()
}
