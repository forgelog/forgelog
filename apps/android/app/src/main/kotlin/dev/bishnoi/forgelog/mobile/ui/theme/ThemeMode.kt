package dev.bishnoi.forgelog.mobile.ui.theme

/** User preference stored in the profile. [wire] is the persisted string. */
enum class ThemeMode(val wire: String) {
    System("system"),
    Light("light"),
    Dark("dark"),
    ;

    companion object {
        fun fromWire(value: String?): ThemeMode = entries.firstOrNull { it.wire == value } ?: System
    }
}

/**
 * Same rule as `resolveColors`: `system` follows the OS, an unknown OS scheme (`null`) falls
 * back to light, explicit modes ignore the OS.
 */
fun resolveColors(mode: ThemeMode, systemIsDark: Boolean?): ForgeColors {
    val dark = when (mode) {
        ThemeMode.System -> systemIsDark == true
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    return if (dark) DarkColors else LightColors
}

/** Loads and persists the theme preference. Backed by the profile table once the DB port lands. */
interface ThemeModeStore {
    suspend fun getThemeMode(): ThemeMode

    suspend fun setThemeMode(mode: ThemeMode)
}
