package dev.bishnoi.forgelog.mobile.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import dev.bishnoi.forgelog.core.application.WorkoutFinishAction
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The real navigation graph with the real screens. */
@RunWith(RobolectricTestRunner::class)
class ForgeNavHostTest {
    @get:Rule
    val app = AppServicesRule()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun waitForText(text: String) =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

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
        app.services.mailboxSignal.notifyApplied()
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
