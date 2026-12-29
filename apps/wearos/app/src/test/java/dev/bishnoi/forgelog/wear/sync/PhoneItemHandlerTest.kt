package dev.bishnoi.forgelog.wear.sync

import dev.bishnoi.forgelog.sync.Acks
import dev.bishnoi.forgelog.sync.ProfilePayload
import dev.bishnoi.forgelog.sync.RoutineList
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.WorkoutSyncEngine
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeAcks
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.encodeAcks
import dev.bishnoi.forgelog.sync.encodeProfile
import dev.bishnoi.forgelog.sync.encodeRoutine
import dev.bishnoi.forgelog.sync.encodeRoutineList
import dev.bishnoi.forgelog.sync.encodeWorkout
import dev.bishnoi.forgelog.sync.finish
import dev.bishnoi.forgelog.sync.listEntry
import dev.bishnoi.forgelog.wear.data.DataStoreWorkoutStore
import dev.bishnoi.forgelog.wear.data.FakeDataStore
import dev.bishnoi.forgelog.wear.data.ReferenceRepository
import dev.bishnoi.forgelog.wear.data.ReferenceState
import dev.bishnoi.forgelog.wear.data.WorkoutState
import dev.bishnoi.forgelog.wear.data.phoneStartedWorkout
import dev.bishnoi.forgelog.wear.data.sampleRoutine
import dev.bishnoi.forgelog.wear.data.seed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PhoneItemHandlerTest {
    private val layer = FakeDataLayer()
    private val client = FakeDataLayerClient(FakeDataLayer.WATCH_NODE, layer)
    private val phone = FakeDataLayerClient(FakeDataLayer.PHONE_NODE, layer)
    private val workoutData = FakeDataStore(WorkoutState())
    private val references = ReferenceRepository(FakeDataStore(ReferenceState()))
    private val logs = mutableListOf<String>()
    private val log: (String, Throwable?) -> Unit = { message, _ -> logs += message }

    private fun TestScope.handler(): PhoneItemHandler {
        val engine = WorkoutSyncEngine(Writer.WATCH, backgroundScope, DataStoreWorkoutStore(workoutData), DataLayerTransport(client), { 1_000L }, log)
        return PhoneItemHandler(engine, ReferenceSync(references, client, log), { client.localNodeId() }, log)
    }

    private fun change(path: String, json: String?, node: String = FakeDataLayer.PHONE_NODE, deleted: Boolean = false) =
        ItemChange(deleted, path, node, json?.let(PayloadCodec::encode))

    private fun workoutPath(id: String) = SyncPaths.workout(Writer.PHONE, id)

    @Test
    fun `a phone workout is saved and acknowledged before handle returns`() = runTest {
        val phoneWorkout = phoneStartedWorkout("p1")

        handler().handle(listOf(change(workoutPath("p1"), encodeWorkout(phoneWorkout))))

        assertEquals(setOf("p1"), workoutData.data.first().open.keys)
        val acks = (decodeAcks(layer.text(FakeDataLayer.WATCH_NODE, SyncPaths.acks(Writer.WATCH))!!) as DecodeResult.Ok).value
        assertEquals(Acks(mapOf("p1" to 1_000L)), acks)
    }

    @Test
    fun `phone acknowledgements are applied`() = runTest {
        val mine = phoneStartedWorkout("w1").let { dev.bishnoi.forgelog.sync.startWorkout("w1", 1_000, Writer.WATCH, "Mine").finish(2_000, Writer.WATCH) }
        workoutData.updateData { it.copy(open = mapOf("w1" to mine)) }

        handler().handle(listOf(change(SyncPaths.acks(Writer.PHONE), encodeAcks(Acks(mapOf("w1" to 2_000))))))

        assertEquals(emptyMap<String, Any>(), workoutData.data.first().open)
        assertEquals(listOf("w1"), workoutData.data.first().closed.map { it.id })
    }

    @Test
    fun `items written by this node and the watch's own paths are ignored`() = runTest {
        handler().handle(
            listOf(
                change(workoutPath("p1"), encodeWorkout(phoneStartedWorkout("p1")), node = FakeDataLayer.WATCH_NODE),
                change(SyncPaths.workout(Writer.WATCH, "w9"), encodeWorkout(phoneStartedWorkout("w9"))),
                change(SyncPaths.acks(Writer.WATCH), encodeAcks(Acks(emptyMap()))),
            ),
        )

        assertEquals(emptyMap<String, Any>(), workoutData.data.first().open)
        assertEquals(emptyList<String>(), logs)
    }

    @Test
    fun `a removed phone item is forgotten without touching the workout`() = runTest {
        val handler = handler()
        handler.handle(listOf(change(workoutPath("p1"), encodeWorkout(phoneStartedWorkout("p1")))))

        handler.handle(listOf(change(workoutPath("p1"), null, deleted = true)))

        assertEquals(setOf("p1"), workoutData.data.first().open.keys)
        // Its acknowledgement goes once the phone's item is gone.
        assertEquals(emptySet<String>(), (decodeAcks(layer.text(FakeDataLayer.WATCH_NODE, SyncPaths.acks(Writer.WATCH))!!) as DecodeResult.Ok).value.revisions.keys)
    }

    @Test
    fun `one bad event does not stop the others`() = runTest {
        val good = sampleRoutine("r1")
        val badRoutine = sampleRoutine("r2").let { it.copy(exercises = it.exercises.map { e -> e.copy(exerciseType = "teleport") }) }

        handler().handle(
            listOf(
                ItemChange(false, workoutPath("junk"), FakeDataLayer.PHONE_NODE, "not gzip".toByteArray()),
                change(workoutPath("p0"), "not json"),
                change(SyncPaths.routine("r2"), encodeRoutine(badRoutine)),
                ItemChange(false, SyncPaths.routine("none"), FakeDataLayer.PHONE_NODE, null),
                change(SyncPaths.routine("r1"), encodeRoutine(good)),
                change(workoutPath("p1"), encodeWorkout(phoneStartedWorkout("p1"))),
                change(SyncPaths.PROFILE, encodeProfile(ProfilePayload("Jordan", bodyweightKg = 70.0))),
            ),
        )

        assertEquals(setOf("p1"), workoutData.data.first().open.keys)
        assertEquals(setOf("r1"), references.state.first().routines.keys)
        assertEquals(70.0, references.currentProfile()?.bodyweightKg)
        assertTrue("logged ${logs.size}", logs.size >= 4)
    }

    @Test
    fun `routine list routines and deletions are applied`() = runTest {
        val handler = handler()
        val routines = (1..3).map { sampleRoutine("r$it") }

        handler.handle(routines.map { change(SyncPaths.routine(it.id), encodeRoutine(it)) })
        handler.handle(listOf(change(SyncPaths.ROUTINES, encodeRoutineList(RoutineList(routines.map { it.listEntry() }, 5_000)))))
        assertEquals(listOf("r1", "r2", "r3"), references.routines.first().map { it.id })

        handler.handle(listOf(change(SyncPaths.routine("r2"), null, deleted = true)))
        assertEquals(listOf("r1", "r3"), references.routines.first().map { it.id })

        handler.handle(listOf(change(SyncPaths.ROUTINES, encodeRoutineList(RoutineList(listOf(routines[0].listEntry()), 6_000)))))
        assertEquals(listOf("r1"), references.routines.first().map { it.id })
        assertEquals(setOf("r1"), references.state.first().routines.keys)
    }

    @Test
    fun `a list that names a routine whose event was missed fetches it from the data layer`() = runTest {
        val routine = sampleRoutine("r1")
        phone.put(SyncPaths.routine("r1"), PayloadCodec.encode(encodeRoutine(routine)))

        handler().handle(listOf(change(SyncPaths.ROUTINES, encodeRoutineList(RoutineList(listOf(routine.listEntry()), 5_000)))))

        assertEquals(listOf("r1"), references.routines.first().map { it.id })
    }

    @Test
    fun `reading everything at start brings in sixty routines the list and the profile`() = runTest {
        val routines = (1..60).map { sampleRoutine("r$it") }
        for (r in routines) phone.put(SyncPaths.routine(r.id), PayloadCodec.encode(encodeRoutine(r)))
        phone.put(SyncPaths.ROUTINES, PayloadCodec.encode(encodeRoutineList(RoutineList(routines.map { it.listEntry() }, 9_000))))
        phone.put(SyncPaths.PROFILE, PayloadCodec.encode(encodeProfile(ProfilePayload("Jordan"))))

        ReferenceSync(references, client, log).readAll()

        assertEquals(routines.map { it.id }, references.routines.first().map { it.id })
        assertEquals("Jordan", references.currentProfile()?.name)
        assertEquals(9_000L, references.state.first().list?.publishedAtMs)
    }

    @Test
    fun `a missing or bad routine at start does not block the others`() = runTest {
        val routines = (1..3).map { sampleRoutine("r$it") }
        phone.put(SyncPaths.routine("r1"), PayloadCodec.encode(encodeRoutine(routines[0])))
        phone.put(SyncPaths.routine("r2"), "garbage".toByteArray())
        // r3 is listed but its item is missing.
        phone.put(SyncPaths.ROUTINES, PayloadCodec.encode(encodeRoutineList(RoutineList(routines.map { it.listEntry() }, 9_000))))

        ReferenceSync(references, client, log).readAll()

        assertEquals(listOf("r1"), references.routines.first().map { it.id })
        assertNotNull(references.state.first().list)
        assertTrue(logs.isNotEmpty())
    }

    @Test
    fun `an unreachable data layer at start is logged and leaves the saved references alone`() = runTest {
        references.seed(listOf(sampleRoutine("r1")))
        client.failWith = java.io.IOException("gms down")

        ReferenceSync(references, client, log).readAll()

        assertEquals(listOf("r1"), references.routines.first().map { it.id })
        assertEquals(3, logs.size)
    }
}
