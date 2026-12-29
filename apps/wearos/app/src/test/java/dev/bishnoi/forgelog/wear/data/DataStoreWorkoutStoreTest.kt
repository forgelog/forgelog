package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.DataStore
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.addSet
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.deleteExercise
import dev.bishnoi.forgelog.sync.discard
import dev.bishnoi.forgelog.sync.finish
import dev.bishnoi.forgelog.sync.materialize
import dev.bishnoi.forgelog.sync.rename
import dev.bishnoi.forgelog.sync.revision
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataStoreWorkoutStoreTest {
    private fun store(state: WorkoutState = WorkoutState()): Pair<FakeDataStore<WorkoutState>, DataStoreWorkoutStore> =
        FakeDataStore(state).let { it to DataStoreWorkoutStore(it) }

    private suspend fun DataStore<WorkoutState>.current() = updateData { it }

    private val watchWorkout = dev.bishnoi.forgelog.sync.startWorkout("w1", 1_000, Writer.WATCH, "Mine")

    @Test
    fun `a finished and acknowledged workout is dropped and only its id remains`() = runBlocking {
        val (data, store) = store(WorkoutState(open = mapOf("w1" to watchWorkout)))
        val finished = watchWorkout.finish(2_000, Writer.WATCH)
        data.updateData { it.copy(open = mapOf("w1" to finished)) }

        assertEquals(listOf("w1"), store.outgoing().map { it.workoutId })
        store.markAcknowledged(mapOf("w1" to finished.revision(Writer.WATCH)!!))

        val state = data.current()
        assertEquals(emptyMap<String, Any>(), state.open)
        assertEquals(listOf(ClosedWorkout("w1", finished.lifecycle.stamp.ms)), state.closed)
        assertEquals(emptyMap<String, Long>(), state.acknowledged)
        assertEquals(emptyList<String>(), store.outgoing().map { it.workoutId })
    }

    @Test
    fun `an acknowledgement below the latest revision keeps the workout`() = runBlocking {
        val finished = watchWorkout.finish(2_000, Writer.WATCH)
        val (data, store) = store(WorkoutState(open = mapOf("w1" to finished)))

        store.markAcknowledged(mapOf("w1" to finished.revision(Writer.WATCH)!! - 1))

        assertEquals(setOf("w1"), data.current().open.keys)
        assertEquals(1, store.outgoing().size)
    }

    @Test
    fun `an active workout is never dropped by an acknowledgement`() = runBlocking {
        val (data, store) = store(WorkoutState(open = mapOf("w1" to watchWorkout)))

        store.markAcknowledged(mapOf("w1" to 5_000))

        assertEquals(setOf("w1"), data.current().open.keys)
        assertEquals(mapOf("w1" to 5_000L), store.acknowledged())
    }

    @Test
    fun `acknowledgements for workouts the watch does not hold are ignored`() = runBlocking {
        val (data, store) = store()

        store.markAcknowledged(mapOf("unknown" to 10))

        assertEquals(emptyMap<String, Long>(), data.current().acknowledged)
    }

    @Test
    fun `a late copy of a closed workout is ignored but still acknowledged`() = runBlocking {
        val closedState = WorkoutState(closed = listOf(ClosedWorkout("w1", 2_000)))
        val (data, store) = store(closedState)
        val late = watchWorkout.rename(3_000, Writer.PHONE, "Late phone edit")

        val result = store.mergePeer(late)

        assertNull(result)
        val state = data.current()
        assertEquals(emptyMap<String, Any>(), state.open)
        assertEquals(mapOf("w1" to late.revision(Writer.PHONE)!!), store.savedPeerRevisions())
    }

    @Test
    fun `a finished copy of a workout the watch never had is acknowledged but not stored`() = runBlocking {
        val (data, store) = store()
        val phone = dev.bishnoi.forgelog.sync.startWorkout("p1", 1_000, Writer.PHONE, "Phone").finish(2_000, Writer.PHONE)

        assertNull(store.mergePeer(phone))
        val discarded = dev.bishnoi.forgelog.sync.startWorkout("p2", 1_000, Writer.PHONE, "Phone").discard(2_000, Writer.PHONE)
        assertNull(store.mergePeer(discarded))

        val state = data.current()
        assertEquals(emptyMap<String, Any>(), state.open)
        assertEquals(setOf("p1", "p2"), state.closed.map { it.id }.toSet())
        assertEquals(mapOf("p1" to 2_000L, "p2" to 2_000L), store.savedPeerRevisions())
    }

    @Test
    fun `an active phone workout is stored and merged with later copies`() = runBlocking {
        val (_, store) = store()
        val phone = phoneStartedWorkout("p1", startedAtMs = 1_000)

        assertEquals(phone, store.mergePeer(phone))
        val edited = phone.rename(2_000, Writer.PHONE, "Renamed")
        val merged = store.mergePeer(edited)

        assertEquals("Renamed", merged?.materialize()?.name)
        assertEquals(edited.revision(Writer.PHONE), store.savedPeerRevisions()["p1"])
        assertEquals(1, store.outgoing().size)
    }

    @Test
    fun `the saved revision comes from the received copy even when merging lowers it`() = runBlocking {
        val watchCopy = phoneStartedWorkout("p1", 1_000)
        val (_, store) = store(WorkoutState(open = mapOf("p1" to watchCopy)))
        // The phone edited a set, then deleted its exercise: the copy it sends has no stamp above the deletion.
        val phoneCopy = watchCopy.addSet(5_000, Writer.PHONE, "p1-e1", NewSet("late")).deleteExercise(6_000, Writer.PHONE, "p1-e1")

        store.mergePeer(phoneCopy)

        assertEquals(phoneCopy.revision(Writer.PHONE), store.savedPeerRevisions()["p1"])
    }

    @Test
    fun `a closed phone workout the watch never edited is dropped at once`() = runBlocking {
        val phone = phoneStartedWorkout("p1", 1_000)
        val (data, store) = store(WorkoutState(open = mapOf("p1" to phone)))

        val merged = store.mergePeer(phone.finish(3_000, Writer.PHONE))

        assertNotNull(merged)
        assertEquals(emptyMap<String, Any>(), data.current().open)
        assertEquals(listOf("p1"), data.current().closed.map { it.id })
    }

    @Test
    fun `two active workouts are both kept and both published`() = runBlocking {
        val (data, store) = store()
        store.mergePeer(phoneStartedWorkout("a", 1_000))
        store.mergePeer(phoneStartedWorkout("b", 2_000))

        assertEquals(setOf("a", "b"), data.current().open.keys)
        assertEquals("b", data.current().currentRecord?.workoutId)
        assertEquals(setOf("a", "b"), store.outgoing().map { it.workoutId }.toSet())
    }

    @Test
    fun `remembered closed ids and saved revisions are bounded`() = runBlocking {
        val (data, store) = store()

        for (n in 0 until MAX_CLOSED_REMEMBERED + 15) {
            store.mergePeer(phoneStartedWorkout("p$n").finish(10_000L + n, Writer.PHONE))
        }

        val state = data.current()
        assertEquals(MAX_CLOSED_REMEMBERED, state.closed.size)
        assertEquals(MAX_CLOSED_REMEMBERED, state.savedPeerRevisions.size)
        assertTrue(state.closed.none { it.id == "p0" })
        assertTrue(state.closed.any { it.id == "p${MAX_CLOSED_REMEMBERED + 14}" })
    }

    @Test
    fun `parallel merges of different workouts are all kept`() = runBlocking {
        val (data, store) = store()

        (0 until 20).map { n -> async { store.mergePeer(phoneStartedWorkout("p$n", n.toLong())) } }.awaitAll()

        assertEquals(20, data.current().open.size)
        assertEquals(20, store.savedPeerRevisions().size)
    }

    @Test
    fun `mergePeer throws when the state cannot be saved`() = runBlocking {
        val failing = object : DataStore<WorkoutState> {
            override val data: Flow<WorkoutState> = emptyFlow()
            override suspend fun updateData(transform: suspend (t: WorkoutState) -> WorkoutState): WorkoutState =
                throw IOException("disk full")
        }

        val error = runCatching { DataStoreWorkoutStore(failing).mergePeer(phoneStartedWorkout("p1")) }.exceptionOrNull()

        assertTrue(error is IOException)
    }

    @Test
    fun `settling drops overlays of closed workouts`() = runBlocking {
        val finished = watchWorkout.finish(2_000, Writer.WATCH)
        val (data, store) = store(
            WorkoutState(
                open = mapOf("w1" to finished),
                uiOverlay = mapOf("w1" to WorkoutUiOverlay(initialRecords = mapOf("e" to mapOf("max_weight" to 1.0)))),
            ),
        )

        store.markAcknowledged(mapOf("w1" to finished.revision(Writer.WATCH)!!))

        assertFalse(data.current().uiOverlay.containsKey("w1"))
    }
}
