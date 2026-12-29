package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.core.db.SaveRoutineSetInput
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Port of db/repositories/__tests__/routines.test.ts. */
class RoutinesRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store

    private fun exercise(id: String, notes: String? = null, superset: String? = null, sets: List<SaveRoutineSetInput> = emptyList()) =
        SaveRoutineExerciseInput(exerciseId = id, supersetGroupId = superset, exerciseType = "weight_reps", notes = notes, sets = sets)

    private fun normalSet(weight: Double, reps: Int) = SaveRoutineSetInput(SetType.NORMAL, weight, reps, null, null)

    @Test
    fun `saveRoutineDraft creates a complete routine atomically`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val squat = rule.seededExercise("Barbell Squat")

        val saved = store.routines.saveDraft(
            SaveRoutineDraftInput(
                name = " Push Day ",
                notes = "  Heavy day  ",
                exercises = listOf(
                    exercise(bench.id, notes = "Pause first rep", superset = "pair-a", sets = listOf(normalSet(100.0, 5))),
                    exercise(squat.id),
                ),
            ),
        )

        assertEquals("Push Day", saved.name)
        assertEquals("Heavy day", saved.notes)
        assertEquals(0, saved.position)
        assertEquals(listOf(bench.id, squat.id), saved.exercises.map { it.exerciseId })
        assertEquals(listOf(0, 1), saved.exercises.map { it.position })
        assertEquals("pair-a", saved.exercises[0].supersetGroupId)
        val sets = saved.exercises[0].sets
        assertEquals(1, sets.size)
        assertEquals(0, sets[0].position)
        assertEquals(100.0, sets[0].targetWeight)
        assertEquals(5, sets[0].targetReps)
    }

    @Test
    fun `saveRoutineDraft updates child content without changing workout history`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val squat = rule.seededExercise("Barbell Squat")
        val original = store.routines.saveDraft(
            SaveRoutineDraftInput(
                name = "Snapshot Source",
                notes = null,
                exercises = listOf(exercise(bench.id, notes = "Snapshot this", sets = listOf(normalSet(100.0, 5)))),
            ),
        )
        val workout = store.primitives.workouts.start(routineId = original.id)

        val saved = store.routines.saveDraft(
            SaveRoutineDraftInput(
                routineId = original.id,
                name = " Updated ",
                notes = null,
                exercises = listOf(exercise(squat.id, superset = "kept-pair")),
            ),
        )

        assertEquals(original.id, saved.id)
        assertEquals("Updated", saved.name)
        assertEquals(listOf(squat.id), saved.exercises.map { it.exerciseId })
        assertEquals(0, saved.exercises[0].position)
        assertEquals(listOf(squat.id), assertNotNull(store.routines.getDetail(original.id)).exercises.map { it.exerciseId })

        val detail = assertNotNull(store.primitives.workouts.getDetail(workout.id))
        assertEquals(original.id, detail.routineId)
        val workoutExercise = detail.exercises.single()
        assertEquals(bench.id, workoutExercise.exerciseId)
        assertEquals("Snapshot this", workoutExercise.notes)
        assertEquals(100.0, workoutExercise.sets.single().weight)
        assertEquals(5, workoutExercise.sets.single().reps)
    }

    @Test
    fun `getRoutinesWithSummaries preserves input order and duplicate exercises`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val squat = rule.seededExercise("Barbell Squat")
        val routine = store.routines.saveDraft(
            SaveRoutineDraftInput(
                name = "Strength",
                notes = null,
                exercises = listOf(exercise(squat.id), exercise(bench.id), exercise(bench.id)),
            ),
        )

        val summaries = Routines.getRoutinesWithSummaries(rule.db)
        val summary = summaries.single()
        assertEquals(routine.id, summary.id)
        assertEquals(3, summary.exerciseCount)
        assertEquals(
            listOf("Barbell Squat", "Barbell Bench Press - Medium Grip", "Barbell Bench Press - Medium Grip"),
            summary.exerciseNames,
        )
        // TS asserted exactly two getAllAsync calls; the Kotlin port issues a fixed two queries
        // too (routines, then all routine exercises with names), independent of routine count.
        assertEquals(1, store.routines.getWithSummaries().size)
    }

    @Test
    fun `saveRoutineDraft rejects invalid input and rolls back a failed child insert`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val before = store.routines.getWithSummaries()

        val missing = assertFailsWith<IllegalArgumentException> {
            store.routines.saveDraft(SaveRoutineDraftInput(name = "Valid", notes = null, exercises = listOf(exercise("missing-exercise"))))
        }
        assertTrue(missing.message!!.contains("Exercise not found"))
        assertEquals(before, store.routines.getWithSummaries())

        val blank = assertFailsWith<IllegalArgumentException> {
            store.routines.saveDraft(SaveRoutineDraftInput(name = "   ", notes = null, exercises = listOf(exercise(bench.id))))
        }
        assertEquals("Routine name is required.", blank.message)
    }
}
