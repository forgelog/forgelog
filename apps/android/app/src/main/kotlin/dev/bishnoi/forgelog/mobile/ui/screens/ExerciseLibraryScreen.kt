package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryMode
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryReturn

/** In [ExerciseLibraryMode.Pick] a tap calls [onPickExercise]; in Browse it calls [onOpenExerciseDetail]. [returnTo] only labels where the pick goes (the nav graph pops to the caller). Body is a placeholder until the screen-porting stage. */
@Composable
fun ExerciseLibraryScreen(
    mode: ExerciseLibraryMode,
    returnTo: ExerciseLibraryReturn?,
    onBack: () -> Unit,
    onPickExercise: (String) -> Unit,
    onOpenExerciseDetail: (String) -> Unit,
) {
    ScreenPlaceholder(name = "ExerciseLibrary")
}
