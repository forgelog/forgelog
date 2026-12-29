package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.application.CompletedWorkoutHistoryUseCases
import dev.bishnoi.forgelog.core.support.StoreRule
import dev.bishnoi.forgelog.core.support.complete
import dev.bishnoi.forgelog.core.support.record
import dev.bishnoi.forgelog.core.support.withWeight
import dev.bishnoi.forgelog.core.sync.PhoneWorkoutStore
import dev.bishnoi.forgelog.core.util.toIsoString
import dev.bishnoi.forgelog.sync.Lifecycle
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.deleteExercise
import dev.bishnoi.forgelog.sync.finish
import dev.bishnoi.forgelog.sync.revision
import dev.bishnoi.forgelog.sync.setSetCompleted
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a copy from the watch does to the phone's stored workouts. */
class WorkoutMergeTest {
    @get:Rule val rule = StoreRule()
    private val db get() = rule.db
    private var merges = 0
    private val sync by lazy { PhoneWorkoutStore(rule.store, onMerged = { merges++ }) }

    private suspend fun count(sql: String, vararg args: Any?) = db.first(sql, *args) { it.int(0) }!!

    private suspend fun savedSets(workoutId: String) = db.all(
        """SELECT ls.id, ls.completed FROM logged_sets ls
             JOIN workout_exercises we ON we.id = ls.workout_exercise_id
            WHERE we.workout_id = ? ORDER BY ls.id""",
        workoutId,
    ) { it.text(0) to it.bool(1) }

    @Test
    fun `a copy of an unknown workout is stored with the received revision`() = runBlocking<Unit> {
        val peer = record("w1", writer = Writer.WATCH).complete("s-w1-0", 1_500, Writer.WATCH)

        val saved = assertNotNull(sync.mergePeer(peer))

        assertEquals(peer, saved)
        assertEquals(peer, WorkoutRecords.find(db, "w1"))
        assertEquals(mapOf("w1" to 1_500L), sync.savedPeerRevisions())
        assertEquals(1, merges)
        assertEquals("w1", ActiveWorkouts.getActive(db)?.id)
    }

    @Test
    fun `edits made on both devices join`() = runBlocking<Unit> {
        val base = record("w1", writer = Writer.PHONE)
        WorkoutRecords.save(db, base.withWeight("s-w1-0", 110.0, 2_000, Writer.PHONE))

        sync.mergePeer(base.complete("s-w1-0", 2_500, Writer.WATCH))

        val detail = assertNotNull(ActiveWorkouts.getDetail(db, "w1")).exercises.single().sets.single()
        assertEquals(110.0, detail.weight)
        assertTrue(detail.completed)
    }

    @Test
    fun `the saved peer revision is the received copy's, whatever the merge makes of it`() = runBlocking<Unit> {
        val newer = record("w1").complete("s-w1-0", 5_000, Writer.WATCH)
        WorkoutRecords.save(db, newer)

        sync.mergePeer(record("w1"))

        assertEquals(1_000L, sync.savedPeerRevisions()["w1"])
        sync.mergePeer(newer.deleteExercise(6_000, Writer.WATCH, "e-w1"))
        assertEquals(6_000L, sync.savedPeerRevisions()["w1"])
    }

    @Test
    fun `a reinstalled phone with an empty database takes the watch's active workout`() = runBlocking<Unit> {
        assertNull(ActiveWorkouts.getActive(db))
        val peer = record("w1", startedAtMs = 500, sets = 2).complete("s-w1-0", 800, Writer.WATCH)

        sync.mergePeer(peer)

        val detail = assertNotNull(ActiveWorkouts.getDetail(db, "w1"))
        assertEquals(listOf(true, false), detail.exercises.single().sets.map { it.completed })
        assertEquals(mapOf("w1" to 800L), sync.savedPeerRevisions())
        assertEquals(mapOf("w1" to -1L), sync.acknowledged())
    }

    @Test
    fun `sets completed on the phone survive a watch finish and reach history and records`() = runBlocking<Unit> {
        val base = record("w1", writer = Writer.PHONE)
        WorkoutRecords.save(db, base.complete("s-w1-0", 1_500, Writer.PHONE))

        sync.mergePeer(base.finish(2_000, Writer.WATCH))

        assertEquals(listOf("s-w1-0" to true), savedSets("w1"))
        assertEquals(toIsoString(2_000), db.first("SELECT ended_at FROM workouts WHERE id = 'w1'") { it.text(0) })
        val records = db.all("SELECT record_type, value FROM personal_records WHERE exercise_id = 'ex1'") { it.text(0) to it.double(1) }
        assertTrue(records.contains("max_weight" to 100.0), records.toString())
        assertNull(ActiveWorkouts.getActive(db))
    }

    @Test
    fun `a late set merged into an already saved finished workout rewrites history`() = runBlocking<Unit> {
        val base = record("w1", writer = Writer.PHONE, sets = 2)
        val finished = base.finish(2_000, Writer.WATCH)
        sync.mergePeer(finished)
        assertEquals(listOf("s-w1-0" to false, "s-w1-1" to false), savedSets("w1"))

        sync.mergePeer(base.complete("s-w1-1", 1_800, Writer.PHONE))

        assertEquals(listOf("s-w1-0" to false, "s-w1-1" to true), savedSets("w1"))
        assertEquals(1, count("SELECT COUNT(*) FROM workouts"))
        assertTrue(count("SELECT COUNT(*) FROM personal_records WHERE exercise_id = 'ex1'") > 0)
    }

    @Test
    fun `a finished workout with an unknown exercise type is not saved and not acknowledged`() = runBlocking<Unit> {
        val peer = record("w1", exerciseType = "teleport").finish(2_000, Writer.WATCH)

        assertFailsWith<IllegalArgumentException> { sync.mergePeer(peer) }

        assertNull(WorkoutRecords.find(db, "w1"))
        assertEquals(emptyMap(), sync.savedPeerRevisions())
        assertEquals(0, count("SELECT COUNT(*) FROM workouts"))
        assertEquals(0, merges)
    }

    @Test
    fun `an active workout with an unknown exercise type is still saved`() = runBlocking<Unit> {
        sync.mergePeer(record("w1", exerciseType = "teleport").complete("s-w1-0", 1_500, Writer.WATCH))

        assertEquals("w1", WorkoutRecords.current(db)?.workoutId)
        assertEquals(mapOf("w1" to 1_500L), sync.savedPeerRevisions())
    }

    @Test
    fun `a watch change to an active workout refreshes the phone's record events`() = runBlocking<Unit> {
        val baseline = record("baseline", startedAtMs = 100, writer = Writer.PHONE).complete("s-baseline-0", 150, Writer.PHONE)
        sync.mergePeer(baseline.finish(200, Writer.PHONE))
        val phone = record("w1", startedAtMs = 1_000, writer = Writer.PHONE).withWeight("s-w1-0", 110.0, 1_100, Writer.PHONE)
        WorkoutRecords.save(db, phone)

        sync.mergePeer(phone.complete("s-w1-0", 1_200, Writer.WATCH))

        val events = ActiveRecordOverlay.events(db, "w1")
        assertEquals(setOf<String?>("s-w1-0"), events.map { it.loggedSetId }.toSet())
    }

    @Test
    fun `a rename and a deletion of a completed workout still hold after a later merge`() = runBlocking<Unit> {
        val base = record("w1", writer = Writer.PHONE, sets = 2)
        sync.mergePeer(base.finish(2_000, Writer.WATCH))
        val history = CompletedWorkoutHistoryUseCases(rule.store)
        history.renameCompletedWorkout("w1", "Mine")
        sync.mergePeer(base.complete("s-w1-0", 1_800, Writer.PHONE))
        assertEquals("Mine", db.first("SELECT name FROM workouts WHERE id = 'w1'") { it.text(0) })

        history.deleteCompletedWorkout("w1")
        sync.mergePeer(base.complete("s-w1-1", 1_900, Writer.PHONE))

        assertEquals(0, count("SELECT COUNT(*) FROM workouts"))
        assertIs<Lifecycle.Finished>(WorkoutRecords.find(db, "w1")?.lifecycle?.value)
    }

    @Test
    fun `only active workouts and unacknowledged edits are outgoing`() = runBlocking<Unit> {
        WorkoutRecords.save(db, record("active", writer = Writer.PHONE))
        WorkoutRecords.save(db, record("sent", writer = Writer.PHONE).finish(2_000, Writer.PHONE))
        WorkoutRecords.save(db, record("unsent", writer = Writer.PHONE).finish(2_000, Writer.PHONE))
        WorkoutRecords.save(db, record("theirs", writer = Writer.WATCH).finish(2_000, Writer.WATCH))
        val sentRevision = WorkoutRecords.find(db, "sent")!!.revision(Writer.PHONE)!!
        sync.markAcknowledged(mapOf("sent" to sentRevision, "theirs" to 5L, "unknown" to 9L))

        assertEquals(setOf("active", "unsent"), sync.outgoing().map { it.workoutId }.toSet())
        assertEquals(setOf("active", "unsent"), sync.acknowledged().keys)
        sync.markAcknowledged(mapOf("unsent" to 1L))
        assertEquals(setOf("active", "unsent"), sync.outgoing().map { it.workoutId }.toSet())
        sync.markAcknowledged(mapOf("unsent" to 2_000L, "active" to 50L))
        assertEquals(setOf("active"), sync.outgoing().map { it.workoutId }.toSet())
        assertEquals(50L, sync.acknowledged()["active"])
    }

    @Test
    fun `sync queries use the partial indexes`() = runBlocking<Unit> {
        suspend fun plan(sql: String) = db.all("EXPLAIN QUERY PLAN $sql") { it.text(3) }.joinToString()
        val outgoing = plan("SELECT record_json FROM workout_records WHERE state_kind = 'active' OR own_revision > acknowledged_revision")
        val current = plan("SELECT record_json FROM workout_records WHERE state_kind = 'active' ORDER BY started_at_ms DESC, workout_id DESC LIMIT 1")
        val peers = plan("SELECT workout_id, peer_revision FROM workout_records WHERE peer_revision IS NOT NULL")

        assertTrue("idx_workout_records_outgoing" in outgoing, outgoing)
        assertTrue("idx_workout_records_active" in current && "TEMP B-TREE" !in current, current)
        assertTrue("COVERING INDEX idx_workout_records_peer" in peers, peers)
    }

    @Test
    fun `a merge that adds nothing leaves the workout and its history alone`() = runBlocking<Unit> {
        val peer = record("w1").finish(2_000, Writer.WATCH)
        sync.mergePeer(peer)
        db.run("UPDATE workouts SET name = 'Edited in place' WHERE id = 'w1'")

        sync.mergePeer(peer)

        assertEquals("Edited in place", db.first("SELECT name FROM workouts WHERE id = 'w1'") { it.text(0) })
        assertEquals(1, merges)
    }
}
