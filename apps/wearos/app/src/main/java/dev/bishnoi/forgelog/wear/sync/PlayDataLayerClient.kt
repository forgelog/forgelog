package dev.bishnoi.forgelog.wear.sync

import android.content.Context
import android.net.Uri
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable

class PlayDataLayerClient(context: Context) : DataLayerClient {
    private val app = context.applicationContext
    private val data: DataClient get() = Wearable.getDataClient(app)

    @Volatile
    private var cachedNodeId: String? = null

    override suspend fun localNodeId(): String =
        cachedNodeId ?: Wearable.getNodeClient(app).localNode.await().id.also { cachedNodeId = it }

    override suspend fun put(path: String, payload: ByteArray) {
        val request = PutDataMapRequest.create(path).apply { dataMap.putByteArray(PayloadCodec.KEY, payload) }
            .asPutDataRequest()
            .setUrgent()
        data.putDataItem(request).await()
    }

    override suspend fun delete(path: String) {
        data.deleteDataItems(uri(localNodeId(), path)).await()
    }

    override suspend fun itemsAt(path: String) = query(path, DataClient.FILTER_LITERAL)

    override suspend fun itemsUnder(pathPrefix: String) = query(pathPrefix, DataClient.FILTER_PREFIX)

    private suspend fun query(path: String, filter: Int): List<RemoteItem> {
        val buffer = data.getDataItems(uri(ANY_NODE, path), filter).await { it.release() }
        try {
            return buffer.map { item ->
                val payload = runCatching { DataMapItem.fromDataItem(item).dataMap.getByteArray(PayloadCodec.KEY) }.getOrNull()
                RemoteItem(item.uri.path.orEmpty(), item.uri.host.orEmpty(), payload)
            }
        } finally {
            buffer.release()
        }
    }

    override suspend fun send(path: String): Int {
        val nodes = Wearable.getNodeClient(app).connectedNodes.await()
        for (node in nodes) Wearable.getMessageClient(app).sendMessage(node.id, path, ByteArray(0)).await()
        return nodes.size
    }

    private fun uri(host: String, path: String): Uri =
        Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).authority(host).path(path).build()

    private companion object {
        const val ANY_NODE = "*"
    }
}
