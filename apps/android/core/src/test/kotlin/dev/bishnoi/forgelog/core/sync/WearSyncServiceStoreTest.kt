package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.support.Resources
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [WearSyncService] reducing watch mailboxes into the real (migrated, seeded) database. */
class WearSyncServiceStoreTest {
    @get:Rule val rule = StoreRule()

    private val transport = FakeTransport()
    private val signal = WorkoutMailboxSignal()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val service by lazy { WearSyncService(rule.store.sync, transport, signal, scope, rule.store.changes) }

    private val watchMailbox = Resources.text("fixtures/workout-mailbox.json")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `a peer mailbox is persisted, announced, and the committed state is published`() = runBlocking {
        var applied = 0
        signal.subscribeApplied { applied++ }

        assertTrue(service.applyPeerMailboxPayload(watchMailbox))

        val active = assertNotNull(rule.store.workouts.getActive())
        assertEquals("Push Day", active.name)
        assertEquals(1, applied)
        val published = WorkoutSyncJson.decodeFromString(WorkoutMailbox.serializer(), transport.publishedMailboxes.last())
        // The phone has no edits of its own yet, so it has nothing to put forward.
        assertEquals(1, published.protocolVersion)
        assertNull(published.candidate)
    }

    @Test
    fun `a payload that is not a mailbox is dropped without touching the database`() = runBlocking {
        assertFalse(service.applyPeerMailboxPayload("not-json{{"))
        assertFalse(service.applyPeerMailboxPayload("""{"protocol_version":99,"candidate":null,"watch_receipt":null}"""))
        assertFalse(service.applyPeerMailboxPayload("""{"hello":"world"}"""))

        assertNull(rule.store.workouts.getActive())
        assertEquals(0, transport.publishedMailboxes.size)
    }

    @Test
    fun `a stale peer mailbox does not overwrite newer local state`() = runBlocking {
        assertTrue(service.applyPeerMailboxPayload(watchMailbox))
        val active = assertNotNull(rule.store.workouts.getActive())
        rule.store.workouts.updateName(active.id, "Renamed on the phone")

        // The watch re-sends its old mailbox (fixture: changed at 1002, long before the rename).
        service.applyPeerMailboxPayload(watchMailbox)

        assertEquals("Renamed on the phone", rule.store.workouts.getActive()?.name)
        val desired = WorkoutSyncJson.decodeFromString(WorkoutMailbox.serializer(), transport.publishedMailboxes.last())
        assertTrue(desired.candidate!!.toString().contains("Renamed on the phone"))
    }

    @Test
    fun `refresh applies the durable peer mailbox`() = runBlocking {
        transport.peer = watchMailbox

        service.refreshWorkoutMailbox()

        assertEquals("Push Day", rule.store.workouts.getActive()?.name)
        assertEquals(1, transport.getPeerCalls)
    }

    @Test
    fun `refresh with no watch mailbox publishes the local desired state`() = runBlocking {
        service.refreshWorkoutMailbox()

        val published = WorkoutSyncJson.decodeFromString(WorkoutMailbox.serializer(), transport.publishedMailboxes.single())
        assertNull(published.candidate)
    }

    @Test
    fun `the same payload through the listener and a refresh at once converges on one state`() = runBlocking {
        transport.peer = watchMailbox
        val viaListener = async(Dispatchers.Default) { service.applyPeerMailboxPayload(watchMailbox) }
        val viaRefresh = async(Dispatchers.Default) { service.refreshWorkoutMailbox() }

        assertTrue(viaListener.await())
        viaRefresh.await()

        assertEquals("Push Day", rule.store.workouts.getActive()?.name)
        assertEquals(1, transport.maxInFlight)
    }
}
