package dev.bishnoi.forgelog.mobile

import androidx.compose.runtime.Composable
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
fun ForgeLogApp(themeModeStore: ThemeModeStore, onboardingStatus: OnboardingStatus) {
    ForgeTheme(themeModeStore) {
        RootNavigator(onboardingStatus, Modifier.testTagsAsResourceIds())
    }
}
