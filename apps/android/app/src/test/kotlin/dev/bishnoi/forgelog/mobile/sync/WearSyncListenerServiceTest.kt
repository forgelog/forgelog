package dev.bishnoi.forgelog.mobile.sync

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.MessageEvent
import dev.bishnoi.forgelog.core.sync.WearSyncTransport
import dev.bishnoi.forgelog.mobile.AppContainer
import dev.bishnoi.forgelog.mobile.ForgeLogApplication
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** Application whose watch transport is recorded instead of talking to Play Services. */
class SyncTestApplication : ForgeLogApplication() {
    val transport = RecordingTransport()

    override fun createContainer() = AppContainer(this, transport)
}

class RecordingTransport : WearSyncTransport {
    @Volatile var snapshots = 0
    @Volatile var peerReads = 0
    val mailboxes = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile var failing = false

    /** When set, reading the peer mailbox suspends until it completes (a slow Data Layer). */
    @Volatile var peerGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /** One element per completed publish, so tests can wait for background work without sleeping. */
    val snapshotPublished = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    val mailboxPublished = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    override suspend fun publishSnapshot(json: String) {
        if (failing) throw IOException("offline")
        snapshots++
        snapshotPublished.trySend(Unit)
    }

    override suspend fun publishWorkoutMailbox(json: String) {
        if (failing) throw IOException("offline")
        mailboxes += json
        mailboxPublished.trySend(Unit)
    }

    override suspend fun getPeerWorkoutMailbox(): String? {
        peerReads++
        peerGate?.await()
        return null
    }
}

/**
 * The listener service in a process that was started just for it: no activity, no UI. What the
 * watch sent must be in the database by the time each callback returns.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = SyncTestApplication::class)
class WearSyncListenerServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SyncTestApplication
    private val container get() = app.container
    private lateinit var service: WearSyncListenerService

    private val watchMailbox = File("../../../data/contracts/fixtures/workout-mailbox.json").readText()

    @Before
    fun setUp() {
        service = Robolectric.setupService(WearSyncListenerService::class.java)
    }

    private fun changed(path: String, payload: String?, type: Int = DataEvent.TYPE_CHANGED): DataEvent {
        val item = if (payload == null) {
            fakeItem(path, androidx.core.os.bundleOf().let { com.google.android.gms.wearable.PutDataMapRequest.create(path).asPutDataRequest().data!! })
        } else {
            fakeItem(path, com.google.android.gms.wearable.PutDataMapRequest.create(path)
                .apply { dataMap.putString("payload", payload) }.asPutDataRequest().data!!)
        }
        return event(type, item)
    }

    private fun event(type: Int, item: DataItem) = object : DataEvent {
        override fun getType() = type
        override fun getDataItem() = item
        override fun freeze(): DataEvent = this
        override fun isDataValid() = true
    }

    private fun activeWorkoutName(): String? = runBlocking { container.services.store().workouts.getActive()?.name }

    @Test
    fun `a watch mailbox is in the database when the callback returns, with no UI running`() {
        assertNull(activeWorkoutName())

        service.handleDataEvents(listOf(changed("/workout-mailbox/watch", watchMailbox)))

        // No waiting or polling: the work was finished inside the call.
        assertEquals("Push Day", activeWorkoutName())
        assertTrue("the committed state is published back", app.transport.mailboxes.isNotEmpty())
        assertEquals("the snapshot is only published when asked for", 0, app.transport.snapshots)
    }

    @Test
    fun `other paths, deleted events and payload-less items are ignored`() {
        service.handleDataEvents(
            listOf(
                changed("/workout-mailbox/watch/extra", watchMailbox),
                changed("/workout-mailbox/phone", watchMailbox),
                changed("/sync-snapshot", watchMailbox),
                changed("/workout-mailbox/watch", watchMailbox, DataEvent.TYPE_DELETED),
                changed("/workout-mailbox/watch", null),
            ),
        )

        assertNull(activeWorkoutName())
        assertTrue(app.transport.mailboxes.isEmpty())
    }

    @Test
    fun `an unreadable event does not stop the rest of the batch or escape`() {
        val broken = event(DataEvent.TYPE_CHANGED, object : DataItem by fakeItem("/workout-mailbox/watch", ByteArray(0)) {
            override fun getData(): ByteArray = throw IllegalStateException("corrupt item")
        })

        service.handleDataEvents(listOf(broken, changed("/workout-mailbox/watch", watchMailbox)))

        assertEquals("Push Day", activeWorkoutName())
    }

    @Test
    fun `a malformed payload is dropped and nothing escapes`() {
        service.handleDataEvents(listOf(changed("/workout-mailbox/watch", "not-json{{")))

        assertNull(activeWorkoutName())
    }

    @Test
    fun `a failing transport does not make the callback throw and the data is still stored`() {
        app.transport.failing = true

        service.handleDataEvents(listOf(changed("/workout-mailbox/watch", watchMailbox)))

        assertEquals("Push Day", activeWorkoutName())
    }

    @Test
    fun `a sync request publishes the snapshot before returning`() {
        service.handleMessage("/request-sync")

        assertEquals(1, app.transport.snapshots)
    }

    @Test
    fun `other message paths are ignored`() {
        service.handleMessage("/request-sync/extra")
        service.handleMessage("/something-else")

        assertEquals(0, app.transport.snapshots)
    }

    @Test
    fun `the public callbacks never throw`() {
        val broken = object : MessageEvent {
            override fun getRequestId() = 1
            override fun getPath(): String = throw IllegalStateException("boom")
            override fun getData() = ByteArray(0)
            override fun getSourceNodeId() = "node"
        }

        service.onMessageReceived(broken)

        assertNotNull(container)
    }
}
