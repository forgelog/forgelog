package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable

/** Tab 'Workout'. RN used useNavigation: start/resume workout, routine editor (new / from starter template / edit), routine detail. Body is a placeholder until the screen-porting stage. */
@Composable
fun HomeScreen(
    onOpenActiveWorkout: (String) -> Unit,
    onCreateRoutine: () -> Unit,
    onCreateRoutineFromTemplate: (String) -> Unit,
    onEditRoutine: (String) -> Unit,
    onOpenRoutineDetail: (String) -> Unit,
) {
    ScreenPlaceholder(name = "Home")
}
