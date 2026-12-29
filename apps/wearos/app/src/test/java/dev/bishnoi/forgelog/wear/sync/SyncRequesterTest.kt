package dev.bishnoi.forgelog.wear.sync

import dev.bishnoi.forgelog.sync.RoutineList
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.wear.data.FakeDataStore
import dev.bishnoi.forgelog.wear.data.ReferenceRepository
import dev.bishnoi.forgelog.wear.data.ReferenceState
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SyncRequesterTest {
    private val references = ReferenceRepository(FakeDataStore(ReferenceState(list = RoutineList(emptyList(), 1_000))))
    private val client = FakeDataLayerClient(FakeDataLayer.WATCH_NODE, FakeDataLayer())
    private val requester = SyncRequester(client, references, timeoutMs = 15_000)

    @Test
    fun `it succeeds only when a newer routine list arrives`() = runTest {
        client.onSend = { references.applyList(RoutineList(emptyList(), 2_000)) }

        assertTrue(requester.requestSync())
        assertEquals(listOf(SyncPaths.REQUEST_SYNC), client.sent)
    }

    @Test
    fun `a list that is not newer does not count`() = runTest {
        client.onSend = { references.applyList(RoutineList(emptyList(), 1_000)) }

        assertFalse(requester.requestSync())
        assertEquals(15_000L, currentTime)
    }

    @Test
    fun `no answer within the timeout is a failure`() = runTest {
        val result = async { requester.requestSync() }
        advanceTimeBy(14_999)
        assertFalse(result.isCompleted)

        advanceTimeBy(2)

        assertFalse(result.await())
    }

    @Test
    fun `a late answer after the timeout does not turn it into a success`() = runTest {
        assertFalse(requester.requestSync())

        references.applyList(RoutineList(emptyList(), 3_000))

        assertEquals(1, client.sent.size)
    }

    @Test
    fun `no connected phone fails at once`() = runTest {
        client.connectedNodes = 0

        assertFalse(requester.requestSync())
        assertEquals(0L, currentTime)
    }

    @Test
    fun `a failing send is a failure and is logged`() = runTest {
        client.failWith = IOException("gms down")
        val logs = mutableListOf<String>()

        assertFalse(SyncRequester(client, references, log = { message, _ -> logs += message }).requestSync())
        assertEquals(1, logs.size)
    }

    @Test
    fun `a first sync with no list yet succeeds on any list`() = runTest {
        val fresh = ReferenceRepository(FakeDataStore(ReferenceState()))
        client.onSend = { fresh.applyList(RoutineList(emptyList(), 0)) }

        assertTrue(SyncRequester(client, fresh).requestSync())
    }
}
