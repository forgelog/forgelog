package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.db.repositories.ReferenceSnapshot
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.ProfilePayload
import dev.bishnoi.forgelog.sync.RoutineExercise
import dev.bishnoi.forgelog.sync.RoutinePayload
import dev.bishnoi.forgelog.sync.RoutineSet
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.decodeRoutineList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeSink : ReferenceSink {
    val items = LinkedHashMap<String, String>()
    val log = ArrayList<String>()
    var failPut: (String) -> Boolean = { false }
    var failDelete = false

    override suspend fun put(path: String, json: String) {
        if (failPut(path)) throw IOException("offline")
        log += "put $path"
        items[path] = json
    }

    override suspend fun delete(path: String) {
        if (failDelete) throw IOException("offline")
        log += "delete $path"
        items.remove(path)
    }

    override suspend fun readOwn(path: String): String? = items[path]
}

private fun routine(id: String, name: String = "Routine $id", weight: Double = 60.0) = RoutinePayload(
    id = id,
    name = name,
    exercises = listOf(
        RoutineExercise("re-$id", "ex1", "Squat", "weight_reps", 0, null, null, listOf(RoutineSet("rs-$id", 0, "normal", targetWeight = weight, targetReps = 5))),
    ),
)

@OptIn(ExperimentalCoroutinesApi::class)
class ReferencePublisherTest {
    private var snapshot = ReferenceSnapshot(listOf(routine("a"), routine("b")), ProfilePayload("Jordan"))
    private var now = 1_000L
    private val sink = FakeSink()
    private fun publisher(sink: ReferenceSink = this.sink) = ReferencePublisher({ snapshot }, sink, { now++ })

    private fun publishedAt(sink: FakeSink = this.sink) =
        (decodeRoutineList(sink.items.getValue(SyncPaths.ROUTINES)) as DecodeResult.Ok).value.publishedAtMs

    @Test
    fun `the first publish sends every routine before the list, then the profile`() = runTest {
        assertTrue(publisher().publish())

        assertEquals(
            listOf("put /forgelog/v3/routine/a", "put /forgelog/v3/routine/b", "put ${SyncPaths.ROUTINES}", "put ${SyncPaths.PROFILE}"),
            sink.log,
        )
    }

    @Test
    fun `nothing is sent again while nothing changed`() = runTest {
        val publisher = publisher()
        publisher.publish()
        sink.log.clear()

        assertTrue(publisher.publish())

        assertEquals(emptyList(), sink.log)
    }

    @Test
    fun `a changed routine goes out alone with a new list`() = runTest {
        val publisher = publisher()
        publisher.publish()
        val before = publishedAt()
        sink.log.clear()
        snapshot = ReferenceSnapshot(listOf(routine("a"), routine("b", weight = 80.0)), snapshot.profile)

        publisher.publish()

        assertEquals(listOf("put /forgelog/v3/routine/b", "put ${SyncPaths.ROUTINES}"), sink.log)
        assertTrue(publishedAt() > before)
    }

    @Test
    fun `a changed profile goes out alone`() = runTest {
        val publisher = publisher()
        publisher.publish()
        sink.log.clear()
        snapshot = ReferenceSnapshot(snapshot.routines, ProfilePayload("Sam"))

        publisher.publish()

        assertEquals(listOf("put ${SyncPaths.PROFILE}"), sink.log)
    }

    @Test
    fun `the item of a removed routine is deleted after the new list is sent`() = runTest {
        val publisher = publisher()
        publisher.publish()
        sink.log.clear()
        snapshot = ReferenceSnapshot(listOf(routine("a")), snapshot.profile)

        publisher.publish()

        assertEquals(listOf("put ${SyncPaths.ROUTINES}", "delete /forgelog/v3/routine/b"), sink.log)
    }

    @Test
    fun `a failed delete is retried by the next publish`() = runTest {
        val publisher = publisher()
        publisher.publish()
        snapshot = ReferenceSnapshot(listOf(routine("a")), snapshot.profile)
        sink.failDelete = true
        assertEquals(false, publisher.publish())
        sink.failDelete = false
        sink.log.clear()

        assertTrue(publisher.publish())

        assertEquals(listOf("delete /forgelog/v3/routine/b"), sink.log)
    }

    @Test
    fun `a restarted process resends everything but keeps the list's time while its content is the same`() = runTest {
        publisher().publish()
        val before = publishedAt()
        sink.log.clear()
        now = 50_000

        publisher().publish()

        assertEquals(4, sink.log.size)
        assertEquals(before, publishedAt())
    }

    @Test
    fun `a restarted process gives a changed list a new time and removes routines it no longer has`() = runTest {
        publisher().publish()
        val before = publishedAt()
        snapshot = ReferenceSnapshot(listOf(routine("a")), snapshot.profile)
        now = 50_000

        publisher().publish()

        assertTrue(publishedAt() >= 50_000 && publishedAt() > before)
        assertTrue("/forgelog/v3/routine/b" !in sink.items)
    }

    @Test
    fun `an answer to request-sync rewrites everything with a new time`() = runTest {
        val publisher = publisher()
        publisher.publish()
        val before = publishedAt()
        sink.log.clear()

        publisher.publish(everything = true)

        assertEquals(4, sink.log.size)
        assertTrue(publishedAt() > before)
    }

    @Test
    fun `when a routine cannot be sent the list is held back and the next publish tries again`() = runTest {
        val publisher = publisher()
        sink.failPut = { it.endsWith("/routine/b") }
        assertEquals(false, publisher.publish())
        assertTrue(SyncPaths.ROUTINES !in sink.items)
        sink.failPut = { false }
        sink.log.clear()

        assertTrue(publisher.publish())

        assertEquals(listOf("put /forgelog/v3/routine/b", "put ${SyncPaths.ROUTINES}", "put ${SyncPaths.PROFILE}"), sink.log)
    }

    @Test
    fun `a burst of database writes publishes once after they settle`() = runTest {
        val changes = MutableSharedFlow<Unit>()
        val scope = TestScope(testScheduler)
        publisher().start(scope, changes)
        runCurrent()

        repeat(3) {
            changes.emit(Unit)
            advanceTimeBy(300)
        }
        assertEquals(emptyList(), sink.log)
        advanceTimeBy(1_000)
        advanceUntilIdle()

        assertEquals(4, sink.log.size)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
