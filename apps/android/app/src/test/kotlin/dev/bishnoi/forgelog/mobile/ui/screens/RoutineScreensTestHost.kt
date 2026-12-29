package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.core.db.SaveRoutineSetInput
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.navigation.ActiveWorkoutRoute
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseDetailRoute
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryRoute
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryMode
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryReturn
import dev.bishnoi.forgelog.mobile.ui.navigation.MainTabsRoute
import dev.bishnoi.forgelog.mobile.ui.navigation.RoutineDetailRoute
import dev.bishnoi.forgelog.mobile.ui.navigation.RoutineEditorRoute
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import org.robolectric.shadows.ShadowLooper

internal const val BENCH_ID = "Barbell_Bench_Press_-_Medium_Grip"
internal const val BENCH_NAME = "Barbell Bench Press - Medium Grip"
internal const val SQUAT_ID = "Barbell_Full_Squat"
internal const val SQUAT_NAME = "Barbell Full Squat"
internal const val ROW_ID = "Bent_Over_Barbell_Row"
internal const val ROW_NAME = "Bent Over Barbell Row"

private const val PICKED_EXERCISE_KEY = "pickedExerciseId"

/** The exercises the stand-in exercise library offers. */
private val libraryChoices = listOf(BENCH_ID to BENCH_NAME, SQUAT_ID to SQUAT_NAME, ROW_ID to ROW_NAME)

/**
 * Navigation graph for flow tests: the real Home, RoutineDetail and RoutineEditor screens wired
 * as in `ForgeNavHost`, with stand-ins for the screens other people port (library, exercise
 * detail, active workout). The stand-in library hands a pick back exactly like the real one.
 *
 * [initialRoute] is pushed on top of a "Home screen" stand-in (or the real Home when [realHome]).
 */
@Composable
internal fun RoutineScreensTestHost(
    services: AppServices,
    initialRoute: Any? = null,
    realHome: Boolean = false,
    onNavController: (NavHostController) -> Unit = {},
    onFocusManager: (FocusManager) -> Unit = {},
) {
    CompositionLocalProvider(LocalAppServices provides services) {
        ForgeTheme(FakeThemeStore) {
            val navController = rememberNavController()
            val focusManager = LocalFocusManager.current
            LaunchedEffect(focusManager) { onFocusManager(focusManager) }
            LaunchedEffect(navController) {
                onNavController(navController)
                if (initialRoute != null) navController.navigate(initialRoute)
            }
            NavHost(
                navController = navController,
                startDestination = MainTabsRoute,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) {
                composable<MainTabsRoute> {
                    if (realHome) {
                        HomeScreen(
                            onOpenActiveWorkout = { navController.navigate(ActiveWorkoutRoute(it)) },
                            onCreateRoutine = { navController.navigate(RoutineEditorRoute()) },
                            onCreateRoutineFromTemplate = { navController.navigate(RoutineEditorRoute(templateId = it)) },
                            onEditRoutine = { navController.navigate(RoutineEditorRoute(routineId = it)) },
                            onOpenRoutineDetail = { navController.navigate(RoutineDetailRoute(it)) },
                        )
                    } else {
                        Text("Home screen")
                    }
                }
                composable<RoutineDetailRoute> { entry ->
                    RoutineDetailScreen(
                        routineId = entry.toRoute<RoutineDetailRoute>().routineId,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<RoutineEditorRoute> { entry ->
                    val route = entry.toRoute<RoutineEditorRoute>()
                    val picked by entry.savedStateHandle
                        .getStateFlow<String?>(PICKED_EXERCISE_KEY, route.pickedExerciseId)
                        .collectAsState()
                    RoutineEditorScreen(
                        routineId = route.routineId,
                        templateId = route.templateId,
                        sourceWorkoutId = route.sourceWorkoutId,
                        pickedExerciseId = picked,
                        onBack = { navController.popBackStack() },
                        onPickExercise = {
                            navController.navigate(
                                ExerciseLibraryRoute(ExerciseLibraryMode.Pick, ExerciseLibraryReturn.RoutineEditor),
                            )
                        },
                        onOpenExerciseDetail = { navController.navigate(ExerciseDetailRoute(it)) },
                        onPickedExerciseConsumed = { entry.savedStateHandle[PICKED_EXERCISE_KEY] = null },
                    )
                }
                composable<ExerciseLibraryRoute> {
                    Column {
                        Text("Exercise library stand-in")
                        for ((id, name) in libraryChoices) {
                            Text(
                                "Pick $name",
                                Modifier.clickable {
                                    navController.previousBackStackEntry?.savedStateHandle?.set(PICKED_EXERCISE_KEY, id)
                                    navController.popBackStack()
                                },
                            )
                        }
                        Text("Library back", Modifier.clickable { navController.popBackStack() })
                    }
                }
                composable<ExerciseDetailRoute> { entry ->
                    Column {
                        Text("Exercise detail stand-in: ${entry.toRoute<ExerciseDetailRoute>().exerciseId}")
                        Text("Detail back", Modifier.clickable { navController.popBackStack() })
                    }
                }
                composable<ActiveWorkoutRoute> { entry ->
                    Text("Active workout stand-in: ${entry.toRoute<ActiveWorkoutRoute>().workoutId}")
                }
            }
        }
    }
}

/**
 * `waitUntil` that also runs main-looper work posted by background threads (the database
 * finishing a query resumes the view model on the main looper, which Robolectric holds back until
 * it is idled).
 */
internal fun ComposeContentTestRule.waitFor(timeoutMillis: Long = 30_000, condition: () -> Boolean) {
    try {
        waitUntil(timeoutMillis) {
            ShadowLooper.idleMainLooper()
            mainClock.advanceTimeByFrame()
            waitForIdle()
            condition()
        }
    } catch (e: ComposeTimeoutException) {
        // Show what was on screen, which is what a failing wait needs.
        throw ComposeTimeoutException("${e.message}\n${onAllNodes(isRoot()).fetchSemanticsNodes().size} roots:\n" +
            onAllNodes(isRoot()).fetchSemanticsNodes().indices.joinToString("\n") { onAllNodes(isRoot())[it].printToStringSafe() })
    }
}

private fun SemanticsNodeInteraction.printToStringSafe(): String = try { printToString(maxDepth = 30) } catch (e: Throwable) { "?" }

internal fun ComposeContentTestRule.waitForText(text: String, timeoutMillis: Long = 30_000, substring: Boolean = false) =
    waitFor(timeoutMillis) { onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty() }

internal fun ComposeContentTestRule.waitForDescription(label: String, timeoutMillis: Long = 30_000) =
    waitFor(timeoutMillis) { onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty() }

internal fun ComposeContentTestRule.waitForTag(tag: String, timeoutMillis: Long = 30_000) =
    waitFor(timeoutMillis) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

internal fun ComposeContentTestRule.waitUntilGone(matcher: SemanticsMatcher, timeoutMillis: Long = 30_000) =
    waitFor(timeoutMillis) { onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }

internal fun ComposeContentTestRule.count(matcher: SemanticsMatcher): Int = onAllNodes(matcher).fetchSemanticsNodes().size

internal fun ComposeContentTestRule.byText(text: String): SemanticsNodeInteraction = onNodeWithText(text)

internal fun ComposeContentTestRule.byLabel(label: String): SemanticsNodeInteraction = onNodeWithContentDescription(label)

internal fun ComposeContentTestRule.byTag(tag: String): SemanticsNodeInteraction = onNodeWithTag(tag)

/** A target set of [reps] reps at [weight] kg. */
internal fun weightRepsSet(weight: Double?, reps: Int?) = SaveRoutineSetInput(SetType.NORMAL, weight, reps, null, null)

internal suspend fun MobileStore.seedRoutine(
    name: String,
    notes: String? = null,
    vararg exercises: Pair<String, List<SaveRoutineSetInput>>,
): RoutineDetail = routines.saveDraft(
    SaveRoutineDraftInput(
        name = name,
        notes = notes,
        exercises = exercises.map { (exerciseId, sets) ->
            SaveRoutineExerciseInput(exerciseId = exerciseId, exerciseType = "weight_reps", notes = null, sets = sets)
        },
    ),
)

internal suspend fun MobileStore.seedRoutineWithBench(name: String = "Phase Six Push"): RoutineDetail =
    seedRoutine(name, null, BENCH_ID to listOf(weightRepsSet(100.0, 5)))
