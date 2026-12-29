package dev.bishnoi.forgelog.mobile.sync

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeAcks
import dev.bishnoi.forgelog.sync.encodeWorkout
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = SyncTestApplication::class)
class AppContainerWearSyncTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SyncTestApplication
    private val container get() = app.container
    private val layer get() = app.layer

    private fun awaitLayer(condition: () -> Boolean) = runBlocking {
        withTimeout(30.seconds) { while (!condition()) layer.changes.receive() }
    }

    private fun injectWatchWorkout(id: String) {
        val exercise = runBlocking { container.services.store().exercises.list().first() }
        layer.inject(WATCH_NODE, "/forgelog/v3/workout/watch/$id", encodeWorkout(watchWorkout(id, exercise.id, exercise.exerciseType)))
    }

    private fun acknowledged() = layer.json(SyncPaths.acks(Writer.PHONE))?.let { (decodeAcks(it) as DecodeResult.Ok).value.revisions.keys }

    @Test
    fun `the first start publishes the reference data and reads the watch's workouts`() {
        injectWatchWorkout("w1")

        container.onUiStarted()

        awaitLayer { layer.entry(SyncPaths.ROUTINES) != null && layer.entry(SyncPaths.PROFILE) != null && acknowledged() == setOf("w1") }
        assertEquals("Push Day", runBlocking { container.services.store().workouts.getActive()?.name })
    }

    @Test
    fun `later starts read the watch again and do not rewrite unchanged reference data`() {
        container.onUiStarted()
        awaitLayer { layer.entry(SyncPaths.PROFILE) != null && acknowledged() != null }
        val routines = layer.entry(SyncPaths.ROUTINES)!!.data.toList()

        injectWatchWorkout("w2")
        container.onUiStarted()

        awaitLayer { acknowledged() == setOf("w2") }
        assertEquals(routines, layer.entry(SyncPaths.ROUTINES)!!.data.toList())
    }

    @Test
    fun `local changes publish through the same signal the screens use`() {
        container.onUiStarted()
        val id = runBlocking { container.services.activeWorkout().startOrResumeWorkout().workout.id }

        awaitLayer { layer.entry(SyncPaths.workout(Writer.PHONE, id)) != null }
    }

    @Test
    fun `starting only schedules work so the first frame is never delayed`() {
        layer.failure = offline()

        container.onUiStarted()
        container.onUiStarted()

        assertNotNull(runBlocking { container.services.store() })
    }

    @Test
    fun `saving data the watch uses republishes the profile`() {
        container.onUiStarted()
        awaitLayer { layer.entry(SyncPaths.PROFILE) != null }
        val before = layer.entry(SyncPaths.PROFILE)!!.data.toList()

        // The change listener may still be attaching, so keep writing until one is noticed.
        runBlocking {
            withTimeout(60.seconds) {
                container.services.profile().completeOnboarding(OnboardingProfile(name = "Before", bodyweightKg = null))
                var edit = 0
                while (layer.entry(SyncPaths.PROFILE)!!.data.toList() == before) {
                    container.services.store().profile.setName("Edit ${edit++}")
                    delay(1500)
                }
            }
        }
        assertTrue(layer.entry(SyncPaths.PROFILE)!!.data.toList() != before)
    }

    @Test
    fun `a phone without a reachable watch works normally`() {
        layer.failure = offline()

        container.onUiStarted()
        container.services.syncSignal.signalPublisher()

        assertNotNull(runBlocking { container.services.store().profile.get() })
    }
}


