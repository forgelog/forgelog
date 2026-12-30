package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.support.StoreRule
import dev.bishnoi.forgelog.core.support.record
import dev.bishnoi.forgelog.core.util.toIsoString
import dev.bishnoi.forgelog.sync.Lifecycle
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Workouts in progress as stored records. */
class ActiveWorkoutsRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val db get() = rule.db

    private suspend fun count(table: String) = db.first("SELECT COUNT(*) FROM $table") { it.int(0) }
    private suspend fun stateKind(id: String) = db.first("SELECT state_kind FROM workout_records WHERE workout_id = ?", id) { it.text(0) }

    @Test
    fun `an active workout lives only in record storage and survives reads`() = runBlocking<Unit> {
        val workout = ActiveWorkouts.start(db, name = "Record workout", nowMs = 1000)

        val active = assertNotNull(ActiveWorkouts.getActive(db))
        assertEquals(workout.id, active.id)
        assertEquals("Record workout", active.name)
        assertEquals(toIsoString(1000), active.startedAt)
        assertEquals(0, count("workouts"))
        assertEquals("active", stateKind(workout.id))
        val stored = assertNotNull(WorkoutRecords.find(db, workout.id))
        assertIs<Lifecycle.Active>(stored.lifecycle.value)
    }

    @Test
    fun `exercise and set edits persist and read back`() = runBlocking<Unit> {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = ActiveWorkouts.start(db, nowMs = 1000)
        val exercise = ActiveWorkouts.addExercise(db, workout.id, bench.id, 1001)
        val set = ActiveWorkouts.addSet(db, exercise.id, SetType.NORMAL, 1002)

        ActiveWorkouts.updateSetValues(db, set.id, LoggedSetValueUpdate(weight = Opt.Of(100.0), reps = Opt.Of(5)), 1003)
        ActiveWorkouts.setSetCompletion(db, set.id, true, 1004)

        val detail = assertNotNull(ActiveWorkouts.getDetail(db, workout.id))
        val e = detail.exercises.single()
        assertEquals(listOf(exercise.id, bench.id, bench.name), listOf(e.id, e.exerciseId, e.exercise.name))
        val s = e.sets.single()
        assertEquals(listOf(set.id, 100.0, 5, true), listOf(s.id, s.weight, s.reps, s.completed))
        assertEquals(toIsoString(1004), s.completedAt)
    }

    @Test
    fun `an edit that names a set changes the workout that owns it`() = runBlocking<Unit> {
        val first = record("first", startedAtMs = 1000, sets = 1)
        val second = record("second", startedAtMs = 2000, sets = 1)
        WorkoutRecords.save(db, first)
        WorkoutRecords.save(db, second)

        val changed = ActiveWorkouts.setSetCompletion(db, "s-first-0", true, 3000)

        assertEquals("first", changed)
        assertEquals(1, assertNotNull(ActiveWorkouts.getDetail(db, "first")).exercises.single().sets.count { it.completed })
        assertEquals(0, assertNotNull(ActiveWorkouts.getDetail(db, "second")).exercises.single().sets.count { it.completed })
    }

    @Test
    fun `moving an exercise gives dense positions even when stored positions collide`() = runBlocking<Unit> {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val squat = rule.seededExercise("Barbell Full Squat")
        val workout = ActiveWorkouts.start(db, nowMs = 1000)
        val first = ActiveWorkouts.addExercise(db, workout.id, bench.id, 1001)
        ActiveWorkouts.addExercise(db, workout.id, squat.id, 1002)

        ActiveWorkouts.moveExercise(db, first.id, 1, 1003)

        val detail = assertNotNull(ActiveWorkouts.getDetail(db, workout.id))
        assertEquals(listOf(squat.id, bench.id), detail.exercises.map { it.exerciseId })
        assertEquals(listOf(0, 1), detail.exercises.map { it.position })
    }

    @Test
    fun `finishing writes one snapshot into history`() = runBlocking<Unit> {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = ActiveWorkouts.start(db, name = "Finish me", nowMs = 1000)
        val exercise = ActiveWorkouts.addExercise(db, workout.id, bench.id, 1001)
        val set = ActiveWorkouts.addSet(db, exercise.id, SetType.NORMAL, 1002)
        ActiveWorkouts.updateSetValues(db, set.id, LoggedSetValueUpdate(weight = Opt.Of(100.0), reps = Opt.Of(5)), 1003)
        ActiveWorkouts.setSetCompletion(db, set.id, true, 1004)

        ActiveWorkouts.finish(db, workout.id, 2000)

        assertNull(ActiveWorkouts.getActive(db))
        val row = db.first("SELECT id, name, ended_at FROM workouts WHERE id = ?", workout.id) { Triple(it.text(0), it.text(1), it.text(2)) }
        assertEquals(Triple(workout.id, "Finish me", toIsoString(2000)), row)
        assertEquals("finished", stateKind(workout.id))
    }

    @Test
    fun `finishing stays valid after the source routine is deleted`() = runBlocking<Unit> {
        db.run("INSERT INTO routines (id, name) VALUES ('deleted-routine', 'Deleted Routine')")
        val workout = ActiveWorkouts.start(db, routineId = "deleted-routine", nowMs = 1000)
        db.run("DELETE FROM routines WHERE id = 'deleted-routine'")

        ActiveWorkouts.finish(db, workout.id, 2000)

        assertNull(db.first("SELECT routine_id FROM workouts WHERE id = ?", workout.id) { it.textOrNull(0) })
        assertEquals(1, count("workouts"))
    }

    @Test
    fun `starting while a workout is active returns it`() = runBlocking<Unit> {
        val first = ActiveWorkouts.start(db, name = "First", nowMs = 1000)

        val again = ActiveWorkouts.start(db, name = "Second", nowMs = 2000)

        assertEquals(first.id, again.id)
        assertEquals(1, count("workout_records"))
    }

    @Test
    fun `the earlier of two active workouts becomes current again when the later one is finished`() = runBlocking<Unit> {
        WorkoutRecords.save(db, record("early", startedAtMs = 1000))
        WorkoutRecords.save(db, record("late", startedAtMs = 2000))
        assertEquals("late", ActiveWorkouts.getActive(db)?.id)

        ActiveWorkouts.finish(db, "late", 3000)

        assertEquals("early", ActiveWorkouts.getActive(db)?.id)
        ActiveWorkouts.finish(db, "early", 4000)
        assertNull(ActiveWorkouts.getActive(db))
        assertEquals(2, count("workouts"))
    }

    @Test
    fun `lists every workout in progress with its completed sets, newest first`() = runBlocking<Unit> {
        WorkoutRecords.save(db, record("early", startedAtMs = 1000))
        WorkoutRecords.save(db, record("late", startedAtMs = 2000))
        WorkoutRecords.save(db, record("closed", startedAtMs = 3000))
        ActiveWorkouts.discard(db, "closed", 3001)
        val exerciseId = db.first("SELECT id FROM exercises LIMIT 1") { it.text(0) }!!
        val exercise = ActiveWorkouts.addExercise(db, "early", exerciseId, 4000)
        val done = ActiveWorkouts.addSet(db, exercise.id, nowMs = 4001)
        ActiveWorkouts.addSet(db, exercise.id, nowMs = 4002)
        ActiveWorkouts.setSetCompletion(db, done.id, true, 4003)

        val active = ActiveWorkouts.listActive(db)

        assertEquals(listOf("late" to 0, "early" to 1), active.map { it.id to it.completedSets })
        assertEquals(listOf(2000L, 1000L), active.map { it.startedAtMs })
        assertEquals(record("early", startedAtMs = 1000).lifecycle.stamp.writer, active.last().startedOn)
    }

    @Test
    fun `finishing or discarding an unknown or closed workout fails`() = runBlocking<Unit> {
        val workout = ActiveWorkouts.start(db, nowMs = 1000)
        ActiveWorkouts.discard(db, workout.id, 1001)

        assertEquals("Active workout not found", assertFailsWith<IllegalStateException> { ActiveWorkouts.finish(db, workout.id, 1002) }.message)
        assertEquals("Active workout not found", assertFailsWith<IllegalStateException> { ActiveWorkouts.discard(db, "missing", 1002) }.message)
    }

    @Test
    fun `discarding leaves a closed record without creating history`() = runBlocking<Unit> {
        val workout = ActiveWorkouts.start(db, nowMs = 1000)
        db.run("INSERT INTO active_workout_overlay (workout_id) VALUES (?)", workout.id)

        ActiveWorkouts.discard(db, workout.id, 1001)

        assertNull(ActiveWorkouts.getActive(db))
        assertNull(ActiveWorkouts.getDetail(db, workout.id))
        assertEquals(0, count("workouts"))
        assertEquals("discarded", stateKind(workout.id))
        assertEquals(0, count("active_workout_overlay"))
    }
}
