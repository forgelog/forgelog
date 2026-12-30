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
import dev.bishnoi.forgelog.mobile.ui.screens.WorkoutConflictDialog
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

/**
 * Runs [block] only while [entry] is the top screen, so a double tap cannot navigate twice. It does
 * not ask for the RESUMED state: a screen may also leave after background work (a save finished, the
 * watch ended the workout) while it is mid-transition or the app is in the background.
 */
private inline fun NavController.ifCurrent(entry: NavBackStackEntry, block: NavController.() -> Unit) {
    if (currentBackStackEntry?.id == entry.id) block()
}

private fun NavController.goBack(entry: NavBackStackEntry) = ifCurrent(entry) { popBackStack() }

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
        ) { entry ->
            MainTabs(
                workout = {
                    HomeScreen(
                        onOpenActiveWorkout = { navController.ifCurrent(entry) { navigate(ActiveWorkoutRoute(it)) } },
                        onCreateRoutine = { navController.ifCurrent(entry) { navigate(RoutineEditorRoute()) } },
                        onCreateRoutineFromTemplate = {
                            navController.ifCurrent(entry) { navigate(RoutineEditorRoute(templateId = it)) }
                        },
                        onEditRoutine = { navController.ifCurrent(entry) { navigate(RoutineEditorRoute(routineId = it)) } },
                        onOpenRoutineDetail = { navController.ifCurrent(entry) { navigate(RoutineDetailRoute(it)) } },
                    )
                },
                history = {
                    HistoryScreen(
                        onCreateRoutineFromWorkout = {
                            navController.ifCurrent(entry) { navigate(RoutineEditorRoute(sourceWorkoutId = it)) }
                        },
                        onEditWorkout = { navController.ifCurrent(entry) { navigate(EditWorkoutRoute(it)) } },
                        onOpenWorkoutDetail = { navController.ifCurrent(entry) { navigate(WorkoutDetailRoute(it)) } },
                    )
                },
                profile = {
                    ProfileScreen(
                        onEditProfile = { navController.ifCurrent(entry) { navigate(EditProfileRoute) } },
                        onOpenSettings = { navController.ifCurrent(entry) { navigate(SettingsRoute) } },
                        onOpenExerciseLibrary = {
                            navController.ifCurrent(entry) { navigate(ExerciseLibraryRoute(mode = ExerciseLibraryMode.Browse)) }
                        },
                        onOpenMeasurements = { navController.ifCurrent(entry) { navigate(MeasurementsRoute) } },
                    )
                },
            )
        }

        composable<ExerciseLibraryRoute> { entry ->
            val route = entry.toRoute<ExerciseLibraryRoute>()
            ExerciseLibraryScreen(
                mode = route.mode,
                returnTo = route.returnTo,
                onBack = { navController.goBack(entry) },
                onPickExercise = { exerciseId ->
                    // Hand the exercise to the screen underneath and pop back to it.
                    navController.ifCurrent(entry) {
                        previousBackStackEntry?.savedStateHandle?.set(PICKED_EXERCISE_KEY, exerciseId)
                        popBackStack()
                    }
                },
                onOpenExerciseDetail = { navController.ifCurrent(entry) { navigate(ExerciseDetailRoute(it)) } },
            )
        }
        composable<ExerciseDetailRoute> { entry ->
            val route = entry.toRoute<ExerciseDetailRoute>()
            ExerciseDetailScreen(exerciseId = route.exerciseId, onBack = { navController.goBack(entry) })
        }
        composable<RoutineDetailRoute> { entry ->
            val route = entry.toRoute<RoutineDetailRoute>()
            RoutineDetailScreen(routineId = route.routineId, onBack = { navController.goBack(entry) })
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
                onBack = { navController.goBack(entry) },
                onPickExercise = {
                    navController.ifCurrent(entry) {
                        navigate(
                            ExerciseLibraryRoute(
                                mode = ExerciseLibraryMode.Pick,
                                returnTo = ExerciseLibraryReturn.RoutineEditor,
                            ),
                        )
                    }
                },
                onOpenExerciseDetail = { navController.ifCurrent(entry) { navigate(ExerciseDetailRoute(it)) } },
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
                onBack = { navController.goBack(entry) },
                onPopToTop = { navController.popBackStack(MainTabsRoute, inclusive = false) },
                onPickExercise = {
                    navController.ifCurrent(entry) {
                        navigate(
                            ExerciseLibraryRoute(
                                mode = ExerciseLibraryMode.Pick,
                                returnTo = ExerciseLibraryReturn.ActiveWorkout,
                            ),
                        )
                    }
                },
                onOpenExerciseDetail = { navController.ifCurrent(entry) { navigate(ExerciseDetailRoute(it)) } },
                onPickedExerciseConsumed = { entry.savedStateHandle[PICKED_EXERCISE_KEY] = null },
            )
        }
        composable<EditWorkoutRoute> { entry ->
            val route = entry.toRoute<EditWorkoutRoute>()
            EditWorkoutScreen(workoutId = route.workoutId, onBack = { navController.goBack(entry) })
        }
        composable<WorkoutDetailRoute> { entry ->
            val route = entry.toRoute<WorkoutDetailRoute>()
            WorkoutDetailScreen(workoutId = route.workoutId, onBack = { navController.goBack(entry) })
        }
        composable<EditProfileRoute> { entry ->
            EditProfileScreen(onBack = { navController.goBack(entry) })
        }
        composable<MeasurementsRoute> { entry ->
            MeasurementsScreen(
                onBack = { navController.goBack(entry) },
                onRecordMeasurements = { navController.ifCurrent(entry) { navigate(RecordMeasurementsRoute) } },
            )
        }
        composable<RecordMeasurementsRoute> { entry ->
            RecordMeasurementsScreen(onBack = { navController.goBack(entry) })
        }
        composable<SettingsRoute> { entry ->
            SettingsScreen(
                onBack = { navController.goBack(entry) },
                onEditProfile = { navController.ifCurrent(entry) { navigate(EditProfileRoute) } },
            )
        }
    }
    WorkoutConflictDialog(
        onKept = { discardedId, keptId ->
            // Only move the user if they were in the workout that is gone.
            if (navController.openWorkoutId() == discardedId) {
                navController.popBackStack(MainTabsRoute, inclusive = false)
                navController.navigate(ActiveWorkoutRoute(keptId))
            }
        },
    )
}

/** The workout whose screen is open, also when another screen is on top of it. */
private fun NavController.openWorkoutId(): String? = try {
    getBackStackEntry<ActiveWorkoutRoute>().toRoute<ActiveWorkoutRoute>().workoutId
} catch (_: IllegalArgumentException) {
    null
}
