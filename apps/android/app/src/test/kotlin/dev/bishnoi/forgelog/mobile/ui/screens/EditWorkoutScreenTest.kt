package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** `EditWorkoutScreen` has no RN test file; these cover its behaviour. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class EditWorkoutScreenTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val app = AppServicesRule()

    private var backCount = 0

    private fun show(workoutId: String) {
        rule.setScreen(app.services) { EditWorkoutScreen(workoutId, onBack = { backCount++ }) }
    }

    private fun nameField() = rule.onNodeWithContentDescription("Workout name")

    private fun waitForName(expected: String) =
        rule.awaitUntil { runCatching { nameField().assertTextEquals(expected) }.isSuccess }

    @Test
    fun `loads the workout name into the field`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        show(workout.id)

        waitForName("Phase Six Push")
        rule.onNodeWithTag("workout-save-button").assertIsEnabled()
    }

    @Test
    fun `saving renames the workout and goes back`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        show(workout.id)
        waitForName("Phase Six Push")

        nameField().performTextReplacement("  Renamed Push  ")
        rule.clickLabel("Save workout")

        rule.awaitUntil { backCount == 1 }
        // Trimmed, like the RN validation result.
        assertEquals("Renamed Push", rule.dbRead { app.store.workouts.getDetail(workout.id) }?.name)
    }

    @Test
    fun `a blank name is rejected with a message and not saved`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        show(workout.id)
        waitForName("Phase Six Push")

        nameField().performTextReplacement("   ")
        rule.waitForText("Workout name is required.")
        rule.clickLabel("Save workout")

        rule.waitForIdle()
        assertEquals(0, backCount)
        assertEquals("Phase Six Push", rule.dbRead { app.store.workouts.getDetail(workout.id) }?.name)
    }

    @Test
    fun `the name is limited to 100 characters`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        show(workout.id)
        waitForName("Phase Six Push")

        nameField().performTextReplacement("x".repeat(120))

        nameField().assertTextEquals("x".repeat(100))
    }

    @Test
    fun `reports a workout that cannot be loaded and disables saving`() {
        show("missing")

        rule.waitForText("Could not load workout.")
        rule.onNodeWithTag("workout-save-button").assertIsNotEnabled()
    }

    @Test
    fun `reports a save failure and stays open`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        show(workout.id)
        waitForName("Phase Six Push")

        // The workout disappears underneath the form (for example deleted from the watch).
        rule.dbRead { app.services.workoutHistory().deleteCompletedWorkout(workout.id) }
        nameField().performTextReplacement("Renamed Push")
        rule.clickLabel("Save workout")

        rule.waitForText("Could not save workout.")
        assertEquals(0, backCount)
        // Saving is possible again.
        rule.onNodeWithTag("workout-save-button").assertIsEnabled()
    }

    @Test
    fun `shows a spinner while the workout loads`() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val workout = runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        rule.setScreen(dev.bishnoi.forgelog.mobile.AppServices { gate.await(); app.store }) {
            EditWorkoutScreen(workout.id, onBack = {})
        }

        rule.waitForLabel("Loading workout")
        rule.onNodeWithTag("workout-save-button").assertIsNotEnabled()
        gate.complete(Unit)
        waitForName("Phase Six Push")
        assertEquals(0, rule.countLabel("Loading workout"))
    }
}
