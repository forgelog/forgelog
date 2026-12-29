package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.platform.testTag
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.navigation.ActiveWorkoutRoute
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseDetailRoute
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryMode
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryReturn
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryRoute
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Serializable
data object TestHomeRoute

private const val PICKED_EXERCISE_KEY = "pickedExerciseId"

/**
 * Cases from `ActiveWorkoutScreen.flows.test.tsx` that need a real navigation stack, plus the
 * view-model lifetime checks. The graph wires the screens exactly like `ForgeNavHost`, with a
 * plain home screen in place of the tabs.
 */
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
@RunWith(RobolectricTestRunner::class)
class ActiveWorkoutNavigationTest {
    @get:Rule val app = AppServicesRule(SteppingClock())
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val fixtures by lazy { WorkoutFixtures(app) }
    private lateinit var nav: NavHostController
    private var poppedToTop = 0

    private fun show(workoutId: String) {
        rule.setContent {
            ScreenHost(app.services) {
                nav = rememberNavController()
                TestGraph(nav, workoutId)
            }
        }
        rule.waitForText("Test Home")
        rule.byText("Open workout").performClick()
        rule.waitForTag("screen-active-workout-ready")
    }

    @Composable
    private fun TestGraph(navController: NavHostController, workoutId: String) {
        NavHost(navController, startDestination = TestHomeRoute) {
            composable<TestHomeRoute> {
                Column {
                    BasicText("Test Home")
                    BasicText("Open workout", Modifier.clickable { navController.navigate(ActiveWorkoutRoute(workoutId)) })
                }
            }
            composable<ExerciseLibraryRoute> { entry ->
                val route = entry.toRoute<ExerciseLibraryRoute>()
                ExerciseLibraryScreen(
                    mode = route.mode,
                    returnTo = route.returnTo,
                    onBack = { navController.popBackStack() },
                    onPickExercise = { id ->
                        navController.previousBackStackEntry?.savedStateHandle?.set(PICKED_EXERCISE_KEY, id)
                        navController.popBackStack()
                    },
                    onOpenExerciseDetail = { navController.navigate(ExerciseDetailRoute(it)) },
                )
            }
            composable<ExerciseDetailRoute> { entry ->
                ExerciseDetailScreen(entry.toRoute<ExerciseDetailRoute>().exerciseId, onBack = { navController.popBackStack() })
            }
            composable<ActiveWorkoutRoute> { entry ->
                val route = entry.toRoute<ActiveWorkoutRoute>()
                val picked by entry.savedStateHandle.getStateFlow<String?>(PICKED_EXERCISE_KEY, route.pickedExerciseId).collectAsState()
                androidx.compose.foundation.layout.Box(Modifier.testTag("screen-active-workout-ready")) {
                    ActiveWorkoutScreen(
                        workoutId = route.workoutId,
                        pickedExerciseId = picked,
                        onBack = { navController.popBackStack() },
                        onPopToTop = { poppedToTop++; navController.popBackStack(TestHomeRoute, inclusive = false) },
                        onPickExercise = {
                            navController.navigate(ExerciseLibraryRoute(ExerciseLibraryMode.Pick, ExerciseLibraryReturn.ActiveWorkout))
                        },
                        onOpenExerciseDetail = { navController.navigate(ExerciseDetailRoute(it)) },
                        onPickedExerciseConsumed = { entry.savedStateHandle[PICKED_EXERCISE_KEY] = null },
                    )
                }
            }
        }
    }


    @Test
    fun `navigates home when a peer mailbox makes the workout terminal`() {
        val workout = fixtures.start("Finished on Watch")
        show(workout.id)
        rule.waitForText("Finished on Watch")

        fixtures.finish(workout.id)
        app.services.mailboxSignal.notifyApplied()

        rule.waitForText("Test Home")
    }

    @Test
    fun `does not pop a child screen when a peer mailbox makes the workout terminal`() {
        val workout = fixtures.start("Finished while picking")
        show(workout.id)
        rule.waitForText("Finished while picking")
        rule.byText("Add Exercise").performClick()
        rule.waitForText("Add exercise")

        fixtures.finish(workout.id)
        app.services.mailboxSignal.notifyApplied()
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()

        rule.byText("Add exercise").assertExists()
        rule.byDescription("Close").performClick()
        rule.waitForText("Test Home")
    }

    @Test
    fun `adds a picked exercise exactly once`() {
        val workout = fixtures.start("Pick One")
        show(workout.id)
        rule.waitForText("Pick One")

        rule.byText("Add Exercise").performClick()
        rule.waitForDescription("Search exercises")
        rule.byTag("exercise-search-input").performTextInput("Barbell Squat")
        rule.waitForDescription("Select Barbell Squat")
        rule.byDescription("Select Barbell Squat").performClick()

        rule.waitForText("Barbell Squat")
        rule.waitFor { fixtures.detail(workout.id)!!.exercises.size == 1 }
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()
        assertEquals(1, fixtures.detail(workout.id)!!.exercises.size)
        assertEquals(listOf("Barbell Squat"), rule.exerciseNamesOnScreen())
    }

    @Test
    fun `coming back from an exercise page shows the workout again without a loading state`() {
        val workout = fixtures.start("Look Around")
        fixtures.addExercise(workout.id, fixtures.bench)
        show(workout.id)
        rule.waitForDescription("View ${fixtures.bench} details")

        rule.byDescription("View ${fixtures.bench} details").performClick()
        rule.waitForText("MUSCLES WORKED")
        rule.byDescription("Back").performClick()

        rule.waitForText(fixtures.bench)
        assertTrue(!rule.textExists("Loading workout..."))
        rule.byText("Look Around").assertExists()
    }

    @Test
    fun `an edit typed just before leaving the screen is still saved`() {
        val (workoutId, _) = fixtures.workoutWithSet("Leaving")
        show(workoutId)
        rule.waitForTag("workout-set-0-0-weight")
        val hold = DatabaseHold(app.store)

        rule.byTag("workout-set-0-0-weight").performClick()
        rule.byTag("workout-set-0-0-weight").performTextReplacement("72.5")
        rule.byDescription("Close").performClick()
        rule.waitForText("Test Home")
        // The screen and its view model are gone; the save is still queued behind the database.
        hold.release()

        rule.waitFor { onWorker { app.store.workouts.getDetail(workoutId) }!!.exercises[0].sets[0].weight == 72.5 }
    }
}
