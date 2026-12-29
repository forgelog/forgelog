package dev.bishnoi.forgelog.mobile.ui.theme

import android.util.Log
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Theme mode plus its setter (the RN `themeMode` / `setThemeMode` context fields). */
@Stable
class ThemeController internal constructor(
    mode: ThemeMode,
    val setThemeMode: (ThemeMode) -> Unit,
) {
    val themeMode: ThemeMode = mode
}

// Colors only change when the user flips the theme, so a static local (no per-read tracking)
// is the cheaper choice: reads cost nothing and a change recomposes the tree once.
val LocalForgeColors = staticCompositionLocalOf { LightColors }
val LocalThemeController = staticCompositionLocalOf { ThemeController(ThemeMode.System) {} }

object ForgeTheme {
    val colors: ForgeColors
        @Composable get() = LocalForgeColors.current

    val controller: ThemeController
        @Composable get() = LocalThemeController.current
}

private const val TAG = "ForgeTheme"

/** Port of `ThemeProvider`: loads the persisted mode once, follows the OS scheme in `system` mode. */
@Composable
fun ForgeTheme(store: ThemeModeStore, content: @Composable () -> Unit) {
    var themeMode by remember { mutableStateOf(ThemeMode.System) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(store) {
        try {
            themeMode = store.getThemeMode()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The database could not be opened; the screens report that, the theme just stays default.
            Log.e(TAG, "Failed to load theme mode", e)
        }
    }

    val systemIsDark = isSystemInDarkTheme()
    val colors = remember(themeMode, systemIsDark) { resolveColors(themeMode, systemIsDark) }
    val controller = remember(themeMode, store) {
        ThemeController(themeMode) { mode ->
            themeMode = mode
            scope.launch {
                try {
                    store.setThemeMode(mode)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to persist theme mode", e)
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalForgeColors provides colors,
        LocalThemeController provides controller,
        content = content,
    )
}
