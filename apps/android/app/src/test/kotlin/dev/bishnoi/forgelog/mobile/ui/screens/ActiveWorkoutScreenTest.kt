package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.bishnoi.forgelog.mobile.ui.components.KEYBOARD_INPUT_BOTTOM_OFFSET
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Port of `ActiveWorkoutScreen.test.tsx`. The RN file mocks the repositories; here every case runs
 * against the real database, so the mocked workout shapes are created through the use cases.
 */
@RunWith(RobolectricTestRunner::class)
class ActiveWorkoutScreenTest : ActiveWorkoutScreenTestBase() {
    private fun longestExerciseName(): String =
        onWorker { app.store.exercises.list().maxBy { it.name.length }.name }

    @Test
    fun `truncates a long exercise name and renders descriptor-driven set fields`() {
        val name = longestExerciseName()
        val workout = fixtures.start("Push Day")
        val exercise = fixtures.addExercise(workout.id, name)
        fixtures.addSet(exercise.id)
        show(workout.id)

        rule.waitForTag("workout-exercise-0-name")
        // RN `numberOfLines={1}` with a tail ellipsis. (Robolectric measures every character as
        // one pixel, so the text never really overflows; the configuration is what is asserted.)
        val input = rule.textLayoutOf("workout-exercise-0-name").layoutInput
        assertEquals(1, input.maxLines)
        assertEquals(androidx.compose.ui.text.style.TextOverflow.Ellipsis, input.overflow)
        assertTrue(!rule.textExists("Weight × reps"))
        val exerciseType = onWorker { app.store.exerciseNamed(name).exerciseType }
        rule.byDescription("Complete set 1 for $name").assertExists()
        if (exerciseType == "weight_reps") {
            rule.byDescription("Workout set 1 weight for $name").assertExists()
            rule.byDescription("Workout set 1 reps for $name").assertExists()
            rule.byTag("workout-set-0-0-weight").assertExists()
            rule.byTag("workout-set-0-0-reps").assertExists()
        }
    }

    @Test
    fun `renders weight and reps fields for a weight-and-reps exercise`() {
        val (workoutId, _) = fixtures.workoutWithSet("Push Day")
        show(workoutId)

        rule.waitForDescription("Complete set 1 for ${fixtures.bench}")
        rule.byDescription("Workout set 1 weight for ${fixtures.bench}").assertExists()
        rule.byDescription("Workout set 1 reps for ${fixtures.bench}").assertExists()
        rule.byTag("workout-set-0-0-weight").assertExists()
        rule.byTag("workout-set-0-0-reps").assertExists()
    }

    @Test
    fun `keeps focused set inputs above the keyboard`() {
        val (workoutId, _) = fixtures.workoutWithSet("Push Day")
        show(workoutId)

        // RN asserts the scroll view's `bottomOffset > 0`. The Compose list resizes with the
        // keyboard (`imePadding`) and each input asks to be revealed with an extra offset.
        rule.waitForTag("workout-keyboard-aware-scroll-view")
        rule.byTag("workout-set-0-0-weight").assertExists()
        assertTrue(KEYBOARD_INPUT_BOTTOM_OFFSET > 0.dp)
    }

    @Test
    fun `does not show a superset tag even when exercises share a superset_group_id`() {
        val workout = fixtures.start("Push Day")
        fixtures.addExercise(workout.id, fixtures.bench)
        fixtures.addExercise(workout.id, fixtures.squat)
        show(workout.id)

        rule.waitForText(fixtures.squat)
        assertTrue(!rule.textExists("Superset", substring = true))
    }

    @Test
    fun `gates repeated reorder presses while persistence is pending`() {
        val workout = fixtures.start("Push Day")
        fixtures.addExercise(workout.id, fixtures.bench)
        fixtures.addExercise(workout.id, fixtures.squat)
        show(workout.id)
        rule.waitForDescription("Move ${fixtures.squat} up")

        // Hold the database so the first move cannot be saved yet.
        val hold = DatabaseHold(app.store)

        rule.byDescription("Move ${fixtures.squat} up").performClick()
        rule.byDescription("Move ${fixtures.squat} up").performClick()

        // Swapped once on screen, even though nothing was saved yet.
        rule.waitFor { rule.exerciseNamesOnScreen() == listOf(fixtures.squat, fixtures.bench) }

        hold.release()
        // Persisted once: a second accepted press would have swapped them back.
        rule.waitFor {
            onWorker { app.store.workouts.getDetail(workout.id) }?.exercises?.map { it.exercise.name } ==
                listOf(fixtures.squat, fixtures.bench)
        }
        assertEquals(listOf(fixtures.squat, fixtures.bench), rule.exerciseNamesOnScreen())
    }

    @Test
    fun `scrolls to a newly picked exercise after appending it to an active workout`() {
        val workout = fixtures.start("Push Day")
        val first = fixtures.addExercise(workout.id, fixtures.bench)
        repeat(8) { fixtures.addSet(first.id) }
        show(workout.id)
        rule.waitForTag("workout-exercise-0-name")
        // The second exercise does not exist yet, and the first fills the window.
        assertTrue(!rule.textExists(fixtures.squat))

        picked = fixtures.exerciseId(fixtures.squat)

        rule.waitForText(fixtures.squat)
        rule.byTag("workout-exercise-1-name").assertIsDisplayed()
        assertEquals(null, picked)
    }

    // Added beyond the RN suite.

    @Test
    fun `adds a picked exercise exactly once even when the screen is recreated`() {
        val (workoutId, _) = fixtures.workoutWithSet("Push Day")
        val restoration = StateRestorationTester(rule)
        restoration.setContent { Host(workoutId, app.services) }
        rule.waitForTag("workout-exercise-0-name")

        picked = fixtures.exerciseId(fixtures.squat)
        rule.waitForText(fixtures.squat)
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForText(fixtures.squat)
        // Give any duplicate add time to show up.
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()

        assertEquals(2, fixtures.detail(workoutId)!!.exercises.size)
        assertEquals(1, rule.onAllNodesWithText(fixtures.squat).fetchSemanticsNodes().size)
    }

    @Test
    fun `shows the elapsed time since the workout started`() {
        val workout = fixtures.start("Timed", nowMs = System.currentTimeMillis() - (3600 + 120 + 5) * 1000L)
        fixtures.addExercise(workout.id, fixtures.bench)
        show(workout.id)

        rule.waitForText("01:02:0", substring = true)
    }

    @Test
    fun `keeps its data when the screen is recreated without a loading state`() {
        val (workoutId, _) = fixtures.workoutWithSet("Push Day")
        val restoration = StateRestorationTester(rule)
        restoration.setContent { Host(workoutId, app.services) }
        rule.waitForTag("workout-set-0-0-weight")

        restoration.emulateSavedInstanceStateRestore()

        rule.byTag("workout-set-0-0-weight").assertExists()
        assertTrue(!rule.textExists("Loading workout..."))
    }

    @Test
    fun `does nothing when finishing without a completed set`() {
        val (workoutId, _) = fixtures.workoutWithSet("Push Day")
        show(workoutId)
        rule.waitForTag("workout-set-0-0-weight")

        rule.byText("Finish").performClick()

        rule.waitForText("No sets completed")
        rule.waitForText("Complete at least one set before finishing.")
        assertEquals(0, rule.onAllNodesWithContentDescription("Finish workout").fetchSemanticsNodes().size)
        assertEquals(null, fixtures.detail(workoutId)!!.endedAt)
    }
}
