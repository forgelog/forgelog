package dev.bishnoi.forgelog.mobile.ui.navigation

/** The onboarding gate (`mobileStore.profile.hasCompletedOnboarding`), injected so it can be faked. */
fun interface OnboardingStatus {
    suspend fun hasCompletedOnboarding(): Boolean
}
