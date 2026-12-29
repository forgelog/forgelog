package dev.bishnoi.forgelog.wear.sync

import dev.bishnoi.forgelog.sync.Acks
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.PeerSnapshot
import dev.bishnoi.forgelog.sync.PeerTransport
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.WorkoutStore
import dev.bishnoi.forgelog.sync.WorkoutSyncEngine
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeAcks
import dev.bishnoi.forgelog.sync.encodeAcks
import dev.bishnoi.forgelog.sync.encodeWorkout
import dev.bishnoi.forgelog.sync.materialize
import dev.bishnoi.forgelog.sync.merge
import dev.bishnoi.forgelog.sync.rename
import dev.bishnoi.forgelog.sync.revision
import dev.bishnoi.forgelog.sync.setSetCompleted
import dev.bishnoi.forgelog.wear.data.WearRepositoryTestFixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The watch side is real (DataStore files, the Data Layer transport); the phone is a plain in-memory store. */
class WatchPhoneSyncTest {
    private class PhoneStore : WorkoutStore {
        val records = LinkedHashMap<String, WorkoutRecord>()
        val acked = HashMap<String, Long>()
        val savedWatch = HashMap<String, Long>()

        override suspend fun mergePeer(peer: WorkoutRecord): WorkoutRecord {
            val merged = records[peer.workoutId]?.let { merge(it, peer) } ?: peer
            records[peer.workoutId] = merged
            peer.revision(Writer.WATCH)?.let { savedWatch[peer.workoutId] = maxOf(it, savedWatch[peer.workoutId] ?: -1) }
            return merged
        }

        override suspend fun outgoing() = records.values.filter { r -> r.isActive || (r.revision(Writer.PHONE) ?: -1) > (acked[r.workoutId] ?: -1) }
        override suspend fun acknowledged(): Map<String, Long> = acked
        override suspend fun markAcknowledged(acks: Map<String, Long>) {
            for ((id, revision) in acks) acked[id] = maxOf(revision, acked[id] ?: -1)
        }
        override suspend fun savedPeerRevisions(): Map<String, Long> = savedWatch
    }

    /** The phone's transport, over the same fake Data Layer. */
    private class PhoneTransport(private val layer: FakeDataLayer) : PeerTransport {
        private val me = FakeDataLayer.PHONE_NODE
        override suspend fun publish(record: WorkoutRecord) =
            layer.put(me, SyncPaths.workout(Writer.PHONE, record.workoutId), PayloadCodec.encode(encodeWorkout(record)))

        override suspend fun withdraw(workoutId: String) = layer.delete(me, SyncPaths.workout(Writer.PHONE, workoutId))
        override suspend fun publishAcks(acks: Acks) = layer.put(me, SyncPaths.acks(Writer.PHONE), PayloadCodec.encode(encodeAcks(acks)))
        override suspend fun readPeer(): PeerSnapshot {
            val prefix = SyncPaths.workoutPrefix(Writer.WATCH)
            val workouts = layer.paths(FakeDataLayer.WATCH_NODE).filter { it.startsWith(prefix) }
                .associate { it.removePrefix(prefix) to layer.text(FakeDataLayer.WATCH_NODE, it)!! }
            return PeerSnapshot(workouts, layer.text(FakeDataLayer.WATCH_NODE, SyncPaths.acks(Writer.WATCH)))
        }

        override suspend fun ownPublished(): Set<String> =
            layer.paths(me).filter { it.startsWith(SyncPaths.workoutPrefix(Writer.PHONE)) }.mapTo(HashSet()) { it.removePrefix(SyncPaths.workoutPrefix(Writer.PHONE)) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val layer = FakeDataLayer()
    private lateinit var fixture: WearRepositoryTestFixture
    private lateinit var watchEngine: WorkoutSyncEngine
    private lateinit var phoneEngine: WorkoutSyncEngine
    private lateinit var watchEvents: PhoneItemHandler
    private val phoneStore = PhoneStore()
    private val logs = mutableListOf<String>()
    private val watchPath = SyncPaths.workout(Writer.WATCH, "w1")

    @Before
    fun setUp() {
        fixture = WearRepositoryTestFixture(
            listOf("w1", "we1", "s1", "s2", "we2", "s3", "w2", "we3", "s4", "s5", "we4", "s6"),
            onChanged = { if (::watchEngine.isInitialized) watchEngine.onLocalChange() },
        )
        val watchClient = FakeDataLayerClient(FakeDataLayer.WATCH_NODE, layer)
        val log: (String, Throwable?) -> Unit = { message, cause -> logs += "$message ${cause?.message.orEmpty()}" }
        watchEngine = WorkoutSyncEngine(Writer.WATCH, scope, fixture.store, DataLayerTransport(watchClient), { fixture.clock.get().toEpochMilli() }, log)
        phoneEngine = WorkoutSyncEngine(Writer.PHONE, scope, phoneStore, PhoneTransport(layer), { fixture.clock.get().toEpochMilli() }, log)
        watchEvents = PhoneItemHandler(watchEngine, ReferenceSync(fixture.references, watchClient, log), { watchClient.localNodeId() }, log)
    }

    @After
    fun tearDown() {
        scope.cancel()
        fixture.close()
    }

    /** Lets both sides process what the other wrote, as the platform would deliver it. */
    private suspend fun settle() = repeat(4) {
        phoneEngine.refreshNow()
        watchEvents.handle(layer.take(FakeDataLayer.WATCH_NODE))
        watchEngine.refreshNow()
    }

    private suspend fun watchState() = fixture.workouts.state.first()

    @Test
    fun `a workout finished on the watch reaches the phone, is acknowledged and dropped`() = runBlocking {
        fixture.seedReferenceState()
        fixture.workouts.startWorkout("r1")
        fixture.workouts.updateSetValues("s1", 80.0, 5)
        fixture.workouts.markSetCompleted("s1", true)
        watchEngine.start()
        settle()

        assertEquals("Push Day", phoneStore.records.getValue("w1").materialize().name)
        assertEquals(80.0, phoneStore.records.getValue("w1").materialize().exercises.first().sets.first().weight)
        assertTrue(layer.paths(FakeDataLayer.WATCH_NODE).contains(watchPath))

        fixture.workouts.finishWorkout("w1")
        watchEngine.refreshNow()
        assertEquals(1, fixture.workouts.waitingForPhone.first())
        settle()

        assertEquals(0, fixture.workouts.waitingForPhone.first())
        assertEquals(emptyMap<String, Any>(), watchState().open)
        assertEquals(listOf("w1"), watchState().closed.map { it.id })
        assertFalse(layer.paths(FakeDataLayer.WATCH_NODE).contains(watchPath))
        assertFalse(phoneStore.records.getValue("w1").isActive)
        assertEquals(emptyList<String>(), logs)
    }

    @Test
    fun `edits made on both sides while apart end up identical`() = runBlocking {
        fixture.seedReferenceState()
        fixture.workouts.startWorkout("r1")
        watchEngine.start()
        settle()

        val now = fixture.clock.get().toEpochMilli() + 1_000
        phoneStore.records["w1"] = phoneStore.records.getValue("w1")
            .rename(now, Writer.PHONE, "Renamed on phone")
            .setSetCompleted(now, Writer.PHONE, "s2", true)
        fixture.clock.set(fixture.clock.get().plusSeconds(5))
        fixture.workouts.updateSetValues("s1", 90.0, 3)
        fixture.workouts.markSetCompleted("s1", true)
        fixture.workouts.finishWorkout("w1")
        settle()

        val phone = phoneStore.records.getValue("w1")
        assertEquals("Renamed on phone", phone.materialize().name)
        assertEquals(90.0, phone.materialize().exercises.first().sets.first { it.id == "s1" }.weight)
        assertTrue(phone.materialize().exercises.first().sets.first { it.id == "s2" }.completed)
        assertTrue(phone.materialize().exercises.first().sets.first { it.id == "s1" }.completed)
        assertFalse(phone.isActive)
        assertEquals(emptyMap<String, Any>(), watchState().open)
        assertEquals(emptyList<String>(), logs)
    }

    @Test
    fun `a workout started on the phone appears on the watch and the watch edits flow back`() = runBlocking {
        fixture.seedReferenceState()
        val phoneWorkout = dev.bishnoi.forgelog.wear.data.phoneStartedWorkout("phone-w", fixture.clock.get().toEpochMilli() + 1_000)
        phoneStore.records["phone-w"] = phoneWorkout
        watchEngine.start()
        phoneEngine.start()
        settle()

        assertEquals("phone-w", watchState().activeWorkout?.id)

        fixture.workouts.updateSetValues("phone-w-s1", 100.0, 3)
        watchEngine.refreshNow()
        settle()

        assertEquals(100.0, phoneStore.records.getValue("phone-w").materialize().exercises.first().sets.first().weight)
        assertTrue(phoneStore.acked.containsKey("phone-w"))
    }

    @Test
    fun `a late copy from the phone after the watch dropped the workout does not reopen it`() = runBlocking {
        fixture.seedReferenceState()
        fixture.workouts.startWorkout("r1")
        watchEngine.start()
        settle()
        val phoneCopyBeforeFinish = phoneStore.records.getValue("w1")

        fixture.workouts.finishWorkout("w1")
        settle()
        assertEquals(emptyMap<String, Any>(), watchState().open)

        // The phone edited its still-active copy while out of range, and sends that now.
        val edited = phoneCopyBeforeFinish.rename(fixture.clock.get().toEpochMilli() + 10, Writer.PHONE, "Edited later")
        val late = merge(phoneStore.records.getValue("w1"), edited)
        phoneStore.records["w1"] = late
        phoneEngine.onLocalChange()
        settle()

        assertEquals(emptyMap<String, Any>(), watchState().open)
        assertNull(watchState().activeWorkout)
        assertEquals(late.revision(Writer.PHONE), watchState().savedPeerRevisions["w1"])
        // The phone saw the acknowledgement, then withdrew its item; the acknowledgement goes with it.
        assertEquals(late.revision(Writer.PHONE), phoneStore.acked["w1"])
        assertFalse(layer.paths(FakeDataLayer.PHONE_NODE).contains(SyncPaths.workout(Writer.PHONE, "w1")))
    }

    @Test
    fun `restarting the watch republishes what the phone has not acknowledged`() = runBlocking {
        fixture.seedReferenceState()
        fixture.workouts.startWorkout("r1")
        fixture.workouts.finishWorkout("w1")

        // The process starts: no events, only the read of everything present.
        watchEngine.start()
        phoneEngine.start()
        settle()

        assertTrue(phoneStore.records.containsKey("w1"))
        assertEquals(emptyMap<String, Any>(), watchState().open)
        assertFalse(phoneStore.records.getValue("w1").isActive)
    }
}
