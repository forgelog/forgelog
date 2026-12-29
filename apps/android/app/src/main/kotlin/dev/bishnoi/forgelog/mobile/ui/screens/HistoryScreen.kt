package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable

/** Tab 'History'. Routine editor seeded from a workout (`sourceWorkoutId`), edit workout, workout detail. Body is a placeholder until the screen-porting stage. */
@Composable
fun HistoryScreen(
    onCreateRoutineFromWorkout: (String) -> Unit,
    onEditWorkout: (String) -> Unit,
    onOpenWorkoutDetail: (String) -> Unit,
) {
    ScreenPlaceholder(name = "History")
}
