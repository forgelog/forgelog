package dev.bishnoi.forgelog.mobile.ui.navigation

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.runtime.CompositionLocalProvider
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RootNavigatorTest {
    @get:Rule
    val db = AppServicesRule()

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `shows onboarding before rendering the main navigator`() {
        rule.setContent {
            CompositionLocalProvider(LocalAppServices provides db.services) {
                ForgeTheme(FakeThemeStore) { RootNavigator(OnboardingStatus { false }) }
            }
        }

        rule.waitUntil { rule.onAllNodesWithTextCount("Let’s set up your profile.") > 0 }
        rule.onNodeWithText("Let’s set up your profile.").assertIsDisplayed()
    }

    // Added beyond the RN suite: the loading state and the post-onboarding graph.
    @Test
    fun `shows a loading indicator until the onboarding flag is known`() {
        val gate = CompletableDeferred<Boolean>()
        rule.setContent {
            CompositionLocalProvider(LocalAppServices provides db.services) {
                ForgeTheme(FakeThemeStore) { RootNavigator(OnboardingStatus { gate.await() }) }
            }
        }

        rule.onNodeWithContentDescription("Loading ForgeLog").assertIsDisplayed()
        gate.complete(false)
        rule.waitUntil { rule.onAllNodesWithTextCount("Let’s set up your profile.") > 0 }
    }

    @Test
    fun `starts on the workout tab and switches tabs once onboarding is complete`() {
        rule.setContent {
            CompositionLocalProvider(LocalAppServices provides db.services) {
                ForgeTheme(FakeThemeStore) { RootNavigator(OnboardingStatus { true }) }
            }
        }

        // The real Home screen (it shows the "Workout" title next to the tab of the same name).
        rule.waitUntil { rule.onAllNodesWithTextCount("Start Empty Workout") > 0 }
        rule.onNode(hasText("Workout") and isSelectable()).assertIsSelected()
        rule.onNode(hasText("History") and isSelectable()).performClick()
        rule.waitUntil { rule.onAllNodesWithTagCount("screen-History") > 0 }
        rule.onNode(hasText("History") and isSelectable()).assertIsSelected()
        rule.onNodeWithTag("screen-History").assertIsDisplayed()
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String): Int =
    onAllNodesWithText(text).fetchSemanticsNodes().size

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
    onAllNodesWithTag(tag).fetchSemanticsNodes().size
