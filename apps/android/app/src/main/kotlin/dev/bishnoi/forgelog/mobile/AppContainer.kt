package dev.bishnoi.forgelog.mobile

import dev.bishnoi.forgelog.mobile.ui.navigation.OnboardingStatus
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeMode
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeModeStore

/**
 * Hand-wired dependencies, created lazily so nothing runs in `Application.onCreate`.
 * The DB-backed implementations replace these placeholders when the database port lands.
 */
class AppContainer {
    val themeModeStore: ThemeModeStore by lazy { InMemoryThemeModeStore() }
    val onboardingStatus: OnboardingStatus by lazy { OnboardingStatus { false } }
}

private class InMemoryThemeModeStore : ThemeModeStore {
    @Volatile private var mode = ThemeMode.System

    override suspend fun getThemeMode(): ThemeMode = mode

    override suspend fun setThemeMode(mode: ThemeMode) {
        this.mode = mode
    }
}
