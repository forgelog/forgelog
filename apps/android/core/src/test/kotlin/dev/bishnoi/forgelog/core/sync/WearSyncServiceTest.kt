package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.seconds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Concurrency and failure behaviour of [WearSyncService] against fakes. Everything runs on one
 * virtual-time dispatcher, so interleavings are exact and nothing sleeps. Ports the cases of
 * apps/mobile/src/sync/__tests__/wearSync.test.ts that are not about the removed JS event bridge.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WearSyncServiceTest {
    private val store = FakeSyncStore()
    private val transport = FakeTransport()
    private val signal = WorkoutMailboxSignal()
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    private fun TestScope.service() = WearSyncService(store, transport, signal, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()), changes)

    private fun published(): List<Long> = transport.publishedMailboxes.map {
        WorkoutSyncJson.decodeFromString(WorkoutMailbox.serializer(), it).marker()
    }

    @Test
    fun `start is idempotent`() = runTest {
        val service = service()
        service.start()
        service.start()
        advanceUntilIdle()

        assertEquals(1, transport.getPeerCalls)
        assertEquals(1, transport.publishedMailboxes.size)
    }

    @Test
    fun `start registers the local publish signal`() = runTest {
        val service = service()
        service.start()
        advanceUntilIdle()
        store.desired = markerMailbox(7)

        signal.signalPublisher()
        advanceUntilIdle()

        assertEquals(listOf(0L, 7L), published())
    }

    @Test
    fun `start does not wait for the watch`() = runTest {
        service().start()
        // Nothing has run yet: start only schedules the refresh.
        assertEquals(0, transport.getPeerCalls)
    }

    @Test
    fun `concurrent publishes coalesce and the last state wins`() = runTest {
        val service = service()
        service.start()
        advanceUntilIdle()
        transport.publishedMailboxes.clear()
        val gate = CompletableDeferred<Unit>()
        transport.publishGate = gate

        store.desired = markerMailbox(1)
        signal.signalPublisher()
        advanceUntilIdle() // first pass is now blocked in the transport
        for (marker in 2L..6L) {
            store.desired = markerMailbox(marker)
            signal.signalPublisher()
        }
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        // One pass already in flight read marker 1; the five later requests share one more pass.
        assertEquals(listOf(1L, 6L), published())
        assertEquals(1, transport.maxInFlight)
    }

    @Test
    fun `publishWorkoutMailbox returns only after a pass that started after the request`() = runTest {
        val service = service()
        val gate = CompletableDeferred<Unit>()
        transport.publishGate = gate
        store.desired = markerMailbox(1)
        val first = async { service.publishWorkoutMailbox() }
        advanceUntilIdle()

        store.desired = markerMailbox(2)
        val second = async { service.publishWorkoutMailbox() }
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(first.isCompleted)
        assertTrue(second.isCompleted)
        assertEquals(listOf(1L, 2L), published())
    }

    @Test
    fun `callers waiting on a pass are not released by an earlier pass`() = runTest {
        val service = service()
        val gate = CompletableDeferred<Unit>()
        transport.publishGate = gate
        val first = async { service.publishWorkoutMailbox() }
        advanceUntilIdle()
        val second = async { service.publishWorkoutMailbox() }
        advanceUntilIdle()

        // Both wait: the first pass is blocked in the transport.
        assertFalse(first.isCompleted)
        assertFalse(second.isCompleted)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(first.isCompleted && second.isCompleted)
    }

    @Test
    fun `transport failure is swallowed and a later signal retries`() = runTest {
        val service = service()
        service.start()
        advanceUntilIdle()
        transport.publishedMailboxes.clear()
        transport.publishFailure = IOException("offline")
        store.desired = markerMailbox(3)

        service.publishWorkoutMailbox()
        assertEquals(emptyList(), published())

        transport.publishFailure = null
        signal.signalPublisher()
        advanceUntilIdle()
        assertEquals(listOf(3L), published())
    }

    @Test
    fun `desired-state read failure is swallowed`() = runTest {
        val service = service()
        store.desiredReadFailure = IllegalStateException("storage unavailable")

        service.publishWorkoutMailbox()

        assertEquals(emptyList(), published())
        store.desiredReadFailure = null
        service.publishWorkoutMailbox()
        assertEquals(listOf(0L), published())
    }

    @Test
    fun `unparseable peer payload is dropped`() = runTest {
        val service = service()

        assertFalse(service.applyPeerMailboxPayload("not-json{{"))
        assertFalse(service.applyPeerMailboxPayload(""))

        assertEquals(0, store.applied.size)
        assertEquals(0, transport.publishedMailboxes.size)
    }

    @Test
    fun `an accepted peer mailbox notifies listeners then publishes the committed desired state`() = runTest {
        val service = service()
        val order = mutableListOf<String>()
        signal.subscribeApplied { order += "applied:${transport.publishedMailboxes.size}" }
        store.desired = markerMailbox(9)

        assertTrue(service.applyPeerMailboxPayload("""{"protocol_version":1,"candidate":null,"watch_receipt":null}"""))

        assertEquals(listOf("applied:0"), order)
        assertEquals(listOf(9L), published())
    }

    @Test
    fun `a rejected peer mailbox is neither announced nor published`() = runTest {
        val service = service()
        store.applyResult = false
        var notified = 0
        signal.subscribeApplied { notified++ }

        assertFalse(service.applyPeerMailboxPayload("{}"))

        assertEquals(0, notified)
        assertEquals(0, transport.publishedMailboxes.size)
    }

    @Test
    fun `refresh reduces the durable peer mailbox then publishes`() = runTest {
        val service = service()
        transport.peer = """{"protocol_version":1,"candidate":null,"watch_receipt":null}"""
        store.desired = markerMailbox(4)

        service.refreshWorkoutMailbox()

        assertEquals(1, store.applied.size)
        assertEquals(listOf(4L), published())
    }

    @Test
    fun `refresh without a peer mailbox just publishes the desired state`() = runTest {
        val service = service()

        service.refreshWorkoutMailbox()

        assertEquals(0, store.applied.size)
        assertEquals(listOf(0L), published())
    }

    @Test
    fun `refresh survives an unreachable watch and a failing reducer`() = runTest {
        val service = service()
        transport.getPeerFailure = IOException("no watch")
        service.refreshWorkoutMailbox()
        assertEquals(listOf(0L), published())

        transport.getPeerFailure = null
        transport.peer = "{}"
        store.applyFailure = IllegalStateException("disk full")
        service.refreshWorkoutMailbox()
        assertEquals(listOf(0L, 0L), published())
    }

    @Test
    fun `the same payload from two sources is applied one at a time and published once more`() = runTest {
        val service = service()
        val gate = CompletableDeferred<Unit>()
        store.applyGate = gate
        transport.peer = """{"protocol_version":1,"candidate":null,"watch_receipt":null}"""
        store.desired = markerMailbox(5)

        val viaListener = async { service.applyPeerMailboxPayload(transport.peer!!) }
        val viaRefresh = async { service.refreshWorkoutMailbox() }
        advanceUntilIdle()
        assertEquals(1, store.applyInFlight)
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(viaListener.await())
        viaRefresh.await()
        assertEquals(1, store.maxApplyInFlight)
        assertEquals(2, store.applied.size)
        assertEquals(5L, published().last())
        assertEquals(1, transport.maxInFlight)
    }

    @Test
    fun `snapshot publication swallows transport failures but surfaces read failures`() = runTest {
        val service = service()
        service.publishSyncSnapshot()
        assertEquals(1, transport.publishedSnapshots.size)

        transport.publishFailure = IOException("offline")
        service.publishSyncSnapshot()
        assertEquals(1, transport.publishedSnapshots.size)

        store.snapshotFailure = IllegalStateException("storage unavailable")
        val failure = runCatching { service.publishSyncSnapshot() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
    }

    @Test
    fun `background requests never throw`() = runTest {
        val service = service()
        store.snapshotFailure = IllegalStateException("storage unavailable")
        transport.getPeerFailure = IOException("no watch")
        store.desiredReadFailure = IllegalStateException("storage unavailable")

        service.requestSnapshotPublish()
        service.requestRefresh()
        advanceUntilIdle()
    }

    @Test
    fun `a cancelled scope releases publishers instead of hanging them`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val service = WearSyncService(store, transport, signal, scope, changes)
        val gate = CompletableDeferred<Unit>()
        transport.publishGate = gate
        val waiting = async { service.publishWorkoutMailbox() }
        advanceUntilIdle()

        scope.cancel()
        advanceUntilIdle()

        assertTrue(waiting.isCompleted)
        service.publishWorkoutMailbox() // a dead scope must not hang later callers either
    }

    @Test
    fun `blocking apply reports acceptance and gives up at the timeout without cancelling the work`() {
        val realScope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        try {
            val service = WearSyncService(store, transport, signal, realScope, changes)
            val payload = """{"protocol_version":1,"candidate":null,"watch_receipt":null}"""
            assertTrue(service.applyPeerMailboxPayloadBlocking(payload, 10.seconds))

            val gate = CompletableDeferred<Unit>()
            store.applyGate = gate
            val before = store.applied.size
            assertFalse(service.applyPeerMailboxPayloadBlocking(payload, ZERO))
            gate.complete(Unit)
            // The abandoned work finishes in the background.
            assertTrue(service.applyPeerMailboxPayloadBlocking(payload, 10.seconds))
            assertTrue(store.applied.size >= before + 1)
        } finally {
            realScope.cancel()
        }
    }

    @Test
    fun `blocking snapshot publication never throws`() {
        val realScope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        try {
            val service = WearSyncService(store, transport, signal, realScope, changes)
            store.snapshotFailure = IllegalStateException("storage unavailable")
            service.publishSyncSnapshotBlocking(10.seconds)
            store.snapshotFailure = null
            service.publishSyncSnapshotBlocking(10.seconds)
            assertEquals(1, transport.publishedSnapshots.size)
        } finally {
            realScope.cancel()
        }
    }

    private fun snapshotNamed(name: String) = emptySnapshot.copy(profile = emptySnapshot.profile.copy(name = name))

    @Test
    fun `a database write that changes the snapshot republishes it once writes settle`() = runTest {
        service().start()
        advanceUntilIdle()

        store.snapshot = snapshotNamed("first")
        changes.emit(Unit)
        advanceTimeBy(500)
        store.snapshot = snapshotNamed("second")
        changes.emit(Unit)
        advanceUntilIdle()

        assertTrue(transport.publishedSnapshots.single().contains("second"))
    }

    @Test
    fun `a database write that leaves the snapshot alone sends nothing`() = runTest {
        val service = service()
        service.start()
        service.publishSyncSnapshot()

        changes.emit(Unit)
        advanceUntilIdle()

        assertEquals(1, transport.publishedSnapshots.size)
    }

    @Test
    fun `an explicit request resends an unchanged snapshot`() = runTest {
        val service = service()
        service.publishSyncSnapshot()
        service.publishSyncSnapshot()

        assertEquals(2, transport.publishedSnapshots.size)
    }

    @Test
    fun `a snapshot that could not be sent goes out with the next write`() = runTest {
        service().start()
        advanceUntilIdle()
        store.snapshot = snapshotNamed("edited")
        transport.publishFailure = IOException("no watch")
        changes.emit(Unit)
        advanceUntilIdle()
        transport.publishFailure = null

        changes.emit(Unit)
        advanceUntilIdle()

        assertTrue(transport.publishedSnapshots.single().contains("edited"))
    }

    @Test
    fun `a failed snapshot read does not stop later updates`() = runTest {
        service().start()
        advanceUntilIdle()
        store.snapshotFailure = IOException("busy")
        changes.emit(Unit)
        advanceUntilIdle()
        store.snapshotFailure = null

        changes.emit(Unit)
        advanceUntilIdle()

        assertEquals(1, transport.publishedSnapshots.size)
    }

    @Test
    fun `workouts recovered at start are announced to the screens`() = runTest {
        var applied = 0
        signal.subscribeApplied { applied++ }
        store.rejectedToRecover = 1

        service().start()
        advanceUntilIdle()

        assertEquals(1, applied)
    }

    @Test
    fun `a database that will not open does not crash the process`() = runTest {
        val uncaught = mutableListOf<Throwable>()
        val scope = CoroutineScope(
            StandardTestDispatcher(testScheduler) + SupervisorJob() + CoroutineExceptionHandler { _, e -> uncaught += e },
        )

        WearSyncService(store, transport, signal, scope, flow { throw IOException("cannot open") }).start()
        advanceUntilIdle()

        assertEquals(emptyList(), uncaught)
    }

    @Test
    fun `going back to the last confirmed snapshot after a cancelled send still sends it`() = runTest {
        val service = service()
        service.start()
        advanceUntilIdle()
        store.snapshot = snapshotNamed("old")
        service.publishSyncSnapshot()
        // This one hangs in the transport and is cancelled by the next write; it may have arrived.
        transport.snapshotGate = CompletableDeferred()
        store.snapshot = snapshotNamed("new")
        changes.emit(Unit)
        advanceTimeBy(1500)
        store.snapshot = snapshotNamed("old")
        changes.emit(Unit)
        advanceTimeBy(500)
        transport.snapshotGate = null
        advanceUntilIdle()

        assertEquals(2, transport.publishedSnapshots.size)
        assertTrue(transport.publishedSnapshots.last().contains("old"))
    }
}
