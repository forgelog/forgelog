package dev.bishnoi.forgelog.mobile.sync

import dev.bishnoi.forgelog.core.db.OnboardingProfile
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = SyncTestApplication::class)
class AppContainerWearSyncTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SyncTestApplication
    private val container get() = app.container
    private val transport get() = app.transport

    private fun <T> awaitBackground(block: suspend () -> T): T = runBlocking { withTimeout(30.seconds) { block() } }

    @Test
    fun `the first start publishes the snapshot and refreshes from the watch exactly once`() {
        container.onUiStarted()

        awaitBackground { transport.snapshotPublished.receive() }
        awaitBackground { transport.mailboxPublished.receive() }

        assertEquals(1, transport.snapshots)
        assertEquals(1, transport.peerReads)
    }

    @Test
    fun `each later start refreshes the mailbox and does not republish the snapshot`() {
        container.onUiStarted()
        awaitBackground { transport.snapshotPublished.receive() }
        awaitBackground { transport.mailboxPublished.receive() }

        container.onUiStarted()
        awaitBackground { transport.mailboxPublished.receive() }
        container.onUiStarted()
        awaitBackground { transport.mailboxPublished.receive() }

        assertEquals(3, transport.peerReads)
        assertEquals(1, transport.snapshots)
    }

    @Test
    fun `starting only schedules work so the first frame and first read are never delayed`() {
        transport.peerGate = CompletableDeferred() // the watch is "slow": never answers

        container.onUiStarted()
        container.onUiStarted()

        // Both calls returned although the Data Layer is stuck, and the database is readable.
        assertNotNull(awaitBackground { container.services.store() })
        transport.peerGate!!.complete(Unit)
    }

    @Test
    fun `local changes publish through the same signal the screens use`() {
        container.onUiStarted()
        awaitBackground { transport.mailboxPublished.receive() }

        container.services.mailboxSignal.signalPublisher()

        awaitBackground { transport.mailboxPublished.receive() }
        assertEquals(2, transport.mailboxes.size)
    }

    @Test
    fun `saving data the watch uses republishes the snapshot`() {
        container.onUiStarted()
        awaitBackground { transport.snapshotPublished.receive() }

        // The change listener may still be attaching, so keep writing until one is noticed.
        awaitBackground {
            container.services.profile().completeOnboarding(OnboardingProfile(name = "Before", bodyweightKg = null))
            var edit = 0
            while (transport.snapshotPublished.tryReceive().isFailure) {
                container.services.store().profile.setName("Edit ${edit++}")
                delay(1500)
            }
        }
    }

    @Test
    fun `a phone without a reachable watch works normally`() {
        transport.failing = true

        container.onUiStarted()
        container.onUiStarted()
        container.services.mailboxSignal.signalPublisher()

        assertNotNull(awaitBackground { container.services.store().profile.get() })
    }
}

/** The activity hooks: first start sets sync up, returning to the foreground refreshes. */
@RunWith(AndroidJUnit4::class)
@Config(application = SyncTestApplication::class)
class MainActivityWearSyncTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SyncTestApplication

    private fun awaitOne(channel: kotlinx.coroutines.channels.Channel<Unit>) =
        runBlocking { withTimeout(30.seconds) { channel.receive() } }

    @Test
    fun `starting and returning to the activity drives the sync service`() {
        val controller = org.robolectric.Robolectric.buildActivity(dev.bishnoi.forgelog.mobile.MainActivity::class.java)

        controller.create().start()
        awaitOne(app.transport.snapshotPublished)
        awaitOne(app.transport.mailboxPublished)
        assertEquals(1, app.transport.peerReads)

        controller.resume().pause().stop().restart()
        awaitOne(app.transport.mailboxPublished)

        assertEquals(2, app.transport.peerReads)
        assertEquals(1, app.transport.snapshots)
        controller.destroy()
    }
}
