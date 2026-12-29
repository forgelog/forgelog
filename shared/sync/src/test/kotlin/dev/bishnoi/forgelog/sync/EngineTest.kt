@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.bishnoi.forgelog.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineTest {
    private class Device(
        val writer: Writer,
        air: Air,
        scope: CoroutineScope,
        dropClosed: Boolean = false,
        var now: Long = 10_000,
        store: FakeStore = FakeStore(writer, dropClosed),
    ) {
        val store = store
        val transport = FakeTransport(writer, air)
        val logs = mutableListOf<String>()
        val engine = WorkoutSyncEngine(writer, scope, this.store, transport, { now }, { message, cause -> logs += "$message ${cause?.message ?: ""}" })

        /** Edits locally and tells the engine, as an app does after each database write. */
        fun edit(id: String, change: (WorkoutRecord) -> WorkoutRecord) {
            store.put(change(store.records.getValue(id)))
            engine.onLocalChange()
        }

        fun record(id: String) = store.records.getValue(id)
    }

    private suspend fun settle(a: Device, b: Device, rounds: Int = 6) {
        repeat(rounds) {
            a.engine.refreshNow()
            b.engine.refreshNow()
        }
    }

    private fun TestScope.pair(watchDrops: Boolean = false): Pair<Device, Device> {
        val air = Air()
        return Device(PHONE, air, backgroundScope) to Device(WATCH, air, backgroundScope, dropClosed = watchDrops)
    }

    @Test
    fun aNewWorkoutReachesTheOtherDeviceAndIsAcknowledged() = runTest {
        val (phone, watch) = pair()
        watch.store.put(sampleWorkout(writer = WATCH))
        watch.engine.start()
        runCurrent()
        phone.engine.refreshNow()
        assertEquals(watch.record("w1"), phone.record("w1"))
        watch.engine.refreshNow()
        assertEquals(1, watch.transport.publishes)
        assertEquals(sampleWorkout(writer = WATCH).revision(WATCH), phone.store.savedPeerRevisions()["w1"])
        assertEquals(1_000L, watch.store.acknowledged()["w1"])
    }

    // (a) phone completes 2 sets while the watch finishes unseen
    @Test
    fun finishingWhileTheOtherDeviceCompletesSetsKeepsBothSets() = runTest {
        val (phone, watch) = pair()
        watch.store.put(sampleWorkout(exercises = 1, sets = 3, writer = WATCH))
        watch.engine.refreshNow()
        phone.engine.refreshNow()
        // Offline: the phone logs two sets, the watch finishes.
        phone.edit("w1") { it.setSetCompleted(1_500, PHONE, "e0s0", true).setSetCompleted(1_600, PHONE, "e0s1", true) }
        watch.edit("w1") { it.finish(2_000, WATCH) }
        phone.transport.failPublishFor += "w1"
        phone.engine.refreshNow() // cannot publish, nothing lost
        phone.transport.failPublishFor.clear()
        settle(phone, watch)
        for (device in listOf(phone, watch)) {
            val record = device.store.records["w1"] ?: continue
            assertIs<Lifecycle.Finished>(record.lifecycle.value)
            assertTrue(record.completed("e0s0") && record.completed("e0s1"), device.writer.wire)
        }
        assertIs<Lifecycle.Finished>(phone.record("w1").lifecycle.value)
        assertTrue(phone.transport.publishes >= 1)
    }

    // (b) two different active workouts both survive, and finishing one leaves the other
    @Test
    fun twoActiveWorkoutsAreSyncedIndependently() = runTest {
        val (phone, watch) = pair()
        phone.store.put(sampleWorkout(id = "wp", startedAtMs = 1_000, writer = PHONE))
        watch.store.put(sampleWorkout(id = "ww", startedAtMs = 1_100, writer = WATCH))
        phone.engine.start()
        watch.engine.start()
        runCurrent()
        settle(phone, watch)
        for (device in listOf(phone, watch)) assertEquals(setOf("wp", "ww"), device.store.records.keys)
        phone.edit("wp") { it.finish(3_000, PHONE) }
        settle(phone, watch)
        assertIs<Lifecycle.Finished>(watch.record("wp").lifecycle.value)
        assertTrue(watch.record("ww").isActive)
        assertTrue(phone.record("ww").isActive)
    }

    // (g) acknowledge only after saving; a failed save is retried later
    @Test
    fun noAckUntilSavedAndALaterRefreshRetries() = runTest {
        val (phone, watch) = pair()
        watch.store.put(sampleWorkout(writer = WATCH))
        watch.engine.refreshNow()
        phone.store.failingIds += "w1"
        assertFalse(phone.engine.refreshNow())
        assertEquals(emptyMap(), phone.store.savedPeerRevisions())
        assertNull(air(phone).acks[PHONE]?.let { (decodeAcks(it) as DecodeResult.Ok).value.revisions["w1"] })
        assertTrue(phone.logs.any { it.contains("Could not save") }, phone.logs.toString())
        assertNotNull(phone.engine.status.value.lastError)
        phone.store.failingIds.clear()
        assertTrue(phone.engine.refreshNow())
        watch.engine.refreshNow()
        assertEquals(1_000L, watch.store.acknowledged()["w1"])
        assertNull(phone.engine.status.value.lastError)
    }

    // (h) one bad record does not block a good one
    @Test
    fun aBadWorkoutDoesNotBlockOthers() = runTest {
        val (phone, watch) = pair()
        watch.store.put(sampleWorkout(id = "bad", writer = WATCH))
        watch.store.put(sampleWorkout(id = "good", writer = WATCH, startedAtMs = 2_000))
        watch.engine.refreshNow()
        val air = air(phone)
        air.workouts.getValue(WATCH)["bad"] = "{\"not\":\"a workout\""
        air.workouts.getValue(WATCH)["bad2"] = encodeWorkout(sampleWorkout(id = "bad2", writer = WATCH))
        phone.store.failingIds += "bad2"
        assertFalse(phone.engine.refreshNow())
        assertNotNull(phone.store.records["good"])
        assertNull(phone.store.records["bad"])
        assertEquals(2, phone.logs.size, phone.logs.toString())
        assertNotNull(phone.engine.status.value.lastError)
        assertEquals(setOf("good"), phone.store.savedPeerRevisions().keys)
    }

    // (i) no echo ping-pong
    @Test
    fun editsFromThePeerAreNeverEchoedBack() = runTest {
        val (phone, watch) = pair()
        phone.store.put(sampleWorkout(exercises = 1, sets = 2, writer = PHONE))
        phone.engine.start()
        watch.engine.start()
        runCurrent()
        settle(phone, watch)
        assertEquals(1, phone.transport.publishes)
        assertEquals(0, watch.transport.publishes) // the watch has stamped nothing
        watch.edit("w1") { it.setSetCompleted(5_000, WATCH, "e0s0", true) }
        settle(phone, watch, rounds = 10)
        assertEquals(1, watch.transport.publishes)
        assertEquals(1, phone.transport.publishes)
        phone.edit("w1") { it.setSetCompleted(6_000, PHONE, "e0s1", true) }
        settle(phone, watch, rounds = 10)
        assertEquals(2, phone.transport.publishes)
        assertEquals(1, watch.transport.publishes)
        assertEquals(phone.record("w1"), watch.record("w1"))
    }

    // Merging can lower a revision (a deleted exercise drops the stamps inside it); the ack must not follow it down.
    @Test
    fun anEditInsideAnExerciseThePeerDeletedIsStillAcknowledged() = runTest {
        val (phone, watch) = pair()
        phone.store.put(sampleWorkout(exercises = 2, sets = 1, writer = PHONE))
        phone.engine.refreshNow()
        watch.engine.refreshNow()
        phone.edit("w1") { it.setSetCompleted(5_000, PHONE, "e0s0", true) }
        watch.edit("w1") { it.deleteExercise(6_000, WATCH, "e0") }
        runCurrent()
        settle(phone, watch)
        assertEquals(1_000L, watch.record("w1").revision(PHONE)) // the 5000 stamp is gone from the merged copy
        assertEquals(5_000L, watch.store.savedPeerRevisions()["w1"])
        assertEquals(5_000L, phone.store.acknowledged()["w1"])
        assertEquals(phone.record("w1"), watch.record("w1"))
        phone.edit("w1") { it.finish(7_000, PHONE) }
        settle(phone, watch)
        assertEquals(emptySet(), air(phone).workouts.getValue(PHONE).keys)
    }

    @Test
    fun localChangesCoalesceIntoOnePublish() = runTest {
        val (phone, _) = pair()
        phone.store.put(sampleWorkout(writer = PHONE))
        repeat(20) { phone.engine.onLocalChange() }
        runCurrent()
        assertEquals(1, phone.transport.publishes)
        phone.store.put(phone.record("w1").rename(2_000, PHONE, "A"))
        repeat(20) { phone.engine.onLocalChange() }
        runCurrent()
        assertEquals(2, phone.transport.publishes)
        phone.engine.onLocalChange()
        runCurrent()
        assertEquals(2, phone.transport.publishes) // same revision is not published again
    }

    @Test
    fun anActiveItemStaysAndAClosedOneIsWithdrawnOnceAcknowledged() = runTest {
        val (phone, watch) = pair()
        phone.store.put(sampleWorkout(writer = PHONE))
        phone.engine.start()
        runCurrent()
        watch.engine.refreshNow()
        phone.engine.refreshNow()
        assertEquals(setOf("w1"), air(phone).workouts.getValue(PHONE).keys) // acknowledged but still active
        phone.edit("w1") { it.finish(3_000, PHONE) }
        runCurrent()
        assertEquals(setOf("w1"), air(phone).workouts.getValue(PHONE).keys) // closed, not acknowledged yet
        watch.engine.refreshNow()
        phone.engine.refreshNow()
        assertEquals(emptySet(), air(phone).workouts.getValue(PHONE).keys)
        assertEquals(1, phone.transport.withdraws)
        // The watch's ack goes once the phone's item is gone.
        watch.engine.refreshNow()
        assertEquals(emptyMap(), (decodeAcks(air(watch).acks.getValue(WATCH)) as DecodeResult.Ok).value.revisions)
    }

    // A background wake-up delivers one event to a new process that never refreshed.
    @Test
    fun anAckDeliveredToAFreshProcessWithdrawsTheClosedItem() = runTest {
        val air = Air()
        val phoneStore = FakeStore(PHONE)
        val before = Device(PHONE, air, backgroundScope, store = phoneStore)
        phoneStore.put(sampleWorkout(writer = PHONE).finish(3_000, PHONE))
        before.engine.refreshNow()
        assertEquals(setOf("w1"), air.workouts.getValue(PHONE).keys)

        val woken = Device(PHONE, air, backgroundScope, store = phoneStore)
        assertTrue(woken.engine.handlePeerAcks(encodeAcks(Acks(mapOf("w1" to 3_000)))))
        assertEquals(emptySet(), air.workouts.getValue(PHONE).keys)
    }

    // (j) a stale active copy arriving after close and ack does not reopen the workout
    @Test
    fun aStaleActiveCopyDoesNotReopenAClosedWorkout() = runTest {
        val (phone, watch) = pair(watchDrops = true)
        val started = sampleWorkout(exercises = 1, sets = 1, writer = PHONE)
        phone.store.put(started)
        phone.engine.refreshNow()
        watch.engine.refreshNow()
        val stale = encodeWorkout(started.setSetCompleted(1_500, PHONE, "e0s0", true))
        watch.edit("w1") { it.finish(2_000, WATCH) }
        settle(phone, watch)
        assertNull(watch.store.records["w1"], "closed and acknowledged: the watch dropped it")
        assertIs<Lifecycle.Finished>(phone.record("w1").lifecycle.value)
        assertTrue(watch.handlePeer(stale))
        assertNull(watch.store.records["w1"])
        assertEquals(1, watch.transport.publishes) // only the finish; the stale copy caused nothing
    }

    // (k) killed between save and ack: the restart sends the ack
    @Test
    fun aRestartAfterSavingButBeforeAckingStillAcknowledges() = runTest {
        val air = Air()
        val watch = Device(WATCH, air, backgroundScope)
        watch.store.put(sampleWorkout(writer = WATCH))
        watch.engine.refreshNow()

        val phoneStore = FakeStore(PHONE)
        val crashed = Device(PHONE, air, backgroundScope, store = phoneStore)
        phoneStore.afterSave = { throw CancellationException("process killed") }
        assertFailsWith<CancellationException> { crashed.engine.refreshNow() }
        assertNotNull(phoneStore.records["w1"]) // saved
        assertNull(air.acks[PHONE]) // but never acknowledged

        phoneStore.afterSave = null
        val restarted = Device(PHONE, air, backgroundScope, store = phoneStore)
        restarted.engine.start()
        runCurrent()
        watch.engine.refreshNow()
        assertEquals(1_000L, watch.store.acknowledged()["w1"])
    }

    @Test
    fun suspendingHandlersReturnOnlyAfterTheSave() = runTest {
        val (phone, watch) = pair()
        val record = sampleWorkout(writer = WATCH)
        assertTrue(phone.engine.handlePeerWorkout(encodeWorkout(record)))
        assertEquals(record, phone.record("w1")) // saved by the time it returned
        assertTrue(phone.engine.handlePeerAcks(encodeAcks(Acks(mapOf("w1" to 5)))))
        assertEquals(5L, phone.store.acknowledged()["w1"])
        assertFalse(phone.engine.handlePeerWorkout("garbage"))
        assertTrue(phone.engine.handlePeerWorkoutRemoved("w1"))
        assertEquals(emptyMap(), (decodeAcks(air(phone).acks.getValue(PHONE)) as DecodeResult.Ok).value.revisions)
        assertEquals(0, watch.transport.publishes)
    }

    @Test
    fun peerEventsAreAppliedOneAtATime() = runTest {
        val (phone, _) = pair()
        val records = (0 until 30).map { sampleWorkout(id = "w$it", startedAtMs = 1_000L + it, writer = WATCH) }
        records.forEach { phone.engine.onPeerWorkout(encodeWorkout(it)) }
        runCurrent()
        assertEquals(records.map { it.workoutId }, phone.store.records.keys.toList())
    }

    @Test
    fun statusTracksContactAndErrors() = runTest {
        val (phone, watch) = pair()
        assertNull(phone.engine.status.value.lastPeerContactMs)
        phone.now = 12_345
        phone.engine.refreshNow()
        assertEquals(12_345, phone.engine.status.value.lastPeerContactMs)
        assertNull(phone.engine.status.value.lastError)
        watch.transport.failReads = true
        watch.now = 20_000
        assertFalse(watch.engine.refreshNow())
        assertNull(watch.engine.status.value.lastPeerContactMs)
        assertTrue(watch.engine.status.value.lastError!!.contains("peer"))
        watch.transport.failReads = false
        assertTrue(watch.engine.refreshNow())
        assertEquals(20_000, watch.engine.status.value.lastPeerContactMs)
        assertNull(watch.engine.status.value.lastError)
    }

    @Test
    fun aFailedPublishIsRetriedOnTheNextEvent() = runTest {
        val (phone, _) = pair()
        phone.store.put(sampleWorkout(id = "a", writer = PHONE))
        phone.store.put(sampleWorkout(id = "b", writer = PHONE, startedAtMs = 2_000))
        phone.transport.failPublishFor += "a"
        phone.engine.onLocalChange()
        runCurrent()
        assertEquals(listOf("b"), phone.transport.publishedIds) // "a" did not block "b"
        phone.transport.failPublishFor.clear()
        phone.engine.onLocalChange()
        runCurrent()
        assertEquals(listOf("b", "a"), phone.transport.publishedIds)
    }

    @Test
    fun cancellationEndsTheEngineAndFailsPendingCalls() = runTest {
        val air = Air()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        val device = Device(PHONE, air, scope)
        assertTrue(device.engine.refreshNow())
        scope.cancel()
        assertFailsWith<CancellationException> { device.engine.refreshNow() }
        device.engine.onLocalChange() // does nothing, does not throw
    }

    private fun air(device: Device): Air = device.transport.airForTest

    private suspend fun Device.handlePeer(payload: String): Boolean = engine.handlePeerWorkout(payload)
}
