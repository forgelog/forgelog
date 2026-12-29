package dev.bishnoi.forgelog.wear.data

import dev.bishnoi.forgelog.sync.ProfilePayload
import dev.bishnoi.forgelog.sync.RoutineList
import dev.bishnoi.forgelog.sync.encodeRoutine
import dev.bishnoi.forgelog.sync.encodeRoutineList
import dev.bishnoi.forgelog.sync.listEntry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceRepositoryTest {
    private var now = 5_000L
    private val references = ReferenceRepository(FakeDataStore(ReferenceState())) { now }

    private fun routine(n: Int) = sampleRoutine("r$n", "Routine $n")

    @Test
    fun `listed routines show in list order and unlisted ones are pruned`() = runBlocking {
        val all = (1..3).map(::routine)
        references.seed(all)
        references.applyList(RoutineList(listOf(all[2], all[0]).map { it.listEntry() }, publishedAtMs = 2_000))

        assertEquals(listOf("r3", "r1"), references.routines.first().map { it.id })
        assertEquals(setOf("r1", "r3"), references.state.first().routines.keys)
    }

    @Test
    fun `a listed routine that has not arrived yet is simply absent`() = runBlocking {
        references.applyList(RoutineList(listOf(routine(1).listEntry(), routine(2).listEntry()), 1_000))
        references.applyRoutine(routine(2))

        assertEquals(listOf("r2"), references.routines.first().map { it.id })
    }

    @Test
    fun `sixty routines are all kept`() = runBlocking {
        val all = (1..60).map(::routine)
        references.seed(all)

        assertEquals(all.map { it.id }, references.routines.first().map { it.id })
        assertEquals(60, references.state.first().routines.size)
    }

    @Test
    fun `a routine the watch cannot run is rejected and the others stay`() = runBlocking {
        references.seed(listOf(routine(1)))
        val bad = routine(2).let { it.copy(exercises = it.exercises.map { e -> e.copy(exerciseType = "teleport") }) }

        val error = runCatching { references.applyRoutine(bad) }.exceptionOrNull()

        assertEquals(IllegalArgumentException::class.java, error?.javaClass)
        assertEquals(listOf("r1"), references.routines.first().map { it.id })
        val badSet = routine(3).let { it.copy(exercises = it.exercises.map { e -> e.copy(sets = e.sets.map { s -> s.copy(setType = "odd") }) }) }
        assertTrue(runCatching { references.applyRoutine(badSet) }.isFailure)
    }

    @Test
    fun `removing a routine leaves the others`() = runBlocking {
        references.seed((1..2).map(::routine))

        references.removeRoutine("r1")

        assertEquals(listOf("r2"), references.routines.first().map { it.id })
        assertNull(references.currentRoutine("r1"))
    }

    @Test
    fun `an older list does not replace a newer one`() = runBlocking {
        references.seed((1..2).map(::routine), publishedAtMs = 9_000)

        references.applyList(RoutineList(listOf(routine(1).listEntry()), publishedAtMs = 8_000))

        assertEquals(2, references.routines.first().size)
        assertEquals(9_000L, references.state.first().list?.publishedAtMs)
    }

    @Test
    fun `received time moves with each reference item`() = runBlocking {
        references.applyProfile(ProfilePayload("Jordan"))
        assertEquals(5_000L, references.state.first().receivedAtMs)

        now = 7_000
        references.applyList(RoutineList(emptyList(), 1))

        assertEquals(7_000L, references.state.first().receivedAtMs)
        assertEquals("Jordan", references.currentProfile()?.name)
    }

    @Test
    fun `reference state round trips through its file and skips a bad routine`() {
        val state = ReferenceState(
            list = RoutineList(listOf(routine(1).listEntry(), routine(2).listEntry()), 3_000),
            routines = mapOf("r1" to routine(1), "r2" to routine(2)),
            profile = ProfilePayload("Jordan", bodyweightKg = 80.0),
            receivedAtMs = 4_000,
        )
        val out = ByteArrayOutputStream().also { runBlocking { ReferenceStateSerializer.writeTo(state, it) } }.toString()

        assertEquals(state, runBlocking { ReferenceStateSerializer.readFrom(ByteArrayInputStream(out.toByteArray())) })

        val damaged = stateJson.encodeToString(
            ReferenceStateFile.serializer(),
            ReferenceStateFile(
                routineList = encodeRoutineList(state.list!!),
                routines = mapOf("r1" to encodeRoutine(routine(1)), "r2" to "not a routine", "r3" to "{\"min_reader_version\":99}"),
            ),
        )
        val read = runBlocking { ReferenceStateSerializer.readFrom(ByteArrayInputStream(damaged.toByteArray())) }
        assertEquals(setOf("r1"), read.routines.keys)
        assertEquals(2, read.list?.routines?.size)
    }
}
