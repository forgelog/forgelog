package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.ProfileUpdate
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Port of `ProfileScreen.test.tsx`. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ProfileScreenTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val app = AppServicesRule()

    private val opened = mutableListOf<String>()
    private var focusManager: FocusManager? = null
    private var showProfile by mutableStateOf(true)

    @Composable
    private fun Profile() {
        focusManager = LocalFocusManager.current
        if (showProfile) {
            ProfileScreen(
                onEditProfile = { opened += "EditProfile" },
                onOpenSettings = { opened += "Settings" },
                onOpenExerciseLibrary = { opened += "ExerciseLibrary" },
                onOpenMeasurements = { opened += "Measurements" },
            )
        }
    }

    private fun seedProfile(name: String = "Alex Rivera", bodyweightKg: Double? = null, update: ProfileUpdate? = null) =
        runBlocking {
            app.services.profile().completeOnboarding(
                dev.bishnoi.forgelog.core.db.OnboardingProfile(name = name, bodyweightKg = bodyweightKg),
            )
            if (update != null) app.store.profile.update(update)
        }

    private fun nameField() = rule.onNodeWithContentDescription("Profile display name")

    private fun waitForName(expected: String) = rule.awaitUntil {
        runCatching { nameField().assertTextEquals(expected) }.isSuccess
    }

    private fun waitForStoredName(expected: String) =
        rule.waitForDb(read = { app.store.profile.get().name }, until = { it == expected })

    private fun blur() {
        rule.runOnIdle { focusManager!!.clearFocus() }
        rule.waitForIdle()
    }

    @Test
    fun `shows profile header actions without member since copy or a Body edit icon`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        waitForName("Alex Rivera")

        assertEquals(0, rule.countText("Member since 2026"))
        assertEquals(1, rule.countLabel("Edit profile"))
        assertEquals(1, rule.countLabel("Open settings"))
    }

    @Test
    fun `does not render appearance preferences on the profile page`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        waitForName("Alex Rivera")

        assertEquals(0, rule.countText("Appearance"))
        assertEquals(0, rule.countLabel("Use Dark theme"))
    }

    @Test
    fun `opens edit profile from the profile header pencil`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        waitForName("Alex Rivera")

        rule.clickLabel("Edit profile")

        assertEquals(listOf("EditProfile"), opened)
    }

    @Test
    fun `opens settings from the profile header settings icon`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        waitForName("Alex Rivera")

        rule.clickLabel("Open settings")

        assertEquals(listOf("Settings"), opened)
    }

    @Test
    fun `clearing the name persists an empty string, no placeholder fallback`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        waitForName("Alex Rivera")
        assertEquals(1, rule.countText("AR"))

        nameField().performClick()
        nameField().performTextReplacement("   ")
        blur()

        waitForStoredName("")
        nameField().assertTextEquals("")
        assertEquals(0, rule.countText("AR"))
    }

    @Test
    fun `renders populated Body fields with units`() {
        seedProfile(
            name = "Jamie Lee",
            bodyweightKg = 65.0,
            update = ProfileUpdate(
                sex = Opt.Of(Sex.FEMALE),
                birthDate = Opt.Of("1990-06-15"),
                heightCm = Opt.Of(170.0),
            ),
        )
        rule.setScreen(app.services) { Profile() }

        rule.waitForText("Female")
        rule.waitForText("170 cm")
        rule.waitForText("65 kg")
    }

    @Test
    fun `trims whitespace before saving a new name`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        waitForName("Alex Rivera")

        nameField().performClick()
        nameField().performTextReplacement("  Jamie Lee  ")
        blur()

        waitForStoredName("Jamie Lee")
        nameField().assertTextEquals("Jamie Lee")
    }

    @Test
    fun `opens measurements from the profile options`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        rule.waitForLabel("Open measurements")

        rule.clickLabel("Open measurements")

        assertEquals(listOf("Measurements"), opened)
    }

    // Added beyond the RN suite.

    @Test
    fun `opens the exercise library from the profile options`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        rule.waitForLabel("Open exercise library")

        rule.clickLabel("Open exercise library")

        assertEquals(listOf("ExerciseLibrary"), opened)
    }

    @Test
    fun `shows an empty personal records message and unset body fields before any data`() {
        rule.setScreen(app.services) { Profile() }

        rule.waitForText("No records yet. Complete a set to set a PR.")
        assertEquals(4, rule.countText("Not set"))
    }

    @Test
    fun `groups personal records by exercise`() {
        seedProfile()
        runBlocking { app.store.finishedBenchWorkout("Bench Day", weight = 100.0, reps = 5) }
        rule.setScreen(app.services) { Profile() }

        rule.waitForText("Barbell Bench Press - Medium Grip")
        rule.waitForText("Max weight")
        rule.waitForText("Max volume")
        rule.waitForText("Est. 1RM")
        // 100 kg x 5 reps: max weight 100, max volume 500, estimated 1RM 114.94 shown to a tenth.
        rule.waitForText("100")
        rule.waitForText("500")
        rule.waitForText("114.9")
    }

    @Test
    fun `a name edit that never blurred is saved when the tab goes away`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        waitForName("Alex Rivera")

        nameField().performClick()
        nameField().performTextReplacement("Edited Name")
        rule.runOnIdle { showProfile = false }

        waitForStoredName("Edited Name")
    }

    @Test
    fun `keeps the loaded profile when the tab is shown again`() {
        seedProfile()
        rule.setScreen(app.services) { Profile() }
        waitForName("Alex Rivera")

        rule.runOnIdle { showProfile = false }
        rule.waitForNoLabel("Profile display name")
        rule.runOnIdle { showProfile = true }
        rule.waitForIdle()

        nameField().assertTextEquals("Alex Rivera")
    }
}
