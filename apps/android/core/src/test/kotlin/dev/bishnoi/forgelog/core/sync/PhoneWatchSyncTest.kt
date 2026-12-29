package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.db.repositories.ActiveWorkouts
import dev.bishnoi.forgelog.core.db.repositories.WorkoutRecords
import dev.bishnoi.forgelog.core.support.StoreRule
import dev.bishnoi.forgelog.core.support.complete
import dev.bishnoi.forgelog.core.support.record
import dev.bishnoi.forgelog.sync.Acks
import dev.bishnoi.forgelog.sync.Lifecycle
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.addSet
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.PeerSnapshot
import dev.bishnoi.forgelog.sync.PeerTransport
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.WorkoutStore
import dev.bishnoi.forgelog.sync.WorkoutSyncEngine
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeAcks
import dev.bishnoi.forgelog.sync.encodeAcks
import dev.bishnoi.forgelog.sync.encodeWorkout
import dev.bishnoi.forgelog.sync.finish
import dev.bishnoi.forgelog.sync.merge
import dev.bishnoi.forgelog.sync.revision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The two Data Layer "sides": what each device has written. */
private class Link {
    val workouts = mapOf(Writer.PHONE to LinkedHashMap<String, String>(), Writer.WATCH to LinkedHashMap<String, String>())
    val acks = HashMap<Writer, String>()
}

private class FakeTransport(private val writer: Writer, private val link: Link) : PeerTransport {
    override suspend fun publish(record: WorkoutRecord) {
        link.workouts.getValue(writer)[record.workoutId] = encodeWorkout(record)
    }

    override suspend fun withdraw(workoutId: String) {
        link.workouts.getValue(writer).remove(workoutId)
    }

    override suspend fun publishAcks(acks: Acks) {
        link.acks[writer] = encodeAcks(acks)
    }

    override suspend fun readPeer() = PeerSnapshot(link.workouts.getValue(writer.other).toMap(), link.acks[writer.other])

    override suspend fun ownPublished(): Set<String> = link.workouts.getValue(writer).keys.toSet()
}

/** A simple in-memory device: the watch side of the exchange. */
private class MemoryStore(private val writer: Writer) : WorkoutStore {
    val records = LinkedHashMap<String, WorkoutRecord>()
    private val acked = HashMap<String, Long>()
    private val savedPeer = HashMap<String, Long>()

    override suspend fun mergePeer(peer: WorkoutRecord): WorkoutRecord {
        val merged = records[peer.workoutId]?.let { merge(it, peer) } ?: peer
        records[peer.workoutId] = merged
        peer.revision(writer.other)?.let { savedPeer[peer.workoutId] = maxOf(savedPeer[peer.workoutId] ?: -1, it) }
        return merged
    }

    private fun pending(record: WorkoutRecord) = record.revision(writer)?.let { it > (acked[record.workoutId] ?: -1) } ?: false

    override suspend fun outgoing() = records.values.filter { it.isActive || pending(it) }

    override suspend fun acknowledged() = acked.toMap()

    override suspend fun markAcknowledged(acks: Map<String, Long>) {
        for ((id, revision) in acks) acked[id] = maxOf(acked[id] ?: -1, revision)
    }

    override suspend fun savedPeerRevisions() = savedPeer.toMap()
}

/** The phone with its real database talking to a simple watch through a fake transport. */
class PhoneWatchSyncTest {
    @get:Rule val rule = StoreRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val link = Link()
    private val watchStore = MemoryStore(Writer.WATCH)
    private val phoneStore by lazy { PhoneWorkoutStore(rule.store) }
    private val phone by lazy { WorkoutSyncEngine(Writer.PHONE, scope, phoneStore, FakeTransport(Writer.PHONE, link), System::currentTimeMillis) }
    private val watch by lazy { WorkoutSyncEngine(Writer.WATCH, scope, watchStore, FakeTransport(Writer.WATCH, link), System::currentTimeMillis) }

    @After
    fun stop() = scope.cancel()

    private suspend fun settle() {
        repeat(3) {
            phone.refreshNow()
            watch.refreshNow()
        }
    }

    private fun savedAcks(side: Writer) = (decodeAcks(link.acks.getValue(side)) as DecodeResult.Ok).value.revisions

    @Test
    fun `edits made on both sides while apart end up in one finished workout in the phone's history`() = runBlocking<Unit> {
        val started = ActiveWorkouts.start(rule.db, name = "Push", nowMs = 1_000)
        val exercise = ActiveWorkouts.addExercise(rule.db, started.id, rule.seededExercise("Barbell Bench Press - Medium Grip").id, 1_001)
        val phoneSet = ActiveWorkouts.addSet(rule.db, exercise.id, nowMs = 1_002)
        settle()
        assertTrue(started.id in link.workouts.getValue(Writer.PHONE))
        assertNotNull(watchStore.records[started.id])

        // Apart: the phone completes its set, the watch logs and completes another and finishes.
        ActiveWorkouts.setSetCompletion(rule.db, phoneSet.id, true, 2_000)
        val onWatch = watchStore.records.getValue(started.id)
        val withSet = onWatch.addSet(2_100, Writer.WATCH, exercise.id, NewSet(id = "watch-set", weight = 90.0, reps = 5))
        watchStore.records[started.id] = withSet.complete("watch-set", 2_200, Writer.WATCH).finish(2_300, Writer.WATCH)
        settle()

        val sets = rule.db.all(
            "SELECT ls.id, ls.completed FROM logged_sets ls JOIN workout_exercises we ON we.id = ls.workout_exercise_id WHERE we.workout_id = ?",
            started.id,
        ) { it.text(0) to it.bool(1) }.toMap()
        assertEquals(mapOf(phoneSet.id to true, "watch-set" to true), sets)
        assertNull(ActiveWorkouts.getActive(rule.db))
        // Everything is acknowledged both ways, so no item stays published.
        assertEquals(emptyMap(), link.workouts.getValue(Writer.PHONE))
        assertEquals(emptyMap(), link.workouts.getValue(Writer.WATCH))
        assertEquals(emptyList(), phoneStore.outgoing())
    }

    @Test
    fun `the phone acknowledges a watch copy only once it is saved, and not at all when saving fails`() = runBlocking<Unit> {
        val bad = record("bad", exerciseType = "teleport").finish(2_000, Writer.WATCH)
        val good = record("good", startedAtMs = 500).complete("s-good-0", 900, Writer.WATCH)
        watchStore.records["bad"] = bad
        watchStore.records["good"] = good

        settle()

        assertNull(WorkoutRecords.find(rule.db, "bad"))
        assertNotNull(WorkoutRecords.find(rule.db, "good"))
        assertEquals(mapOf("good" to 900L), savedAcks(Writer.PHONE))
        assertEquals(setOf("good"), phoneStore.savedPeerRevisions().keys)
        // The watch keeps the one that could not be saved.
        assertEquals(setOf("bad", "good"), link.workouts.getValue(Writer.WATCH).keys)
    }

    @Test
    fun `a reinstalled phone gets back what the watch still holds`() = runBlocking<Unit> {
        watchStore.records["w1"] = record("w1", startedAtMs = 500, sets = 2).complete("s-w1-0", 800, Writer.WATCH)

        settle()

        val detail = assertNotNull(ActiveWorkouts.getDetail(rule.db, "w1"))
        assertEquals(listOf(true, false), detail.exercises.single().sets.map { it.completed })
        assertEquals("w1", ActiveWorkouts.getActive(rule.db)?.id)
    }

    @Test
    fun `a phone edit is published and then withdrawn once the watch has saved the finished workout`() = runBlocking<Unit> {
        val started = ActiveWorkouts.start(rule.db, nowMs = 1_000)
        settle()
        assertTrue(started.id in link.workouts.getValue(Writer.PHONE))

        ActiveWorkouts.finish(rule.db, started.id, 2_000)
        phone.refreshNow()
        assertTrue(started.id in link.workouts.getValue(Writer.PHONE))
        watch.refreshNow()
        phone.refreshNow()

        assertEquals(emptyMap(), link.workouts.getValue(Writer.PHONE))
        assertTrue(watchStore.records.getValue(started.id).lifecycle.value is Lifecycle.Finished)
    }
}
