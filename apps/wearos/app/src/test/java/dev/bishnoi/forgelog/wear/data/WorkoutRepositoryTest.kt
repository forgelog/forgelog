package dev.bishnoi.forgelog.wear.data

import dev.bishnoi.forgelog.sync.Lifecycle
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.addSet
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.materialize
import dev.bishnoi.forgelog.sync.rename
import dev.bishnoi.forgelog.sync.revision
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WorkoutRepositoryTest {
    private var changes = 0
    private lateinit var fixture: WearRepositoryTestFixture
    private val workouts get() = fixture.workouts

    @Before
    fun setUp() {
        fixture = WearRepositoryTestFixture(
            listOf("w1", "we1", "s1", "s2", "we2", "s3", "w2", "we3", "s4", "s5", "we4", "s6", "w3", "we5", "s7", "s8", "we6", "s9"),
            onChanged = { changes++ },
        )
    }

    @After
    fun tearDown() = fixture.close()

    private suspend fun state() = workouts.state.first()

    @Test
    fun `a started workout copies the routine and persists edits`() = runBlocking {
        fixture.seedReferenceState()

        val workout = workouts.startWorkout("r1")
        workouts.updateSetValues("s1", weight = 75.0, reps = 5)
        workouts.markSetCompleted("s1", completed = true)

        val active = state().activeWorkout
        assertEquals("w1", workout.id)
        assertEquals("Push Day", active?.name)
        assertEquals("r1", active?.routineId)
        assertEquals(listOf("Bench Press", "Plank"), active?.exercises?.map { it.exerciseName })
        val bench = active?.exercises?.first()
        assertEquals(62.5, bench?.initialRecords?.get("max_weight"))
        assertEquals(listOf(75.0, 55.0), bench?.sets?.map { it.weight })
        assertEquals(true, bench?.sets?.first()?.completed)
        assertEquals(Instant.parse("2026-07-23T10:00:00Z").toString(), active?.startedAt)
        assertEquals(80.0, state().open.getValue("w1").fields.bodyweightKg.value)
        assertTrue(changes > 0)
    }

    @Test
    fun `finish keeps the workout waiting for the phone until it is acknowledged`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")

        workouts.finishWorkout("w1")

        assertNull(state().activeWorkout)
        val record = state().open.getValue("w1")
        assertTrue(record.lifecycle.value is Lifecycle.Finished)
        assertEquals(1, workouts.waitingForPhone.first())
        assertEquals(listOf("w1"), fixture.store.outgoing().map { it.workoutId })

        fixture.store.markAcknowledged(mapOf("w1" to record.revision(Writer.WATCH)!!))

        assertEquals(0, workouts.waitingForPhone.first())
        assertEquals(emptyMap<String, Any>(), state().open)
        assertEquals(listOf("w1"), state().closed.map { it.id })
    }

    @Test
    fun `a pending finish stays while a later workout remains usable`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")
        workouts.finishWorkout("w1")

        val second = workouts.startWorkout("r1")
        workouts.updateSetValues(second.exercises.first().sets.first().id, 70.0, 6)

        assertEquals(setOf("w1", "w2"), state().open.keys)
        assertEquals("w2", state().activeWorkout?.id)
        assertEquals(1, workouts.waitingForPhone.first())
    }

    @Test
    fun `finishing a finished workout does nothing`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")
        workouts.finishWorkout("w1")
        val before = state()

        workouts.finishWorkout("w1")

        assertEquals(before, state())
        assertTrue(runCatching { workouts.finishWorkout("missing") }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `starting another workout cannot overwrite an active one`() = runBlocking {
        fixture.seedReferenceState()
        val original = workouts.startWorkout("r1")

        val error = runCatching { workouts.startWorkout("r1") }.exceptionOrNull()
        val resumed = workouts.startOrResumeWorkout("missing-routine")

        assertEquals(ActiveWorkoutExistsException::class.java, error?.javaClass)
        assertEquals(original, resumed)
        assertEquals(setOf("w1"), state().open.keys)
    }

    @Test
    fun `starting an unknown routine fails without a record`() = runBlocking {
        fixture.seedReferenceState()

        val error = runCatching { workouts.startWorkout("nope") }.exceptionOrNull()

        assertEquals(IllegalArgumentException::class.java, error?.javaClass)
        assertEquals(emptyMap<String, Any>(), state().open)
    }

    @Test
    fun `discard rejects an unknown id and keeps a discarded copy for the phone`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")

        assertEquals(IllegalArgumentException::class.java, runCatching { workouts.discardWorkout("other") }.exceptionOrNull()?.javaClass)
        workouts.discardWorkout("w1")

        assertNull(state().activeWorkout)
        assertEquals(Lifecycle.Discarded, state().open.getValue("w1").lifecycle.value)
        assertEquals(emptyMap<String, Any>(), state().uiOverlay)
        assertEquals(1, workouts.waitingForPhone.first())
    }

    @Test
    fun `PR alerts require a baseline and fire once per exercise`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")
        workouts.updateSetValues("s1", weight = 75.0, reps = 5)

        val first = workouts.markSetCompleted("s1", completed = true)
        val extra = workouts.addSet("we1")
        workouts.updateSetValues(extra.id, weight = 80.0, reps = 5)
        val second = workouts.markSetCompleted(extra.id, completed = true)

        assertEquals(listOf("max_weight"), first.map { it.value })
        assertEquals(emptyList<String>(), second.map { it.value })
        assertEquals(setOf("max_weight"), state().activeWorkout?.exercises?.first()?.alertedRecordTypes)
        assertEquals(3, extra.position + 1)
    }

    @Test
    fun `missing PR baselines stay silent`() = runBlocking {
        fixture.seedReferenceState(listOf(sampleRoutine().copy(records = emptyList())))
        workouts.startWorkout("r1")
        workouts.updateSetValues("s1", weight = 75.0, reps = 5)

        val alerts = workouts.markSetCompleted("s1", completed = true)

        assertEquals(emptyList<String>(), alerts.map { it.value })
        assertEquals(emptySet<String>(), state().activeWorkout?.exercises?.first()?.alertedRecordTypes)
    }

    @Test
    fun `set edits cycle type remove sets and delete exercises`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")

        workouts.cycleSetType("s1")
        workouts.updateSetDuration("s3", 50)
        workouts.updateSetDistance("s3", 100.0)
        workouts.removeSet("s2")
        workouts.deleteExercise("we2")

        val active = state().activeWorkout!!
        assertEquals(listOf("we1"), active.exercises.map { it.id })
        assertEquals(listOf("s1"), active.exercises.single().sets.map { it.id })
        assertEquals("warmup", active.exercises.single().sets.single().setType)
        assertEquals(emptyMap<String, Any>(), state().uiOverlay.getValue("w1").initialRecords - "we1")
    }

    @Test
    fun `unknown ids are rejected without changing the workout`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")
        val before = state()

        assertEquals(IllegalArgumentException::class.java, runCatching { workouts.removeSet("missing") }.exceptionOrNull()?.javaClass)
        assertEquals(IllegalArgumentException::class.java, runCatching { workouts.cycleSetType("missing") }.exceptionOrNull()?.javaClass)
        assertEquals(IllegalArgumentException::class.java, runCatching { workouts.addSet("missing") }.exceptionOrNull()?.javaClass)

        assertEquals(before, state())
    }

    @Test
    fun `editing without an active workout is rejected`() = runBlocking {
        val error = runCatching { workouts.updateSetValues("s1", 1.0, 1) }.exceptionOrNull()

        assertEquals(IllegalArgumentException::class.java, error?.javaClass)
    }

    @Test
    fun `concurrent edits are serialized without dropping fields`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")

        coroutineScope {
            val values = async { workouts.updateSetValues("s1", 72.5, 6) }
            val duration = async { workouts.updateSetDuration("s1", 45) }
            values.await()
            duration.await()
        }

        val set = state().activeWorkout?.exercises?.first()?.sets?.first()
        assertEquals(72.5, set?.weight)
        assertEquals(6, set?.reps)
        assertEquals(45, set?.durationSeconds)
    }

    @Test
    fun `a newer workout from the phone waits until the one in use is closed`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")
        fixture.store.mergePeer(phoneStartedWorkout("phone-w", startedAtMs = fixture.clock.get().toEpochMilli() + 5_000))

        assertEquals("w1", state().activeWorkout?.id)
        assertEquals("w1", workouts.startOrResumeWorkout("r1").id)

        workouts.finishWorkout("w1")

        assertEquals("phone-w", state().activeWorkout?.id)
    }

    @Test
    fun `an edit reaches the workout that has the set, also when it is not the current one`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")
        fixture.store.mergePeer(phoneStartedWorkout("phone-w", startedAtMs = fixture.clock.get().toEpochMilli() + 5_000))

        workouts.updateSetValues("phone-w-s1", 65.0, 4)
        workouts.markSetCompleted("phone-w-s1", true)

        val edited = state().activeWorkout("phone-w")!!.exercises.single().sets.first()
        assertEquals(65.0, edited.weight)
        assertEquals(true, edited.completed)
        assertEquals("w1", state().activeWorkout?.id)
    }

    @Test
    fun `without one in use the most recently started workout is current and the next takes over when it closes`() = runBlocking {
        fixture.seedReferenceState()
        fixture.store.mergePeer(phoneStartedWorkout("w1", startedAtMs = fixture.clock.get().toEpochMilli()))
        fixture.store.mergePeer(phoneStartedWorkout("phone-w", startedAtMs = fixture.clock.get().toEpochMilli() + 5_000))

        assertEquals("phone-w", state().activeWorkout?.id)
        assertEquals(setOf("w1", "phone-w"), state().open.keys)

        workouts.finishWorkout("phone-w")

        assertEquals("w1", state().activeWorkout?.id)
        assertEquals("w1", workouts.startOrResumeWorkout("r1").id)
    }

    @Test
    fun `phone edits made before a watch finish survive the finish`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")
        val phoneCopy = state().open.getValue("w1")
            .rename(fixture.clock.get().toEpochMilli() + 10, Writer.PHONE, "Phone name")
            .addSet(fixture.clock.get().toEpochMilli() + 10, Writer.PHONE, "we1", NewSet(id = "phone-set", weight = 40.0))
        fixture.store.mergePeer(phoneCopy)
        fixture.clock.set(fixture.clock.get().plusSeconds(60))

        workouts.markSetCompleted("s1", true)
        workouts.finishWorkout("w1")

        val finished = state().open.getValue("w1").materialize()
        assertEquals("Phone name", finished.name)
        assertTrue(finished.exercises.first().sets.any { it.id == "phone-set" && it.weight == 40.0 })
        assertTrue(finished.exercises.first().sets.first { it.id == "s1" }.completed)
        assertTrue(finished.lifecycle is Lifecycle.Finished)
    }

    @Test
    fun `a workout survives recreating the store from the file`() = runBlocking {
        fixture.seedReferenceState()
        workouts.startWorkout("r1")
        workouts.updateSetValues("s1", 77.5, 4)
        val text = fixture.workoutFile.readText()

        WearRepositoryTestFixture(workoutFileContents = text).use { restored ->
            val active = restored.workouts.state.first().activeWorkout
            assertEquals("w1", active?.id)
            assertEquals(77.5, active?.exercises?.first()?.sets?.first()?.weight)
            assertEquals("w1", restored.workouts.state.first().inUseId)
            assertEquals(62.5, active?.exercises?.first()?.initialRecords?.get("max_weight"))
        }
    }
}
