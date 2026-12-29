package dev.bishnoi.forgelog.mobile

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import dev.bishnoi.forgelog.mobile.ui.components.testTagsAsResourceIds
import dev.bishnoi.forgelog.mobile.ui.navigation.OnboardingStatus
import dev.bishnoi.forgelog.mobile.ui.navigation.RootNavigator
import dev.bishnoi.forgelog.mobile.ui.theme.DarkColors
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeModeStore

/**
 * Root composition. `testTagsAsResourceId` is enabled here so Maestro (which selects by
 * resource id) sees every `testTag`; dialogs and sheets re-enable it in their own windows.
 */
@Composable
fun ForgeLogApp(services: AppServices, themeModeStore: ThemeModeStore, onboardingStatus: OnboardingStatus) {
    CompositionLocalProvider(LocalAppServices provides services) {
        ForgeTheme(themeModeStore) {
            SystemBarIcons(dark = ForgeTheme.colors === DarkColors)
            RootNavigator(onboardingStatus, Modifier.testTagsAsResourceIds())
        }
    }
}

/**
 * Keeps the system-bar icons readable on the app's own theme, which can differ from the phone's
 * (light mode chosen in the profile while the phone is in dark mode).
 */
@Composable
private fun SystemBarIcons(dark: Boolean) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    LaunchedEffect(activity, dark) {
        val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}
