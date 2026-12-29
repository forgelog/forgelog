package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeMode
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeModeStore
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Port of `SettingsScreen.test.tsx`. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class SettingsScreenTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val app = AppServicesRule()

    private val persisted = CopyOnWriteArrayList<ThemeMode>()
    private val themeStore = object : ThemeModeStore {
        override suspend fun getThemeMode() = ThemeMode.System

        override suspend fun setThemeMode(mode: ThemeMode) {
            persisted += mode
        }
    }

    private var editProfileOpened = 0
    private var backCount = 0

    private fun show() = rule.setScreen(app.services, themeStore) {
        SettingsScreen(onBack = { backCount++ }, onEditProfile = { editProfileOpened++ })
    }

    @Test
    fun `opens edit profile from the Account profile row`() {
        show()

        rule.waitForText("Account")
        rule.waitForText("Name and body details")
        rule.clickLabel("Edit profile")

        assertEquals(1, editProfileOpened)
    }

    @Test
    fun `renders theme preferences and persists selection`() {
        show()

        rule.waitForText("Preferences")
        rule.waitForText("Theme")
        rule.waitForText("System")
        rule.waitForText("Light")
        rule.waitForText("Dark")

        rule.onNodeWithText("Dark").performClick()

        rule.awaitUntil { runCatching { rule.onNodeWithContentDescription("Use Dark theme").assertIsSelected() }.isSuccess }
        rule.onNodeWithContentDescription("Use System theme").assertIsNotSelected()
        rule.awaitUntil { persisted.toList() == listOf(ThemeMode.Dark) }
    }

    // Added beyond the RN suite.

    @Test
    fun `the back arrow goes back`() {
        show()
        rule.waitForText("Account")

        rule.clickLabel("Back")

        assertEquals(1, backCount)
    }

    @Test
    fun `starts with the stored theme selected`() {
        val dark = object : ThemeModeStore {
            override suspend fun getThemeMode() = ThemeMode.Dark

            override suspend fun setThemeMode(mode: ThemeMode) = Unit
        }
        rule.setScreen(app.services, dark) { SettingsScreen(onBack = {}, onEditProfile = {}) }

        rule.awaitUntil { runCatching { rule.onNodeWithContentDescription("Use Dark theme").assertIsSelected() }.isSuccess }
    }
}
