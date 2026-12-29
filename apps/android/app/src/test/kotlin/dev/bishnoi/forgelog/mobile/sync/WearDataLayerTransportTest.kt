package dev.bishnoi.forgelog.mobile.sync

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataItemBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataItemAsset
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The Data Layer request shapes are a wire contract with the watch app: do not change them. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class WearDataLayerTransportTest {
    private class ClientScript(
        val putResult: () -> Task<*> = { Tasks.forResult(null) },
        val peerResult: () -> Task<DataItemBuffer> = { TaskCompletionSource<DataItemBuffer>().task },
    ) : DataLayer {
        val puts = mutableListOf<PutDataRequest>()

        override fun put(request: PutDataRequest): Task<*> {
            puts += request
            return putResult()
        }

        override fun peerItems(): Task<DataItemBuffer> = peerResult()
    }

    private fun transport(script: ClientScript, now: Long = 42L) =
        WearDataLayerTransport(lazyOf<DataLayer>(script), 30.seconds) { now }

    @Test
    fun `snapshot request uses the snapshot path, is urgent and carries payload and timestamp`() {
        val timestamp = 1_725_000_000_000L
        val request = WearDataLayerTransport.buildSnapshotRequest("""{"routines":[]}""", timestamp)
        val map = DataMap.fromByteArray(checkNotNull(request.data))

        assertEquals("/sync-snapshot", request.uri.path)
        assertTrue(request.isUrgent)
        assertEquals("""{"routines":[]}""", map.getString("payload"))
        assertEquals(timestamp, map.getLong("timestamp"))
        assertEquals(setOf("payload", "timestamp"), map.keySet())
    }

    @Test
    fun `mailbox request is urgent, on the phone path, and has no timestamp`() {
        val payload = """{"protocol_version":1,"candidate":null,"watch_receipt":null}"""
        val request = WearDataLayerTransport.buildWorkoutMailboxRequest(payload)
        val map = DataMap.fromByteArray(checkNotNull(request.data))

        assertEquals("/workout-mailbox/phone", request.uri.path)
        assertTrue(request.isUrgent)
        assertEquals(payload, map.getString("payload"))
        assertEquals(setOf("payload"), map.keySet())
    }

    @Test
    fun `publishing sends the built requests to the data client, stamping snapshots with the clock`() = runTest {
        val script = ClientScript()
        val transport = transport(script, now = 777L)

        transport.publishSnapshot("snap")
        transport.publishWorkoutMailbox("box")

        assertEquals(listOf("/sync-snapshot", "/workout-mailbox/phone"), script.puts.map { it.uri.path })
        assertEquals(777L, DataMap.fromByteArray(checkNotNull(script.puts[0].data)).getLong("timestamp"))
        assertEquals("box", DataMap.fromByteArray(checkNotNull(script.puts[1].data)).getString("payload"))
    }

    @Test
    fun `a failing Data Layer call surfaces its exception`() = runTest {
        val failure = IOException("API unavailable")
        val transport = transport(ClientScript(putResult = { Tasks.forException<Any>(failure) }))

        val thrown = runCatching { transport.publishWorkoutMailbox("x") }.exceptionOrNull()
        assertTrue(thrown is IOException)
        assertEquals("API unavailable", thrown?.message)
    }

    @Test
    fun `a call that never completes times out with an IOException, not a cancellation`() = runTest {
        val never = TaskCompletionSource<DataItem>()
        val transport = transport(ClientScript(putResult = { never.task }))

        val thrown = runCatching { transport.publishWorkoutMailbox("x") }.exceptionOrNull()

        assertTrue(thrown is IOException)
        assertEquals(30_000L, testScheduler.currentTime)
    }

    @Test
    fun `publishing suspends instead of blocking the calling thread`() = runTest {
        val never = TaskCompletionSource<DataItem>()
        val transport = transport(ClientScript(putResult = { never.task }))

        val job: Job = launch(start = CoroutineStart.UNDISPATCHED) { transport.publishSnapshot("x") }

        // Control came back here while the call is still pending.
        assertTrue(job.isActive)
        job.cancelAndJoin()
    }

    @Test
    fun `cancelling stops the wait and a late result is disposed`() = runTest {
        val source = TaskCompletionSource<String>()
        val disposed = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitTask(source.task, 30.seconds) { disposed += it }
        }
        job.cancelAndJoin()
        assertTrue(job.isCancelled)

        source.setResult("buffer")

        assertEquals(listOf("buffer"), disposed)
    }

    @Test
    fun `a result arriving after the timeout is disposed`() = runTest {
        val source = TaskCompletionSource<String>()
        val disposed = mutableListOf<String>()

        val thrown = runCatching { awaitTask(source.task, 1.seconds) { disposed += it } }.exceptionOrNull()
        assertTrue(thrown is IOException)
        source.setResult("late")

        assertEquals(listOf("late"), disposed)
    }

    @Test
    fun `a delivered result is returned and not disposed`() = runTest {
        val disposed = mutableListOf<String>()

        assertEquals("ok", awaitTask(Tasks.forResult("ok"), 30.seconds) { disposed += it })

        assertTrue(disposed.isEmpty())
    }

    @Test
    fun `only the watch mailbox item is read as the peer mailbox`() {
        val phone = item("/workout-mailbox/phone", "phone")
        val nested = item("/workout-mailbox/watch/extra", "nested")
        val watch = item("/workout-mailbox/watch", "watch")
        val snapshot = item("/sync-snapshot", "snapshot")

        assertEquals("watch", watchMailboxPayload(listOf(phone, nested, snapshot, watch)))
        assertNull(watchMailboxPayload(listOf(phone, nested, snapshot)))
        assertNull(watchMailboxPayload(emptyList()))
    }

    @Test
    fun `an item without a payload yields none`() {
        val empty = PutDataMapRequest.create("/workout-mailbox/watch").asPutDataRequest()
        assertNull(watchMailboxPayload(listOf(fakeItem("/workout-mailbox/watch", checkNotNull(empty.data)))))
        assertFalse(watchMailboxPayload(listOf(item("/workout-mailbox/watch", "x"))).isNullOrEmpty())
    }

    private fun item(path: String, payload: String): DataItem {
        val request = PutDataMapRequest.create(path).apply { dataMap.putString("payload", payload) }.asPutDataRequest()
        return fakeItem(path, checkNotNull(request.data))
    }
}

internal fun fakeItem(path: String, bytes: ByteArray): DataItem = object : DataItem {
    private var data = bytes
    override fun getUri(): Uri = Uri.parse("wear://self$path")
    override fun setData(data: ByteArray?): DataItem = apply { this.data = checkNotNull(data) }
    override fun getAssets(): Map<String, DataItemAsset> = emptyMap()
    override fun getData(): ByteArray = data
    override fun freeze(): DataItem = this
    override fun isDataValid(): Boolean = true
}
