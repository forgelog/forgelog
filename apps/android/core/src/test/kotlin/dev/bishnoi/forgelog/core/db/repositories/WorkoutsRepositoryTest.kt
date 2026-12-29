package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.core.db.SaveRoutineSetInput
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.SourceRef
import dev.bishnoi.forgelog.core.support.StoreRule
import dev.bishnoi.forgelog.core.util.toIsoString
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Port of db/repositories/__tests__/workouts.test.ts. */
class WorkoutsRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store
    private val workouts get() = store.primitives.workouts

    private suspend fun setCompletedAt(setId: String, completedAt: String) =
        rule.db.run("UPDATE logged_sets SET completed_at = ? WHERE id = ?", completedAt, setId)

    private fun iso(instant: Instant) = toIsoString(instant.toEpochMilli())

    @Test
    fun `hasCompletedSet is false for a workout with no exercises`() {
        assertFalse(Workouts.hasCompletedSet(emptyList()))
    }

    @Test
    fun `hasCompletedSet is false when no set is completed`() {
        assertFalse(Workouts.hasCompletedSet(listOf(listOf(false, false), emptyList())))
    }

    @Test
    fun `hasCompletedSet is true when at least one set is completed`() {
        assertTrue(Workouts.hasCompletedSet(listOf(listOf(false), listOf(false, true))))
    }

    @Test
    fun `moves workout exercises within their workout and ignores boundary moves`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val squat = rule.seededExercise("Barbell Squat")
        val workout = workouts.start(name = "Reorder Test")
        val first = workouts.addExercise(workout.id, bench.id)
        val second = workouts.addExercise(workout.id, squat.id)

        workouts.moveExercise(second.id, -1)
        val moved = assertNotNull(workouts.getDetail(workout.id)).exercises
        assertEquals(listOf(second.id to 0, first.id to 1), moved.map { it.id to it.position })

        workouts.moveExercise(second.id, -1)
        assertEquals(listOf(second.id, first.id), assertNotNull(workouts.getDetail(workout.id)).exercises.map { it.id })
    }

    @Test
    fun `starts from routines and reports detail, history, and previous sets`() = runBlocking {
        val today = Instant.now().truncatedTo(ChronoUnit.MILLIS)
        val yesterday = today.minus(1, ChronoUnit.DAYS)
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val routine = store.routines.saveDraft(
            SaveRoutineDraftInput(
                name = "Strength A",
                notes = null,
                exercises = listOf(
                    SaveRoutineExerciseInput(
                        exerciseId = bench.id,
                        exerciseType = "weight_reps",
                        notes = "Snapshot this",
                        sets = listOf(SaveRoutineSetInput(SetType.NORMAL, 100.0, 5, null, null)),
                    ),
                ),
            ),
        )

        val firstWorkout = workouts.start(routineId = routine.id)
        val firstDetail = assertNotNull(workouts.getDetail(firstWorkout.id))
        val firstSet = firstDetail.exercises[0].sets[0]
        assertEquals(firstWorkout.id, firstDetail.id)
        assertEquals(routine.id, firstDetail.routineId)
        assertEquals("Strength A", firstDetail.name)
        val exercise = firstDetail.exercises.single()
        assertEquals(bench.id, exercise.exerciseId)
        assertEquals("weight_reps", exercise.exerciseType)
        assertEquals(SourceRef.Id(routine.exercises[0].id), exercise.sourceRoutineExercise)
        assertEquals("Snapshot this", exercise.notes)
        val set = exercise.sets.single()
        assertEquals(100.0, set.weight)
        assertEquals(5, set.reps)
        assertFalse(set.completed)
        assertEquals(SourceRef.Id(routine.exercises[0].sets[0].id), set.sourceRoutineSet)

        workouts.updateSetValues(firstSet.id, LoggedSetValueUpdate(weight = Opt.Of(100.0), reps = Opt.Of(5)))
        workouts.setSetCompletion(firstSet.id, true)
        workouts.finish(firstWorkout.id)
        rule.setWorkoutTimestamps(firstWorkout.id, iso(yesterday), iso(yesterday.plus(1, ChronoUnit.HOURS)))
        setCompletedAt(firstSet.id, iso(yesterday.plus(15, ChronoUnit.MINUTES)))

        val secondWorkout = workouts.start(name = "Follow-up")
        val secondWorkoutExercise = workouts.addExercise(secondWorkout.id, bench.id)
        val secondSet = workouts.addSet(secondWorkoutExercise.id)
        workouts.updateSetValues(secondSet.id, LoggedSetValueUpdate(weight = Opt.Of(80.0), reps = Opt.Of(3)))
        workouts.setSetCompletion(secondSet.id, true)
        workouts.finish(secondWorkout.id)
        rule.setWorkoutTimestamps(secondWorkout.id, iso(today), iso(today.plus(1, ChronoUnit.HOURS)))
        setCompletedAt(secondSet.id, iso(today.plus(15, ChronoUnit.MINUTES)))

        val previous = workouts.getPreviousExerciseSets(bench.id, secondWorkout.id)
        assertEquals(listOf(firstSet.id), previous.map { it.id })
        assertEquals(100.0, previous[0].weight)
        assertEquals(5, previous[0].reps)
        assertTrue(previous[0].completed)
        val history = workouts.listExerciseHistory(bench.id)
        assertEquals(listOf(secondWorkout.id, firstWorkout.id), history.map { it.workoutId })
        val sets = history[0].sets
        assertEquals(listOf(secondSet.id), sets.map { it.id })
        assertEquals(80.0, sets[0].weight)
        assertEquals(3, sets[0].reps)
        assertTrue(sets[0].completed)
    }

    @Test
    fun `lists complete exercise history without an implicit limit`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        for (index in 0 until 21) {
            val workout = workouts.start(name = "Workout ${index + 1}")
            workouts.addExercise(workout.id, bench.id)
            workouts.finish(workout.id)
        }
        assertEquals(21, workouts.listExerciseHistory(bench.id).size)
    }

    @Test
    fun `completion changes preserve an existing timestamp until the set is uncompleted`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = workouts.start(name = "Timestamp test")
        val workoutExercise = workouts.addExercise(workout.id, bench.id)
        val set = workouts.addSet(workoutExercise.id)
        val originalCompletedAt = "2026-01-01T10:00:00.000Z"
        suspend fun state() = rule.db.first("SELECT completed, completed_at FROM logged_sets WHERE id = ?", set.id) { it.int(0) to it.textOrNull(1) }

        workouts.setSetCompletion(set.id, true)
        rule.db.run("UPDATE logged_sets SET completed_at = ? WHERE id = ?", originalCompletedAt, set.id)
        workouts.setSetCompletion(set.id, true)
        assertEquals(1 to originalCompletedAt, state())

        workouts.setSetCompletion(set.id, false)
        assertEquals(0 to null, state())

        workouts.setSetCompletion(set.id, true)
        val recompleted = assertNotNull(state())
        assertEquals(1, recompleted.first)
        assertNotNull(recompleted.second)
        assertNotEquals(originalCompletedAt, recompleted.second)
    }
}
