package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OnboardingScreenTest {
    @get:Rule
    val db = AppServicesRule()

    @get:Rule
    val rule = createComposeRule()

    private val completed = AtomicInteger()

    private fun show(services: AppServices = db.services) {
        rule.setContent {
            CompositionLocalProvider(LocalAppServices provides services) {
                ForgeTheme(FakeThemeStore) { OnboardingScreen(onComplete = { completed.incrementAndGet() }) }
            }
        }
    }

    @Test
    fun `requires a name but allows bodyweight to be skipped`() {
        show()

        rule.byLabel("Continue").performClick()

        rule.byText("Name is required.").assertIsDisplayed()
        rule.waitForIdle()
        assertFalse(runBlocking { db.store.profile.hasCompletedOnboarding() })
        assertEquals(0, completed.get())
    }

    @Test
    fun `continues when bodyweight is skipped`() {
        show()

        rule.byTag("onboarding-name-input").performTextInput("Jordan")
        rule.byLabel("Continue").performClick()

        rule.waitFor { completed.get() == 1 }
        val profile = runBlocking { db.store.profile.get() }
        assertEquals("Jordan", profile.name)
        assertNull(profile.bodyweightKg)
        assertTrue(runBlocking { db.store.profile.hasCompletedOnboarding() })
    }

    @Test
    fun `persists the onboarding profile before opening the app`() {
        show()

        rule.byTag("onboarding-name-input").performTextInput("Jordan")
        rule.byTag("onboarding-bodyweight-input").performTextInput("82.5")
        rule.byLabel("Continue").performClick()

        rule.waitFor { completed.get() == 1 }
        val profile = runBlocking { db.store.profile.get() }
        assertEquals("Jordan", profile.name)
        assertEquals(82.5, profile.bodyweightKg)
        assertTrue(runBlocking { db.store.profile.hasCompletedOnboarding() })
    }

    // Added beyond the RN suite.
    @Test
    fun `accepts a decimal comma in the bodyweight`() {
        show()
        rule.byTag("onboarding-name-input").performTextInput("Alex")
        rule.byTag("onboarding-bodyweight-input").performTextInput("82,5")
        rule.byLabel("Continue").performClick()

        rule.waitFor { completed.get() == 1 }
        assertEquals(82.5, runBlocking { db.store.profile.get() }.bodyweightKg)
    }

    @Test
    fun `rejects an out-of-range bodyweight and saves nothing`() {
        show()

        rule.byTag("onboarding-name-input").performTextInput("Jordan")
        rule.byTag("onboarding-bodyweight-input").performTextInput("5")
        rule.byLabel("Continue").performClick()

        rule.byText("Bodyweight must be between 20 and 400.").assertIsDisplayed()
        rule.waitForIdle()
        assertEquals(0, completed.get())
        assertFalse(runBlocking { db.store.profile.hasCompletedOnboarding() })
    }

    @Test
    fun `shows the save failure and lets the user try again`() {
        show(AppServices { throw IllegalStateException("disk full") })

        rule.byTag("onboarding-name-input").performTextInput("Jordan")
        rule.byLabel("Continue").performClick()

        rule.waitForText("disk full")
        assertEquals(0, completed.get())
        rule.byLabel("Continue").assertExists()
    }

    @Test
    fun `shows Saving and disables the form while the profile is being saved`() {
        val gate = CompletableDeferred<Unit>()
        show(AppServices { gate.await(); db.store })

        rule.byTag("onboarding-name-input").performTextInput("Jordan")
        rule.byLabel("Continue").performClick()

        rule.waitForText("Saving…")
        rule.byLabel("Continue").assertIsNotEnabled()
        assertEquals(0, completed.get())
        gate.complete(Unit)
        rule.waitFor { completed.get() == 1 }
        rule.waitUntilGone(hasText("Saving…"))
    }
}
