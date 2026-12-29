package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable

/** [pickedExerciseId] is the exercise handed back by the library in pick mode; call [onPickedExerciseConsumed] after adding it (RN `setParams({ pickedExerciseId: undefined })`). [onPopToTop] is RN `popToTop()` (back to the tabs). Body is a placeholder until the screen-porting stage. */
@Composable
fun ActiveWorkoutScreen(
    workoutId: String,
    pickedExerciseId: String?,
    onBack: () -> Unit,
    onPopToTop: () -> Unit,
    onPickExercise: () -> Unit,
    onOpenExerciseDetail: (String) -> Unit,
    onPickedExerciseConsumed: () -> Unit,
) {
    ScreenPlaceholder(name = "ActiveWorkout")
}
