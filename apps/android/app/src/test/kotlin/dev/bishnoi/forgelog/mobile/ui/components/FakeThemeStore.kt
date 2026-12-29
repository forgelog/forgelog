package dev.bishnoi.forgelog.mobile.ui.components

import dev.bishnoi.forgelog.mobile.ui.theme.ThemeMode
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeModeStore

internal object FakeThemeStore : ThemeModeStore {
    override suspend fun getThemeMode(): ThemeMode = ThemeMode.System

    override suspend fun setThemeMode(mode: ThemeMode) = Unit
}
