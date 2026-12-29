package dev.bishnoi.forgelog.wear.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** The Play Services calls behind [DataLayerClient], against the emulator's own Data Layer. */
@RunWith(AndroidJUnit4::class)
class PlayDataLayerClientTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client = PlayDataLayerClient(context)

    // Not under the workout prefix: the app's own sync engine runs in this process and removes
    // workout items it does not know.
    private val path = "/forgelog-android-test/item"

    @Test
    fun anItemCanBeWrittenReadAndDeleted() = runBlocking {
        val payload = PayloadCodec.encode("""{"hello":"watch"}""")

        client.put(path, payload)
        val written = client.itemsAt(path).single()

        assertEquals(client.localNodeId(), written.nodeId)
        assertArrayEquals(payload, written.payload)

        // Both kinds of query: the sync code relies on a prefix query leaving out the prefix itself.
        assertEquals(listOf(path), client.itemsUnder("/forgelog-android-test/").map { it.path })
        assertEquals(emptyList<String>(), client.itemsUnder(path).map { it.path })

        client.delete(path)
        client.delete(path)

        assertEquals(emptyList<String>(), client.itemsAt(path).map { it.path })
    }

    @Test
    fun sendingWithNoConnectedPhoneReachesNoNode() = runBlocking {
        assertEquals(0, client.send("/forgelog/v3/request-sync"))
    }

    @Test
    fun aSyncRequestWithNoPhoneFailsWithoutThrowing() = runBlocking {
        val references = dev.bishnoi.forgelog.wear.data.WearStoreProvider.get(context).references

        assertFalse(SyncRequester(client, references, timeoutMs = 2_000).requestSync())
    }
}
