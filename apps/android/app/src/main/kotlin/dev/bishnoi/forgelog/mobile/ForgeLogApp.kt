package dev.bishnoi.forgelog.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import dev.bishnoi.forgelog.mobile.ui.components.testTagsAsResourceIds
import dev.bishnoi.forgelog.mobile.ui.navigation.OnboardingStatus
import dev.bishnoi.forgelog.mobile.ui.navigation.RootNavigator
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
            RootNavigator(onboardingStatus, Modifier.testTagsAsResourceIds())
        }
    }
}
