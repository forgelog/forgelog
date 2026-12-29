package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable

/** [pickedExerciseId] / [onPickedExerciseConsumed] behave as in ActiveWorkoutScreen. Unsaved-changes confirmation on back is the screen's job (BackHandler). Body is a placeholder until the screen-porting stage. */
@Composable
fun RoutineEditorScreen(
    routineId: String?,
    templateId: String?,
    sourceWorkoutId: String?,
    pickedExerciseId: String?,
    onBack: () -> Unit,
    onPickExercise: () -> Unit,
    onOpenExerciseDetail: (String) -> Unit,
    onPickedExerciseConsumed: () -> Unit,
) {
    ScreenPlaceholder(name = "RoutineEditor")
}
