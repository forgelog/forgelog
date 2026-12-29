package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextReplacement
import dev.bishnoi.forgelog.core.domain.currentWeekDays
import dev.bishnoi.forgelog.core.domain.monthLabel
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Port of `HistoryScreen.test.tsx`. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class HistoryScreenTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val app = AppServicesRule()

    private sealed interface Route {
        data object History : Route
        data class Detail(val id: String) : Route
        data class Edit(val id: String) : Route
    }

    private val routineSources = mutableListOf<String>()
    private var showHistory by mutableStateOf(true)

    /** The History -> WorkoutDetail / EditWorkout part of the root stack, without the navigation library. */
    @Composable
    private fun HistoryFlow() {
        var route by remember { mutableStateOf<Route>(Route.History) }
        when (val current = route) {
            Route.History -> if (showHistory) {
                HistoryScreen(
                    onCreateRoutineFromWorkout = { routineSources += it },
                    onEditWorkout = { route = Route.Edit(it) },
                    onOpenWorkoutDetail = { route = Route.Detail(it) },
                )
            }
            is Route.Detail -> WorkoutDetailScreen(current.id, onBack = { route = Route.History })
            is Route.Edit -> EditWorkoutScreen(current.id, onBack = { route = Route.History })
        }
    }

    private fun julyMonthHeader() = monthLabel(LocalDate.of(2026, 7, 11)).uppercase()

    private fun openSheetFor(name: String) {
        rule.waitForLabel("Workout options $name")
        rule.clickLabel("Workout options $name")
        rule.waitForTag("workout-actions-sheet")
    }

    @Test
    fun `shows the current week and empty state`() {
        val todayDates = currentWeekDays(LocalDate.now()).map { it.dayOfMonth.toString() }
        rule.setScreen(app.services) { HistoryFlow() }

        rule.waitForText("No finished workouts yet.")
        for (day in todayDates) assertTrue("day $day", rule.countText(day) > 0)
    }

    @Test
    fun `groups finished workouts by month and opens workout detail`() {
        runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        rule.setScreen(app.services) { HistoryFlow() }

        rule.waitForText(julyMonthHeader())
        rule.clickLabel("Open workout Phase Six Push")

        rule.waitForText("100 kg × 5 reps")
        assertEquals(1, rule.countText("Done"))
    }

    @Test
    fun `saves a historical workout as an editable routine draft`() {
        val workout = runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        rule.setScreen(app.services) { HistoryFlow() }

        openSheetFor("Phase Six Push")
        rule.clickLabel("Save as routine from Phase Six Push")

        // The routine editor is another screen's port; here the hand-off is the contract.
        rule.awaitUntil { routineSources.isNotEmpty() }
        assertEquals(listOf(workout.id), routineSources)
        rule.waitForNoLabel("Save as routine from Phase Six Push")
    }

    @Test
    fun `edits a historical workout name from the workout options sheet`() {
        runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        rule.setScreen(app.services) { HistoryFlow() }

        openSheetFor("Phase Six Push")
        rule.clickLabel("Edit workout Phase Six Push")

        rule.awaitUntil {
            runCatching { rule.onNodeWithContentDescription("Workout name").assertTextEquals("Phase Six Push") }.isSuccess
        }
        rule.onNodeWithContentDescription("Workout name").performTextReplacement("Renamed Push")
        rule.clickLabel("Save workout")

        rule.waitForLabel("Open workout Renamed Push")
        assertEquals(0, rule.countLabel("Open workout Phase Six Push"))
    }

    @Test
    fun `closes the workout edit screen without saving or showing a discard alert`() {
        runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        rule.setScreen(app.services) { HistoryFlow() }

        openSheetFor("Phase Six Push")
        rule.clickLabel("Edit workout Phase Six Push")
        rule.awaitUntil {
            runCatching { rule.onNodeWithContentDescription("Workout name").assertTextEquals("Phase Six Push") }.isSuccess
        }
        rule.onNodeWithContentDescription("Workout name").performTextReplacement("Unsaved Push")
        rule.clickLabel("Close")

        rule.waitForLabel("Open workout Phase Six Push")
        assertEquals(0, rule.countLabel("Open workout Unsaved Push"))
        // No alert dialog: its only button would be "OK".
        assertEquals(0, rule.countText("OK"))
    }

    @Test
    fun `reports a repository load failure`() {
        rule.setScreen(failingServices()) { HistoryFlow() }

        rule.waitForText("Could not load workout history.")
    }

    // Added beyond the RN suite.

    @Test
    fun `shows the date and duration of each workout`() {
        runBlocking {
            app.store.finishedBenchWorkout(
                "Phase Six Push",
                startedAt = LocalDate.of(2026, 7, 11).atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant(),
            )
        }
        rule.setScreen(app.services) { HistoryFlow() }

        rule.waitForText("Sat, Jul 11 · 1h 5m")
    }

    @Test
    fun `keeps the loaded list when the tab is shown again, with no loading flash`() {
        runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        rule.setScreen(app.services) { HistoryFlow() }
        rule.waitForLabel("Open workout Phase Six Push")

        rule.runOnIdle { showHistory = false }
        rule.waitForNoLabel("Open workout Phase Six Push")
        rule.runOnIdle { showHistory = true }
        rule.waitForIdle()

        assertEquals(1, rule.countLabel("Open workout Phase Six Push"))
        assertEquals(0, rule.countText("Loading history..."))
    }

    @Test
    fun `cancel closes the workout options sheet`() {
        runBlocking { app.store.finishedBenchWorkout("Phase Six Push") }
        rule.setScreen(app.services) { HistoryFlow() }

        openSheetFor("Phase Six Push")
        rule.clickLabel("Cancel workout options")

        rule.awaitUntil { rule.countLabel("Cancel workout options") == 0 }
        assertEquals(emptyList<String>(), routineSources)
    }

    @Test
    fun `lists hundreds of workouts newest first, grouped by month`() {
        runBlocking {
            val start = Instant.parse("2025-01-05T09:00:00.000Z")
            repeat(240) { i -> app.store.finishedBenchWorkout("Workout $i", startedAt = start.plusSeconds(i * 86_400L * 2)) }
        }
        rule.setScreen(app.services) { HistoryFlow() }

        rule.waitForLabel("Open workout Workout 239")
        // Lazy list: the oldest rows are not composed until scrolled to.
        assertEquals(0, rule.countLabel("Open workout Workout 0"))
    }
}
