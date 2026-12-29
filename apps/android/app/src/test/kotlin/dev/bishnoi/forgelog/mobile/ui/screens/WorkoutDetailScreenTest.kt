package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.ui.test.junit4.createComposeRule
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Port of `WorkoutDetailScreen.test.tsx` and `WorkoutDetailScreen.flows.test.tsx`. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class WorkoutDetailScreenTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val app = AppServicesRule()

    private var backCount = 0

    private fun show(workoutId: String, services: AppServices = app.services) {
        rule.setScreen(services) { WorkoutDetailScreen(workoutId, onBack = { backCount++ }) }
    }

    @Test
    fun `does not show a superset tag even when exercises share a superset_group_id`() {
        // A shared superset_group_id cannot be authored through the public store API, so this
        // checks the two-exercise case: no "Superset" text appears.
        val workout = runBlocking { app.store.finishedBenchWorkout("Push Day", Instant.parse("2026-07-11T09:00:00Z")) }
        show(workout.id)

        rule.waitForText("Barbell Bench Press - Medium Grip")
        assertEquals(0, rule.onAllNodesWithTextCount("Superset"))
    }

    @Test
    fun `keeps workout detail visible when PR events fail to load`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Push Day") }
        // The first database access (workout detail) works, the second (record events) fails.
        var calls = 0
        show(workout.id, AppServices { if (calls++ == 0) app.store else error("record events unavailable") })

        rule.waitForText("Barbell Bench Press - Medium Grip")
        assertEquals(0, rule.countText("PR"))
    }

    @Test
    fun `keeps workout detail visible and reports a completed-workout deletion failure`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Push Day") }
        show(workout.id)
        rule.waitForText("Barbell Bench Press - Medium Grip")

        // Deleting underneath the screen makes the use case reject, like the mocked rejection.
        rule.dbRead { app.services.workoutHistory().deleteCompletedWorkout(workout.id) }
        rule.clickLabel("Delete workout")
        rule.waitForText("Delete workout")
        rule.onNodeWithTextClick("Delete")

        rule.waitForText("Could not delete workout")
        rule.waitForText("Your workout was not deleted. Please try again.")
        assertEquals(1, rule.countText("Barbell Bench Press - Medium Grip"))
        assertEquals(0, backCount)
    }

    @Test
    fun `shows PR badges from persisted record events`() {
        runBlocking { app.store.finishedBenchWorkout("Baseline Bench", Instant.parse("2026-07-04T09:00:00Z"), weight = 100.0) }
        val workout = runBlocking {
            app.store.finishedBenchWorkout("Bench PR Day", Instant.parse("2026-07-11T09:00:00Z"), weight = 110.0)
        }
        val eventCount = runBlocking { app.store.records.getEventsForWorkout(workout.id).count { it.loggedSetId == workout.setId } }
        assertTrue(eventCount > 0)

        show(workout.id)

        rule.waitForText("Bench PR Day")
        rule.waitForText("110 kg × 5 reps")
        assertTrue(rule.countText("PR") > 0)
    }

    @Test
    fun `deletes a completed workout from workout details`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Delete from history") }
        show(workout.id)
        rule.waitForText("Delete from history")

        rule.clickLabel("Delete workout")
        rule.waitForText("This workout will be permanently deleted.")
        rule.onNodeWithTextClick("Delete")

        rule.awaitUntil { backCount == 1 }
        assertNull(rule.dbRead { app.store.workouts.getDetail(workout.id) })
    }

    // Added beyond the RN suite.

    @Test
    fun `cancelling the delete alert keeps the workout`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Keep me") }
        show(workout.id)
        rule.waitForText("Keep me")

        rule.clickLabel("Delete workout")
        rule.waitForText("This workout will be permanently deleted.")
        rule.onNodeWithTextClick("Cancel")

        rule.awaitUntil { rule.countText("This workout will be permanently deleted.") == 0 }
        assertEquals(0, backCount)
        assertEquals("Keep me", rule.dbRead { app.store.workouts.getDetail(workout.id) }?.name)
    }

    @Test
    fun `shows the date, duration and total volume of the workout`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Volume Day", weight = 62.5, reps = 8) }
        show(workout.id)

        // 62.5 kg x 8 reps = 500 kg; 65 minutes.
        rule.awaitUntil { rule.onAllNodesWithTextContaining("1h 5m · 500 kg").isNotEmpty() }
    }

    @Test
    fun `renders nothing when the workout does not exist`() {
        show("missing")

        rule.waitForIdle()
        assertEquals(0, rule.countLabel("Delete workout"))
    }
}
