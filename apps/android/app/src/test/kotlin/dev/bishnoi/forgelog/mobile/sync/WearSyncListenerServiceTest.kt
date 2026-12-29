package dev.bishnoi.forgelog.mobile.sync

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.MessageEvent
import dev.bishnoi.forgelog.core.application.WorkoutFinishAction
import dev.bishnoi.forgelog.sync.Acks
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeAcks
import dev.bishnoi.forgelog.sync.decodeRoutineList
import dev.bishnoi.forgelog.sync.decodeWorkout
import dev.bishnoi.forgelog.sync.encodeAcks
import dev.bishnoi.forgelog.sync.encodeWorkout
import dev.bishnoi.forgelog.sync.revision
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * The listener service in a process that was started just for it: no activity, no UI. What the
 * watch sent must be in the database by the time each callback returns.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = SyncTestApplication::class)
class WearSyncListenerServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SyncTestApplication
    private val container get() = app.container
    private val layer get() = app.layer
    private lateinit var service: WearSyncListenerService
    private lateinit var workout: dev.bishnoi.forgelog.sync.WorkoutRecord

    private val watchPath = "/forgelog/v3/workout/watch/w1"
    private val acksPath = "/forgelog/v3/acks/watch"

    @Before
    fun setUp() {
        service = Robolectric.setupService(WearSyncListenerService::class.java)
        val exercise = runBlocking { container.services.store().exercises.list().first() }
        workout = watchWorkout("w1", exercise.id, exercise.exerciseType)
    }

    private fun item(path: String, json: String?, host: String = WATCH_NODE): DataItem =
        FakeDataLayer.item(host, path, if (json == null) DataMap().toByteArray() else FakeDataLayer.packed(path, PayloadCodec.encode(json)))

    private fun event(item: DataItem, type: Int = DataEvent.TYPE_CHANGED) = object : DataEvent {
        override fun getType() = type
        override fun getDataItem() = item
        override fun freeze(): DataEvent = this
        override fun isDataValid() = true
    }

    private fun changed(path: String, json: String?) = event(item(path, json))

    private fun activeName(): String? = runBlocking { container.services.store().workouts.getActive()?.name }

    private fun awaitLayer(condition: () -> Boolean) = runBlocking {
        withTimeout(30.seconds) { while (!condition()) layer.changes.receive() }
    }

    private fun savedAcks() = layer.json(SyncPaths.acks(Writer.PHONE))?.let { (decodeAcks(it) as DecodeResult.Ok).value.revisions }

    @Test
    fun `a watch workout is in the database and acknowledged when the callback returns, with no UI running`() {
        assertNull(activeName())

        service.handleDataEvents(listOf(changed(watchPath, encodeWorkout(workout))))

        // No waiting or polling: the work was finished inside the call.
        assertEquals("Push Day", activeName())
        assertEquals(mapOf("w1" to workout.revision(Writer.WATCH)), savedAcks())
        // The workout may have set new records, so the watch's routines are brought up to date too.
        assertNotNull(layer.entry(SyncPaths.ROUTINES))
    }

    @Test
    fun `a watch workout that the phone has not seen is not echoed back`() {
        service.handleDataEvents(listOf(changed(watchPath, encodeWorkout(workout))))

        assertEquals(emptyList<String>(), layer.paths().filter { it.startsWith("/forgelog/v3/workout/") })
    }

    @Test
    fun `other paths, our own paths and invalid workout paths are ignored`() {
        val json = encodeWorkout(workout)

        service.handleDataEvents(
            listOf(
                changed("/forgelog/v3/workout/phone/w1", json),
                changed("/forgelog/v3/routines", json),
                changed("/forgelog/v3/workout/watch/", json),
                changed("/forgelog/v3/workout/watch/a/b", json),
                changed("/workout-mailbox/watch", json),
                changed("/forgelog/v3/acks/phone", json),
            ),
        )

        assertNull(activeName())
        assertTrue(layer.paths().isEmpty())
    }

    @Test
    fun `a deleted watch item stops its acknowledgement`() {
        service.handleDataEvents(listOf(changed(watchPath, encodeWorkout(workout))))
        assertEquals(setOf("w1"), savedAcks()?.keys)

        service.handleDataEvents(listOf(event(item(watchPath, null), DataEvent.TYPE_DELETED)))

        assertEquals(emptyMap<String, Long>(), savedAcks())
        assertEquals("the saved workout is kept", "Push Day", activeName())
    }

    @Test
    fun `an unreadable event does not stop the rest of the batch or escape`() {
        val broken = event(object : DataItem by item(watchPath, null) {
            override fun getData(): ByteArray = throw IllegalStateException("corrupt item")
        })

        service.handleDataEvents(listOf(broken, changed(watchPath, encodeWorkout(workout))))

        assertEquals("Push Day", activeName())
    }

    @Test
    fun `a malformed payload is dropped, never acknowledged, and nothing escapes`() {
        val notGzip = event(FakeDataLayer.item(WATCH_NODE, watchPath, FakeDataLayer.packed(watchPath, "plain".toByteArray())))
        val noKey = event(FakeDataLayer.item(WATCH_NODE, watchPath, DataMap().toByteArray()))

        service.handleDataEvents(listOf(notGzip, noKey, changed(watchPath, "not-json{{"), changed(watchPath, """{"protocol_version":3}""")))

        assertNull(activeName())
        assertTrue("nothing was saved, so nothing is acknowledged", savedAcks().orEmpty().isEmpty())
    }

    @Test
    fun `a failing Data Layer does not make the callback throw and the data is still stored`() {
        layer.failure = offline()

        service.handleDataEvents(listOf(changed(watchPath, encodeWorkout(workout))))

        assertEquals("Push Day", activeName())
    }

    @Test
    fun `the watch acknowledging the phone's finished workout withdraws the phone's item`() {
        // The engine lists its own items on a refresh, which the app does at every start; only then can it withdraw.
        runBlocking { withTimeout(30.seconds) { container.engine.refreshNow() } }
        val phoneWorkoutId = runBlocking { container.services.activeWorkout().startOrResumeWorkout().workout.id }
        val path = SyncPaths.workout(Writer.PHONE, phoneWorkoutId)
        awaitLayer { layer.entry(path) != null }
        val started = (decodeWorkout(layer.json(path)!!) as DecodeResult.Ok).value.revision(Writer.PHONE)!!
        runBlocking { container.services.activeWorkout().finishWorkoutWithRoutineAction(phoneWorkoutId, WorkoutFinishAction.FinishOnly) }
        awaitLayer { (decodeWorkout(layer.json(path)!!) as DecodeResult.Ok).value.revision(Writer.PHONE)!! > started }
        val finished = (decodeWorkout(layer.json(path)!!) as DecodeResult.Ok).value.revision(Writer.PHONE)!!

        service.handleDataEvents(listOf(changed(acksPath, encodeAcks(Acks(mapOf(phoneWorkoutId to finished))))))

        assertNull("withdrawn before the callback returned", layer.entry(path))
    }

    @Test
    fun `a sync request rewrites all reference data with a newer timestamp before returning`() {
        service.handleMessage(SyncPaths.REQUEST_SYNC)
        val first = (decodeRoutineList(layer.json(SyncPaths.ROUTINES)!!) as DecodeResult.Ok).value.publishedAtMs
        assertNotNull(layer.entry(SyncPaths.PROFILE))

        service.handleMessage(SyncPaths.REQUEST_SYNC)
        val second = (decodeRoutineList(layer.json(SyncPaths.ROUTINES)!!) as DecodeResult.Ok).value.publishedAtMs

        assertTrue("$second should be after $first", second > first)
    }

    @Test
    fun `other message paths are ignored`() {
        service.handleMessage("/request-sync")
        service.handleMessage("/forgelog/v3/request-sync/extra")
        service.handleMessage("/something-else")

        assertTrue(layer.paths().isEmpty())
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

    @Test
    fun `a reinstalled phone with an empty database gets the watch's workout back on the first refresh`() {
        layer.inject(WATCH_NODE, watchPath, encodeWorkout(workout))
        layer.inject(layer.localNode, "/forgelog/v3/workout/watch/ours", "ignored: written by this node")
        assertNull(activeName())

        val ok = runBlocking { withTimeout(30.seconds) { container.engine.refreshNow() } }

        assertTrue(ok)
        assertEquals("Push Day", activeName())
        assertEquals(setOf("w1"), savedAcks()?.keys)
    }
}
