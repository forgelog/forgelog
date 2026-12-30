package dev.bishnoi.forgelog.mobile.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import dev.bishnoi.forgelog.core.application.WorkoutFinishAction
import dev.bishnoi.forgelog.core.sync.PhoneWorkoutStore
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.screens.seedRoutineWithBench
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import dev.bishnoi.forgelog.sync.NewExercise
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.finish
import dev.bishnoi.forgelog.sync.setSetCompleted
import dev.bishnoi.forgelog.sync.startWorkout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val QUESTION = "Which workout do you want to keep?"

/** The real navigation graph with the real screens. */
@RunWith(RobolectricTestRunner::class)
class ForgeNavHostTest {
    @get:Rule
    val app = AppServicesRule()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun waitForText(text: String) =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun showApp() {
        rule.setContent {
            CompositionLocalProvider(LocalAppServices provides app.services) {
                ForgeTheme(FakeThemeStore) { ForgeNavHost() }
            }
        }
    }

    /** Push Day open on the phone, then Leg Day arrives from the watch. Returns Push Day's id. */
    private fun openPushDayThenReceiveLegDay(): String {
        val pushDay = runBlocking { app.store.runInTransaction { it.activeWorkouts.start(name = "Push Day", nowMs = 1_000) } }
        showApp()
        waitForText("Resume Workout")
        rule.onNodeWithText("Resume Workout").performClick()
        waitForText("Finish")

        val bench = NewExercise(
            id = "e1",
            exerciseId = "Barbell_Bench_Press_-_Medium_Grip",
            exerciseName = "Barbell Bench Press - Medium Grip",
            exerciseType = "weight_reps",
            sets = listOf(NewSet("s1", weight = 60.0, reps = 5)),
        )
        val legDay = startWorkout("watch-w", 2_000, Writer.WATCH, "Leg Day", exercises = listOf(bench))
        runBlocking { PhoneWorkoutStore(app.store).mergePeer(legDay.setSetCompleted(3_000, Writer.WATCH, "s1", true)) }
        app.services.syncSignal.notifyApplied()
        waitForText(QUESTION)
        return pushDay.id
    }

    private fun waitForNoQuestion() =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(QUESTION).fetchSemanticsNodes().isEmpty() }

    private fun activeIds() = runBlocking { app.store.workouts.listActive().map { it.id } }

    @Test
    fun `keeping the phone's workout deletes the watch's and stays on it`() {
        val pushDay = openPushDayThenReceiveLegDay()
        rule.onNode(hasText("Phone: Push Day", substring = true) and hasText("0 sets done", substring = true)).assertExists()
        rule.onNode(hasText("Watch: Leg Day", substring = true) and hasText("1 set done", substring = true)).assertExists()

        rule.onNodeWithText("Keep phone").performClick()

        rule.waitUntil(10_000) { activeIds() == listOf(pushDay) }
        waitForNoQuestion()
        waitForText("Push Day")
        rule.onNodeWithText("Finish").assertExists()
    }

    @Test
    fun `keeping the watch's workout deletes the phone's and opens it`() {
        openPushDayThenReceiveLegDay()

        rule.onNodeWithText("Keep watch").performClick()

        rule.waitUntil(10_000) { activeIds() == listOf("watch-w") }
        waitForText("Leg Day")
        waitForNoQuestion()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Push Day").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Finish").assertExists()
    }

    @Test
    fun `an open start-routine popup closes when its workout is deleted`() {
        runBlocking {
            app.store.seedRoutineWithBench("Pull Day")
            app.store.runInTransaction { it.activeWorkouts.start(name = "Push Day", nowMs = 2_000) }
        }
        showApp()
        waitForText("Pull Day")
        rule.onNodeWithContentDescription("Start routine Pull Day").performClick()
        waitForText("Workout in progress")

        // Started before Push Day, so Push Day stays the one the phone would resume.
        runBlocking { PhoneWorkoutStore(app.store).mergePeer(startWorkout("watch-w", 1_000, Writer.WATCH, "Leg Day")) }
        app.services.syncSignal.notifyApplied()
        waitForText(QUESTION)
        rule.onNodeWithText("Keep watch").performClick()

        rule.waitUntil(10_000) { activeIds() == listOf("watch-w") }
        waitForNoQuestion()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Workout in progress").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Resume Workout").assertExists()
    }

    @Test
    fun `the question goes away when the watch finishes its workout first`() {
        val pushDay = openPushDayThenReceiveLegDay()

        runBlocking {
            PhoneWorkoutStore(app.store).mergePeer(startWorkout("watch-w", 2_000, Writer.WATCH, "Leg Day").finish(4_000, Writer.WATCH))
        }
        app.services.syncSignal.notifyApplied()

        waitForNoQuestion()
        assertEquals(listOf(pushDay), activeIds())
    }

    @Test
    fun `asks when the app is opened with two workouts in progress`() {
        runBlocking {
            val store = PhoneWorkoutStore(app.store)
            store.mergePeer(startWorkout("w1", 1_000, Writer.WATCH, "First"))
            store.mergePeer(startWorkout("w2", 2_000, Writer.WATCH, "Second"))
        }
        showApp()
        waitForText(QUESTION)

        // Both from one device, so the choice is by age.
        rule.onNodeWithText("Keep older").performClick()

        rule.waitUntil(10_000) { activeIds() == listOf("w1") }
        waitForText("Resume Workout")
    }

    @Test
    fun `leaves the workout when the watch finished it while the app was in the background`() {
        rule.setContent {
            CompositionLocalProvider(LocalAppServices provides app.services) {
                ForgeTheme(FakeThemeStore) { ForgeNavHost() }
            }
        }
        waitForText("Start Empty Workout")
        rule.onNodeWithText("Start Empty Workout").performClick()
        waitForText("Finish")

        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        runBlocking {
            val id = app.store.workouts.getActive()!!.id
            app.services.activeWorkout().finishWorkoutWithRoutineAction(id, WorkoutFinishAction.FinishOnly)
        }
        app.services.syncSignal.notifyApplied()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        Thread.sleep(300) // the screen looks the active workout up on the database thread
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        waitForText("Start Empty Workout")
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("workout-keyboard-aware-scroll-view").fetchSemanticsNodes().isEmpty()
        }
    }
}
