package dev.bishnoi.forgelog.mobile.sync

import android.content.Context
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataItemBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import java.io.IOException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** The Data Layer calls the sync code makes (a seam, because `DataClient` is hard to fake). */
internal interface DataLayer {
    fun put(request: PutDataRequest): Task<*>

    fun delete(uri: Uri): Task<*>

    /** Items at [uri]; [prefix] matches every path that starts with it. */
    fun items(uri: Uri, prefix: Boolean): Task<ItemList>

    fun localNodeId(): Task<String>
}

/** The items of one query. Must be released when read. */
internal interface ItemList : Iterable<DataItem> {
    fun release()
}

private class BufferItemList(private val buffer: DataItemBuffer) : ItemList {
    override fun iterator(): Iterator<DataItem> = buffer.iterator()

    override fun release() = buffer.release()
}

private class PlayServicesDataLayer(context: Context) : DataLayer {
    private val client: DataClient = Wearable.getDataClient(context)
    private val nodes = Wearable.getNodeClient(context)

    override fun put(request: PutDataRequest): Task<*> = client.putDataItem(request)

    override fun delete(uri: Uri): Task<*> = client.deleteDataItems(uri)

    override fun items(uri: Uri, prefix: Boolean): Task<ItemList> =
        client.getDataItems(uri, if (prefix) DataClient.FILTER_PREFIX else DataClient.FILTER_LITERAL)
            .continueWith { BufferItemList(it.result) }

    override fun localNodeId(): Task<String> = nodes.localNode.continueWith { it.result.id }
}

/** One readable item: [host] is the id of the node that wrote it. */
internal class StoredItem(val host: String, val path: String, val json: String)

/**
 * Typed access to Data Layer items for the transport and the reference sink. Calls suspend, are
 * cancellable, give up after [timeout] with an [IOException], and always release the buffers
 * Play Services hands out. An unreadable item is logged by path and skipped.
 */
internal class DataLayerItems(
    private val dataLayer: Lazy<DataLayer>,
    private val timeout: Duration = 30.seconds,
    private val log: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
) {
    constructor(context: Context, log: (String, Throwable?) -> Unit) :
        this(lazy<DataLayer> { PlayServicesDataLayer(context.applicationContext) }, log = log)

    @Volatile private var cachedLocalNode: String? = null

    suspend fun localNode(): String = cachedLocalNode
        ?: awaitTask(dataLayer.value.localNodeId(), timeout) {}.also { cachedLocalNode = it }

    suspend fun put(path: String, json: String) {
        val request = PutDataMapRequest.create(path).apply {
            dataMap.putByteArray(PayloadCodec.KEY, PayloadCodec.encode(json))
        }.asPutDataRequest().setUrgent()
        awaitTask(dataLayer.value.put(request), timeout) {}
    }

    /** Removes this device's item; removing a missing one is not an error. */
    suspend fun delete(path: String) {
        awaitTask(dataLayer.value.delete(uri(localNode(), path)), timeout) {}
    }

    suspend fun read(path: String, prefix: Boolean): List<StoredItem> {
        val buffer = awaitTask(dataLayer.value.items(uri(ANY_NODE, path), prefix), timeout) { it.release() }
        try {
            return buffer.mapNotNull { item -> storedOrNull(item) }
        } finally {
            buffer.release()
        }
    }

    private fun storedOrNull(item: DataItem): StoredItem? {
        val path = item.uri.path.orEmpty()
        return try {
            val bytes = DataMapItem.fromDataItem(item).dataMap.getByteArray(PayloadCodec.KEY)
            if (bytes == null) {
                log("Skipped item without a payload at $path", null)
                null
            } else {
                StoredItem(item.uri.host.orEmpty(), path, PayloadCodec.decode(bytes))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Skipped unreadable item at $path", e)
            null
        }
    }

    private fun uri(host: String, path: String): Uri =
        Uri.Builder().scheme("wear").authority(host).path(path).build()

    private companion object {
        /** A query without a host finds nothing, and reports no error. */
        const val ANY_NODE = "*"
    }
}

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
