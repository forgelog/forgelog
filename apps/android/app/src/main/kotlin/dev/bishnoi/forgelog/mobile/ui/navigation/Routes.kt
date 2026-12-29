package dev.bishnoi.forgelog.mobile.ui.navigation

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * Type-safe routes: port of `RootStackParamList` in `navigation/RootNavigator.tsx`. Optional RN
 * params are nullable / defaulted here; `ExerciseLibrary` was `... | undefined`, so all of its
 * fields have defaults.
 */
@Serializable
data object MainTabsRoute

@Serializable
@Immutable
data class ActiveWorkoutRoute(val workoutId: String, val pickedExerciseId: String? = null)

@Serializable
data object EditProfileRoute

@Serializable
@Immutable
data class ExerciseDetailRoute(val exerciseId: String)

@Serializable
@Immutable
data class ExerciseLibraryRoute(
    val mode: ExerciseLibraryMode = ExerciseLibraryMode.Browse,
    val returnTo: ExerciseLibraryReturn? = null,
)

@Serializable
data object MeasurementsRoute

@Serializable
data object RecordMeasurementsRoute

@Serializable
data object SettingsRoute

@Serializable
@Immutable
data class RoutineDetailRoute(val routineId: String)

@Serializable
@Immutable
data class RoutineEditorRoute(
    val routineId: String? = null,
    val templateId: String? = null,
    val sourceWorkoutId: String? = null,
    val pickedExerciseId: String? = null,
)

@Serializable
@Immutable
data class EditWorkoutRoute(val workoutId: String)

@Serializable
@Immutable
data class WorkoutDetailRoute(val workoutId: String)

@Keep // Navigation looks the enum up by name; R8 must not rename or remove it.
@Serializable
enum class ExerciseLibraryMode { Browse, Pick }

/** Which screen a picked exercise is handed back to. */
@Keep // Navigation looks the enum up by name; R8 must not rename or remove it.
@Serializable
enum class ExerciseLibraryReturn { ActiveWorkout, RoutineEditor }

/** The bottom tabs (`MainTabsParamList`). */
@Immutable
enum class MainTab(val label: String) {
    Workout("Workout"),
    History("History"),
    Profile("Profile"),
}
