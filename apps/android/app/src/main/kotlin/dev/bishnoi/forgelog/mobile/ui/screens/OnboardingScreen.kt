package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable

/** Placeholder for the `OnboardingScreen` port; the body is filled in by the screen-porting stage. */
@Composable
fun OnboardingScreen(
    onComplete: () -> Unit,
) {
    // The heading is already final; the form comes with the screen port.
    ScreenPlaceholder(name = "Onboarding", text = "Let’s set up your profile.")
}
