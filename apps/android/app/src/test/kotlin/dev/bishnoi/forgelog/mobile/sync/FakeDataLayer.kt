package dev.bishnoi.forgelog.mobile.sync

import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataItemAsset
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel

/** An in-memory Data Layer: items keyed by writing node and path, with "peer" items injected by tests. */
internal class FakeDataLayer(val localNode: String = "phone-node") : DataLayer {
    class Entry(val host: String, val path: String, val data: ByteArray, val urgent: Boolean)

    private val entries = LinkedHashMap<Pair<String, String>, Entry>()

    /** One element per put or delete, so tests wait for background work without sleeping. */
    val changes = Channel<Unit>(Channel.UNLIMITED)
    val releases = AtomicInteger()
    val queries = AtomicInteger()

    @Volatile var failure: Exception? = null

    @Synchronized fun entry(path: String, host: String = localNode): Entry? = entries[host to path]

    @Synchronized fun paths(host: String = localNode): List<String> = entries.values.filter { it.host == host }.map { it.path }

    /** The decoded JSON of this device's item at [path]. */
    fun json(path: String): String? = entry(path)?.let { PayloadCodec.decode(dataMapBytes(it.data)) }

    fun inject(host: String, path: String, json: String) = injectRaw(host, path, packed(path, PayloadCodec.encode(json)))

    @Synchronized fun injectRaw(host: String, path: String, data: ByteArray) {
        entries[host to path] = Entry(host, path, data, urgent = false)
    }

    @Synchronized fun remove(host: String, path: String) {
        entries.remove(host to path)
    }

    override fun put(request: PutDataRequest): Task<*> {
        failure?.let { return Tasks.forException<Any>(it) }
        val path = request.uri.path!!
        synchronized(this) { entries[localNode to path] = Entry(localNode, path, request.data!!, request.isUrgent) }
        changes.trySend(Unit)
        return Tasks.forResult(null)
    }

    override fun delete(uri: Uri): Task<*> {
        failure?.let { return Tasks.forException<Any>(it) }
        check(uri.host == localNode) { "only this device's items can be deleted, not ${uri.host}" }
        synchronized(this) { entries.remove(localNode to uri.path!!) }
        changes.trySend(Unit)
        return Tasks.forResult(null)
    }

    override fun items(uri: Uri, prefix: Boolean): Task<ItemList> {
        failure?.let { return Tasks.forException<ItemList>(it) }
        queries.incrementAndGet()
        val path = uri.path!!
        val found = synchronized(this) {
            // As Play Services does it: a prefix query leaves out an item at exactly that path.
            entries.values.filter { uri.host == "*" || uri.host == it.host }
                .filter { if (prefix) it.path != path && it.path.startsWith(path) else it.path == path }
                .map { item(it.host, it.path, it.data) }
        }
        return Tasks.forResult(
            object : ItemList {
                override fun iterator() = found.iterator()

                override fun release() {
                    releases.incrementAndGet()
                }
            },
        )
    }

    override fun localNodeId(): Task<String> = Tasks.forResult(localNode)

    companion object {
        fun packed(path: String, gz: ByteArray): ByteArray =
            PutDataMapRequest.create(path).apply { dataMap.putByteArray(PayloadCodec.KEY, gz) }.asPutDataRequest().data!!

        fun dataMapBytes(data: ByteArray): ByteArray = DataMap.fromByteArray(data).getByteArray(PayloadCodec.KEY)!!

        fun item(host: String, path: String, data: ByteArray): DataItem = object : DataItem {
            private var bytes = data
            override fun getUri(): Uri = Uri.parse("wear://$host$path")
            override fun setData(data: ByteArray?): DataItem = apply { bytes = checkNotNull(data) }
            override fun getAssets(): Map<String, DataItemAsset> = emptyMap()
            override fun getData(): ByteArray = bytes
            override fun freeze(): DataItem = this
            override fun isDataValid(): Boolean = true
        }
    }
}
