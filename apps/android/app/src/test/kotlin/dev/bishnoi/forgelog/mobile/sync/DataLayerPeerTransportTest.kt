package dev.bishnoi.forgelog.mobile.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMap
import dev.bishnoi.forgelog.core.sync.ReferenceSink
import dev.bishnoi.forgelog.sync.Acks
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeAcks
import dev.bishnoi.forgelog.sync.decodeWorkout
import dev.bishnoi.forgelog.sync.encodeWorkout
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class DataLayerPeerTransportTest {
    private val layer = FakeDataLayer()
    private val items = DataLayerItems(lazyOf<DataLayer>(layer), 30.seconds)
    private val transport = DataLayerPeerTransport(items)
    private val sink: ReferenceSink = DataLayerReferenceSink(items)
    private val workout = watchWorkout(exerciseId = "ex", exerciseType = "weight_reps")

    @Test
    fun `a workout goes to this device's path as an urgent gzip item`() = runTest {
        transport.publish(workout)

        val entry = layer.entry("/forgelog/v3/workout/phone/w1")!!
        assertTrue(entry.urgent)
        assertEquals(setOf(PayloadCodec.KEY), DataMap.fromByteArray(entry.data).keySet())
        assertEquals(workout, (decodeWorkout(layer.json("/forgelog/v3/workout/phone/w1")!!) as DecodeResult.Ok).value)
    }

    @Test
    fun `acks go to the phone acks path`() = runTest {
        transport.publishAcks(Acks(mapOf("w1" to 5L)))

        assertEquals(mapOf("w1" to 5L), (decodeAcks(layer.json(SyncPaths.acks(Writer.PHONE))!!) as DecodeResult.Ok).value.revisions)
    }

    @Test
    fun `withdrawing removes only this device's item, and a missing one is fine`() = runTest {
        transport.publish(workout)
        layer.inject(WATCH_NODE, "/forgelog/v3/workout/watch/w1", encodeWorkout(workout))

        transport.withdraw("w1")
        transport.withdraw("w1")

        assertEquals(emptyList<String>(), layer.paths())
        assertEquals(listOf("/forgelog/v3/workout/watch/w1"), layer.paths(WATCH_NODE))
    }

    @Test
    fun `reading the peer returns the watch's workouts and acks, and nothing of ours`() = runTest {
        transport.publish(workout)
        transport.publishAcks(Acks(mapOf("w1" to 1L)))
        layer.inject(WATCH_NODE, "/forgelog/v3/workout/watch/w1", "watch-one")
        layer.inject(WATCH_NODE, "/forgelog/v3/workout/watch/w2", "watch-two")
        layer.inject(WATCH_NODE, "/forgelog/v3/acks/watch", "acks-json")
        layer.inject(WATCH_NODE, "/forgelog/v3/routines", "not a workout")

        val peer = transport.readPeer()

        assertEquals(mapOf("w1" to "watch-one", "w2" to "watch-two"), peer.workouts)
        assertEquals("acks-json", peer.acks)
    }

    @Test
    fun `items written by this node under the watch paths are ignored`() = runTest {
        layer.inject(layer.localNode, "/forgelog/v3/workout/watch/w9", "ours")
        layer.inject(layer.localNode, "/forgelog/v3/acks/watch", "ours")

        val peer = transport.readPeer()

        assertTrue(peer.workouts.isEmpty())
        assertNull(peer.acks)
    }

    @Test
    fun `unreadable items are skipped and the rest are still read`() = runTest {
        layer.inject(WATCH_NODE, "/forgelog/v3/workout/watch/good", "fine")
        layer.injectRaw(WATCH_NODE, "/forgelog/v3/workout/watch/notgzip", FakeDataLayer.packed("/x", "plain".toByteArray()))
        layer.injectRaw(WATCH_NODE, "/forgelog/v3/workout/watch/nokey", DataMap().toByteArray())

        assertEquals(mapOf("good" to "fine"), transport.readPeer().workouts)
    }

    @Test
    fun `an oversized item is skipped`() = runTest {
        val bomb = java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(ByteArray(5 * 1024 * 1024)) } }
        layer.injectRaw(WATCH_NODE, "/forgelog/v3/workout/watch/big", FakeDataLayer.packed("/x", bomb.toByteArray()))

        assertTrue(transport.readPeer().workouts.isEmpty())
    }

    @Test
    fun `every query releases its buffer`() = runTest {
        layer.inject(WATCH_NODE, "/forgelog/v3/workout/watch/w1", "x")

        transport.readPeer()
        transport.ownPublished()

        assertEquals(layer.queries.get(), layer.releases.get())
        assertEquals(3, layer.queries.get())
    }

    @Test
    fun `own published ids are only this device's phone items`() = runTest {
        transport.publish(workout)
        layer.inject(layer.localNode, "/forgelog/v3/workout/watch/other", "x")
        layer.inject(WATCH_NODE, "/forgelog/v3/workout/phone/foreign", "x")

        assertEquals(setOf("w1"), transport.ownPublished())
    }

    @Test
    fun `a failing Data Layer call surfaces its exception`() = runTest {
        layer.failure = IOException("API unavailable")

        val thrown = runCatching { transport.publish(workout) }.exceptionOrNull()

        assertEquals("API unavailable", thrown?.message)
        assertTrue(runCatching { transport.readPeer() }.exceptionOrNull() is IOException)
    }

    @Test
    fun `the reference sink writes, reads back its own item and deletes`() = runTest {
        sink.put("/forgelog/v3/routines", """{"a":1}""")
        layer.inject(WATCH_NODE, "/forgelog/v3/profile", "not ours")

        assertEquals("""{"a":1}""", sink.readOwn("/forgelog/v3/routines"))
        assertNull(sink.readOwn("/forgelog/v3/profile"))
        sink.delete("/forgelog/v3/routines")
        assertNull(sink.readOwn("/forgelog/v3/routines"))
        assertTrue(layer.entry("/forgelog/v3/routines") == null)
    }

    @Test
    fun `a call that never completes times out with an IOException, not a cancellation`() = runTest {
        val never = com.google.android.gms.tasks.TaskCompletionSource<Any>()
        val hanging = object : DataLayer by layer {
            override fun put(request: com.google.android.gms.wearable.PutDataRequest) = never.task
        }
        val slow = DataLayerPeerTransport(DataLayerItems(lazyOf<DataLayer>(hanging), 30.seconds))

        val thrown = runCatching { slow.publish(workout) }.exceptionOrNull()

        assertTrue(thrown is IOException)
        assertEquals(30_000L, testScheduler.currentTime)
    }

    @Test
    fun `cancelling stops the wait and a late result is disposed`() = runTest {
        val source = com.google.android.gms.tasks.TaskCompletionSource<String>()
        val disposed = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { awaitTask(source.task, 30.seconds) { disposed += it } }
        job.cancelAndJoin()
        source.setResult("buffer")

        assertEquals(listOf("buffer"), disposed)
    }

    @Test
    fun `a result arriving after the timeout is disposed, and a delivered one is not`() = runTest {
        val source = com.google.android.gms.tasks.TaskCompletionSource<String>()
        val disposed = mutableListOf<String>()

        val thrown = runCatching { awaitTask(source.task, 1.seconds) { disposed += it } }.exceptionOrNull()
        source.setResult("late")
        assertEquals("ok", awaitTask(Tasks.forResult("ok"), 30.seconds) { disposed += it })

        assertTrue(thrown is IOException)
        assertEquals(listOf("late"), disposed)
    }
}
