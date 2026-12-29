package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable

/** Tab 'Profile'. Edit profile, settings, exercise library (browse mode), measurements. Body is a placeholder until the screen-porting stage. */
@Composable
fun ProfileScreen(
    onEditProfile: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenExerciseLibrary: () -> Unit,
    onOpenMeasurements: () -> Unit,
) {
    ScreenPlaceholder(name = "Profile")
}
