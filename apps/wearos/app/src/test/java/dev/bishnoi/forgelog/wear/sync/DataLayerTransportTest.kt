package dev.bishnoi.forgelog.wear.sync

import dev.bishnoi.forgelog.sync.Acks
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeAcks
import dev.bishnoi.forgelog.sync.decodeWorkout
import dev.bishnoi.forgelog.sync.encodeAcks
import dev.bishnoi.forgelog.sync.encodeWorkout
import dev.bishnoi.forgelog.wear.data.phoneStartedWorkout
import java.io.IOException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DataLayerTransportTest {
    private val layer = FakeDataLayer()
    private val client = FakeDataLayerClient(FakeDataLayer.WATCH_NODE, layer)
    private val transport = DataLayerTransport(client, timeoutMs = 1_000)
    private val phone = FakeDataLayerClient(FakeDataLayer.PHONE_NODE, layer)

    @Test
    fun `a workout is published gzipped under the watch path and withdrawn from it`() = runTest {
        val record = phoneStartedWorkout("w1")

        transport.publish(record)

        val path = "/forgelog/v3/workout/watch/w1"
        assertEquals(setOf(path), layer.paths(FakeDataLayer.WATCH_NODE))
        assertEquals(DecodeResult.Ok(record), decodeWorkout(layer.text(FakeDataLayer.WATCH_NODE, path)!!))

        transport.withdraw("w1")
        transport.withdraw("never-published")

        assertEquals(emptySet<String>(), layer.paths(FakeDataLayer.WATCH_NODE))
    }

    @Test
    fun `acks are published at the watch acks path`() = runTest {
        transport.publishAcks(Acks(mapOf("w1" to 5L)))

        val text = layer.text(FakeDataLayer.WATCH_NODE, SyncPaths.acks(Writer.WATCH))!!
        assertEquals(Acks(mapOf("w1" to 5L)), (decodeAcks(text) as DecodeResult.Ok).value)
    }

    @Test
    fun `the peer snapshot holds only the phone's workouts and acks`() = runTest {
        phone.put(SyncPaths.workout(Writer.PHONE, "p1"), PayloadCodec.encode(encodeWorkout(phoneStartedWorkout("p1"))))
        phone.put(SyncPaths.workout(Writer.PHONE, "p2"), "garbage".toByteArray())
        phone.put(SyncPaths.acks(Writer.PHONE), PayloadCodec.encode(encodeAcks(Acks(mapOf("w1" to 3L)))))
        phone.put(SyncPaths.ROUTINES, PayloadCodec.encode("{}"))
        transport.publish(phoneStartedWorkout("mine"))

        val snapshot = transport.readPeer()

        assertEquals(setOf("p1", "p2"), snapshot.workouts.keys)
        assertEquals(encodeWorkout(phoneStartedWorkout("p1")), snapshot.workouts["p1"])
        assertEquals("", snapshot.workouts["p2"])
        assertEquals(encodeAcks(Acks(mapOf("w1" to 3L))), snapshot.acks)
        assertEquals(setOf("mine"), transport.ownPublished())
    }

    @Test
    fun `another watch's items are not ours`() = runTest {
        FakeDataLayerClient("other-watch", layer).put(SyncPaths.workout(Writer.WATCH, "theirs"), PayloadCodec.encode("{}"))
        transport.publish(phoneStartedWorkout("mine"))

        assertEquals(setOf("mine"), transport.ownPublished())
    }

    @Test
    fun `no acks item reads as null`() = runTest {
        assertNull(transport.readPeer().acks)
    }

    @Test
    fun `a call that hangs fails with an IOException instead of a cancellation`() = runTest {
        val hanging = object : DataLayerClient by client {
            override suspend fun put(path: String, payload: ByteArray) = awaitCancellation()
        }

        val error = runCatching { DataLayerTransport(hanging, timeoutMs = 500).publish(phoneStartedWorkout("w1")) }.exceptionOrNull()

        assertTrue(error is IOException)
    }

    @Test
    fun `a failing client throws so the engine retries later`() = runTest {
        client.failWith = IOException("no phone")

        val error = runCatching { transport.readPeer() }.exceptionOrNull()

        assertEquals("no phone", error?.message)
    }
}
