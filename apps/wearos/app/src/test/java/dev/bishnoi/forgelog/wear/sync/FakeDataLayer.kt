package dev.bishnoi.forgelog.wear.sync

/** The Data Layer between two nodes: items by (node, path). Each node writes only its own. */
class FakeDataLayer {
    val items = LinkedHashMap<Pair<String, String>, ByteArray>()

    /** Events not yet delivered, by receiving node. */
    private val pending = HashMap<String, MutableList<ItemChange>>()
    private val nodes = listOf(WATCH_NODE, PHONE_NODE)

    fun put(node: String, path: String, payload: ByteArray) {
        items[node to path] = payload
        for (other in nodes.filter { it != node }) pending.getOrPut(other) { mutableListOf() } += ItemChange(false, path, node, payload)
    }

    fun delete(node: String, path: String) {
        if (items.remove(node to path) == null) return
        for (other in nodes.filter { it != node }) pending.getOrPut(other) { mutableListOf() } += ItemChange(true, path, node, null)
    }

    fun take(node: String): List<ItemChange> = pending.remove(node).orEmpty()

    fun text(node: String, path: String): String? = items[node to path]?.let(PayloadCodec::decode)

    fun paths(node: String): Set<String> = items.keys.filter { it.first == node }.mapTo(HashSet()) { it.second }

    companion object {
        const val WATCH_NODE = "watch-node"
        const val PHONE_NODE = "phone-node"
    }
}

class FakeDataLayerClient(private val node: String, private val layer: FakeDataLayer) : DataLayerClient {
    var connectedNodes = 1
    val sent = mutableListOf<String>()
    var onSend: suspend () -> Unit = {}
    var failWith: Exception? = null

    override suspend fun localNodeId() = node

    override suspend fun put(path: String, payload: ByteArray) {
        failWith?.let { throw it }
        layer.put(node, path, payload)
    }

    override suspend fun delete(path: String) {
        failWith?.let { throw it }
        layer.delete(node, path)
    }

    override suspend fun itemsAt(path: String) = query { it == path }

    // As Play Services does it: a prefix query leaves out an item at exactly that path.
    override suspend fun itemsUnder(pathPrefix: String) = query { it != pathPrefix && it.startsWith(pathPrefix) }

    private fun query(matches: (String) -> Boolean): List<RemoteItem> {
        failWith?.let { throw it }
        return layer.items.filterKeys { matches(it.second) }.map { (key, bytes) -> RemoteItem(key.second, key.first, bytes) }
    }

    override suspend fun send(path: String): Int {
        failWith?.let { throw it }
        sent += path
        onSend()
        return connectedNodes
    }
}
