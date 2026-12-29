package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Port of `ExerciseDetailScreen.test.tsx`, against the real database. */
@RunWith(RobolectricTestRunner::class)
class ExerciseDetailScreenTest {
    @get:Rule val app = AppServicesRule(SteppingClock())
    @get:Rule val rule = createComposeRule()

    private fun show(exerciseId: String, services: AppServices = app.services) {
        rule.setContent { ScreenHost(services) { ExerciseDetailScreen(exerciseId = exerciseId, onBack = {}) } }
    }

    /** A baseline bench workout (100 x 5) followed by 'name' with a 110 x 5 personal record. */
    private suspend fun createFinishedBenchWorkout(name: String = "Bench PR Day"): String {
        val bench = app.store.exerciseNamed("Barbell Bench Press - Medium Grip")
        suspend fun finished(workoutName: String, weight: Double) {
            app.store.runInTransaction { tx ->
                val workout = tx.workouts.start(name = workoutName)
                val workoutExercise = tx.workouts.addExercise(workout.id, bench.id)
                val set = tx.workouts.addSet(workoutExercise.id)
                tx.workouts.updateSetValues(set.id, LoggedSetValueUpdate(weight = Opt.Of(weight), reps = Opt.Of(5)))
                tx.workouts.setSetCompletion(set.id, true)
                tx.workouts.finish(workout.id)
            }
        }
        finished("Baseline Bench", 100.0)
        finished(name, 110.0)
        app.store.runInTransaction { tx -> tx.records.replaceCurrentForExercise(bench.id) }
        return bench.id
    }

    @Test
    fun `shows exercise about details`() {
        val bench = onWorker { app.store.exerciseNamed("Barbell Bench Press - Medium Grip") }
        show(bench.id)

        rule.waitForText("MUSCLES WORKED")
        rule.byText("Primary").assertExists()
        rule.byText("Equipment").assertExists()
        rule.byDescription("About tab").assertIsSelected()
    }

    @Test
    fun `shows logged history with PR badges`() {
        val benchId = onWorker { createFinishedBenchWorkout("Bench PR Day") }
        val records = onWorker { app.store.records.getForExercise(benchId) }
        assertEquals(110.0, records.first { it.recordType.wire == "max_weight" }.value, 0.0)

        show(benchId)

        rule.waitForText("MUSCLES WORKED")
        rule.byDescription("History tab").performClick()
        rule.waitForText("Bench PR Day")
        rule.byText("110 kg × 5 reps").assertExists()
        assertTrue(rule.onAllNodesWithText("PR", substring = true).fetchSemanticsNodes().isNotEmpty())
        // Newest workout first.
        rule.byText("Baseline Bench").assertExists()
    }

    @Test
    fun `shows empty history for an exercise with no history entries`() {
        val squat = onWorker { app.store.exerciseNamed("Barbell Squat") }
        show(squat.id)

        rule.waitForText("MUSCLES WORKED")
        rule.byDescription("History tab").performClick()
        rule.waitForText("No exercise history yet.")
    }

    @Test
    fun `keeps the about tab available when history loading fails`() {
        val bench = onWorker { app.store.exerciseNamed("Barbell Bench Press - Medium Grip") }
        // The screen asks for the store once for the exercise and once for the history, in that
        // order; only the second request fails.
        val calls = AtomicInt()
        val services = AppServices { if (calls.next() == 0) app.store else error("history unavailable") }
        show(bench.id, services)

        rule.waitForText("MUSCLES WORKED")
        rule.byDescription("History tab").performClick()
        rule.waitForText("Could not load exercise history.")
        rule.byDescription("About tab").performClick()
        rule.waitForText("MUSCLES WORKED")
    }

    @Test
    fun `shows a missing-exercise state`() {
        show("missing-exercise")

        rule.waitForText("Exercise not found.")
    }

    // Added beyond the RN suite.

    @Test
    fun `shows a load error when the exercise cannot be read`() {
        show("any", AppServices { error("database unavailable") })

        rule.waitForText("Could not load exercise.")
    }

    @Test
    fun `keeps the selected tab and loaded data when the screen is recreated`() {
        val benchId = onWorker { createFinishedBenchWorkout("Bench PR Day") }
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        restoration.setContent { ScreenHost(app.services) { ExerciseDetailScreen(exerciseId = benchId, onBack = {}) } }
        rule.waitForText("MUSCLES WORKED")
        rule.byDescription("History tab").performClick()
        rule.waitForText("Bench PR Day")

        restoration.emulateSavedInstanceStateRestore()

        // The view model survives, so there is no "Loading exercise..." flash and the tab stays.
        rule.byText("Bench PR Day").assertExists()
        rule.byDescription("History tab").assertIsSelected()
        assertTrue(!rule.textExists("Loading exercise..."))
    }
}

private class AtomicInt {
    private val value = AtomicInteger()

    fun next(): Int = value.getAndIncrement()
}
