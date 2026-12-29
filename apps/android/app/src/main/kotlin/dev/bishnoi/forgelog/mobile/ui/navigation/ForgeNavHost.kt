package dev.bishnoi.forgelog.mobile.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.bishnoi.forgelog.mobile.ui.screens.ActiveWorkoutScreen
import dev.bishnoi.forgelog.mobile.ui.screens.EditProfileScreen
import dev.bishnoi.forgelog.mobile.ui.screens.EditWorkoutScreen
import dev.bishnoi.forgelog.mobile.ui.screens.ExerciseDetailScreen
import dev.bishnoi.forgelog.mobile.ui.screens.ExerciseLibraryScreen
import dev.bishnoi.forgelog.mobile.ui.screens.HistoryScreen
import dev.bishnoi.forgelog.mobile.ui.screens.HomeScreen
import dev.bishnoi.forgelog.mobile.ui.screens.MeasurementsScreen
import dev.bishnoi.forgelog.mobile.ui.screens.ProfileScreen
import dev.bishnoi.forgelog.mobile.ui.screens.RecordMeasurementsScreen
import dev.bishnoi.forgelog.mobile.ui.screens.RoutineDetailScreen
import dev.bishnoi.forgelog.mobile.ui.screens.RoutineEditorScreen
import dev.bishnoi.forgelog.mobile.ui.screens.SettingsScreen
import dev.bishnoi.forgelog.mobile.ui.screens.WorkoutDetailScreen

// Savedstate key used to hand a picked exercise back to the screen below the library
// (RN: `navigate(name, { pickedExerciseId }, { merge: true, pop: true })`).
private const val PICKED_EXERCISE_KEY = "pickedExerciseId"

private const val TRANSITION_MS = 300

private val enter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    slideInHorizontally(tween(TRANSITION_MS)) { it / 4 } + fadeIn(tween(TRANSITION_MS))
}
private val exit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    slideOutHorizontally(tween(TRANSITION_MS)) { -it / 8 } + fadeOut(tween(TRANSITION_MS))
}
private val popEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    slideInHorizontally(tween(TRANSITION_MS)) { -it / 8 } + fadeIn(tween(TRANSITION_MS))
}
private val popExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    slideOutHorizontally(tween(TRANSITION_MS)) { it / 4 } + fadeOut(tween(TRANSITION_MS))
}

/** Ignores taps that arrive while the current screen is mid-transition (double taps push twice). */
private inline fun NavController.ifResumed(block: NavController.() -> Unit) {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) block()
}

private fun NavController.goBack() = ifResumed { popBackStack() }

/**
 * Port of the root stack in `RootNavigator.tsx`: same screens, same params, headers are drawn by
 * the screens themselves (`headerShown: false`), the tab navigator is the start destination.
 */
@Composable
fun ForgeNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    NavHost(
        navController = navController,
        startDestination = MainTabsRoute,
        modifier = modifier,
        enterTransition = enter,
        exitTransition = exit,
        popEnterTransition = popEnter,
        popExitTransition = popExit,
    ) {
        composable<MainTabsRoute>(
            enterTransition = { EnterTransition.None },
            exitTransition = exit,
            popEnterTransition = popEnter,
            popExitTransition = { ExitTransition.None },
        ) {
            MainTabs(
                workout = {
                    HomeScreen(
                        onOpenActiveWorkout = { navController.ifResumed { navigate(ActiveWorkoutRoute(it)) } },
                        onCreateRoutine = { navController.ifResumed { navigate(RoutineEditorRoute()) } },
                        onCreateRoutineFromTemplate = {
                            navController.ifResumed { navigate(RoutineEditorRoute(templateId = it)) }
                        },
                        onEditRoutine = { navController.ifResumed { navigate(RoutineEditorRoute(routineId = it)) } },
                        onOpenRoutineDetail = { navController.ifResumed { navigate(RoutineDetailRoute(it)) } },
                    )
                },
                history = {
                    HistoryScreen(
                        onCreateRoutineFromWorkout = {
                            navController.ifResumed { navigate(RoutineEditorRoute(sourceWorkoutId = it)) }
                        },
                        onEditWorkout = { navController.ifResumed { navigate(EditWorkoutRoute(it)) } },
                        onOpenWorkoutDetail = { navController.ifResumed { navigate(WorkoutDetailRoute(it)) } },
                    )
                },
                profile = {
                    ProfileScreen(
                        onEditProfile = { navController.ifResumed { navigate(EditProfileRoute) } },
                        onOpenSettings = { navController.ifResumed { navigate(SettingsRoute) } },
                        onOpenExerciseLibrary = {
                            navController.ifResumed { navigate(ExerciseLibraryRoute(mode = ExerciseLibraryMode.Browse)) }
                        },
                        onOpenMeasurements = { navController.ifResumed { navigate(MeasurementsRoute) } },
                    )
                },
            )
        }

        composable<ExerciseLibraryRoute> { entry ->
            val route = entry.toRoute<ExerciseLibraryRoute>()
            ExerciseLibraryScreen(
                mode = route.mode,
                returnTo = route.returnTo,
                onBack = { navController.goBack() },
                onPickExercise = { exerciseId ->
                    // Hand the exercise to the screen underneath and pop back to it.
                    navController.ifResumed {
                        previousBackStackEntry?.savedStateHandle?.set(PICKED_EXERCISE_KEY, exerciseId)
                        popBackStack()
                    }
                },
                onOpenExerciseDetail = { navController.ifResumed { navigate(ExerciseDetailRoute(it)) } },
            )
        }
        composable<ExerciseDetailRoute> { entry ->
            val route = entry.toRoute<ExerciseDetailRoute>()
            ExerciseDetailScreen(exerciseId = route.exerciseId, onBack = { navController.goBack() })
        }
        composable<RoutineDetailRoute> { entry ->
            val route = entry.toRoute<RoutineDetailRoute>()
            RoutineDetailScreen(routineId = route.routineId, onBack = { navController.goBack() })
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
                onBack = { navController.goBack() },
                onPickExercise = {
                    navController.ifResumed {
                        navigate(
                            ExerciseLibraryRoute(
                                mode = ExerciseLibraryMode.Pick,
                                returnTo = ExerciseLibraryReturn.RoutineEditor,
                            ),
                        )
                    }
                },
                onOpenExerciseDetail = { navController.ifResumed { navigate(ExerciseDetailRoute(it)) } },
                onPickedExerciseConsumed = { entry.savedStateHandle[PICKED_EXERCISE_KEY] = null },
            )
        }
        composable<ActiveWorkoutRoute> { entry ->
            val route = entry.toRoute<ActiveWorkoutRoute>()
            val picked by entry.savedStateHandle
                .getStateFlow<String?>(PICKED_EXERCISE_KEY, route.pickedExerciseId)
                .collectAsState()
            ActiveWorkoutScreen(
                workoutId = route.workoutId,
                pickedExerciseId = picked,
                onBack = { navController.goBack() },
                onPopToTop = { navController.popBackStack(MainTabsRoute, inclusive = false) },
                onPickExercise = {
                    navController.ifResumed {
                        navigate(
                            ExerciseLibraryRoute(
                                mode = ExerciseLibraryMode.Pick,
                                returnTo = ExerciseLibraryReturn.ActiveWorkout,
                            ),
                        )
                    }
                },
                onOpenExerciseDetail = { navController.ifResumed { navigate(ExerciseDetailRoute(it)) } },
                onPickedExerciseConsumed = { entry.savedStateHandle[PICKED_EXERCISE_KEY] = null },
            )
        }
        composable<EditWorkoutRoute> { entry ->
            val route = entry.toRoute<EditWorkoutRoute>()
            EditWorkoutScreen(workoutId = route.workoutId, onBack = { navController.goBack() })
        }
        composable<WorkoutDetailRoute> { entry ->
            val route = entry.toRoute<WorkoutDetailRoute>()
            WorkoutDetailScreen(workoutId = route.workoutId, onBack = { navController.goBack() })
        }
        composable<EditProfileRoute> {
            EditProfileScreen(onBack = { navController.goBack() })
        }
        composable<MeasurementsRoute> {
            MeasurementsScreen(
                onBack = { navController.goBack() },
                onRecordMeasurements = { navController.ifResumed { navigate(RecordMeasurementsRoute) } },
            )
        }
        composable<RecordMeasurementsRoute> {
            RecordMeasurementsScreen(onBack = { navController.goBack() })
        }
        composable<SettingsRoute> {
            SettingsScreen(
                onBack = { navController.goBack() },
                onEditProfile = { navController.ifResumed { navigate(EditProfileRoute) } },
            )
        }
    }
}
