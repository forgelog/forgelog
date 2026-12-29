package dev.bishnoi.forgelog.mobile.ui.screens

import android.app.AlertDialog
import android.app.DatePickerDialog
import androidx.compose.ui.test.assertTextEquals
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.Profile
import dev.bishnoi.forgelog.core.db.ProfileUpdate
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import java.time.LocalDate
import java.util.TimeZone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Port of `EditProfileScreen.test.tsx`. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class EditProfileScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val app = AppServicesRule()

    private var backCount = 0
    private val originalTimeZone = TimeZone.getDefault()

    @After fun restoreTimeZone() = TimeZone.setDefault(originalTimeZone)

    private fun seedJamie() = runBlocking {
        app.services.profile().completeOnboarding(OnboardingProfile("Jamie Lee", 65.0))
        app.store.profile.update(
            ProfileUpdate(
                sex = Opt.Of(Sex.FEMALE),
                birthDate = Opt.Of("1990-06-15"),
                heightCm = Opt.Of(170.0),
            ),
        )
    }

    private fun show(services: AppServices = app.services) {
        rule.setScreen(services) { EditProfileScreen(onBack = { backCount++ }) }
    }

    private fun nameField() = rule.onNodeWithContentDescription("Profile name")
    private fun heightField() = rule.onNodeWithContentDescription("Height in centimeters")

    private fun waitForField(label: String, expected: String) = rule.awaitUntil {
        runCatching { rule.onNodeWithContentDescription(label).assertTextEquals(expected) }.isSuccess
    }

    private fun storedProfile(): Profile = rule.dbRead { app.store.profile.get() }

    private fun pickDate(year: Int, month: Int, day: Int) {
        rule.clickLabel("Birth date")
        rule.awaitUntil { ShadowDialog.getLatestDialog() is DatePickerDialog }
        val dialog = ShadowDialog.getLatestDialog() as DatePickerDialog
        dialog.datePicker.updateDate(year, month - 1, day)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        rule.waitForIdle()
    }

    @Test
    fun `loads existing profile values into the form`() {
        seedJamie()
        show()

        waitForField("Profile name", "Jamie Lee")
        waitForField("Height in centimeters", "170")
        assertEquals(1, rule.countText("Female"))
        assertEquals(1, rule.countLabel("Profile name"))
        assertEquals(1, rule.countLabel("Height in centimeters"))
        assertEquals(0, rule.countLabel("Bodyweight in kilograms"))
        assertEquals(1, rule.countLabel("Select Female sex"))
        // 1990-06-15 in the numeric short format of the default locale.
        rule.waitForText("6/15/1990")
    }

    @Test
    fun `saving persists the edited fields and navigates back`() {
        seedJamie()
        show()
        waitForField("Profile name", "Jamie Lee")

        nameField().performTextReplacement("Jamie R. Lee")
        rule.clickLabel("Save profile")

        rule.awaitUntil { backCount == 1 }
        val stored = storedProfile()
        assertEquals("Jamie R. Lee", stored.name)
        assertEquals(170.0, stored.heightCm)
        // Edit Profile must not touch bodyweight.
        assertEquals(65.0, stored.bodyweightKg)
    }

    @Test
    fun `selecting a sex option persists it when saving`() {
        // RN used an empty profile; the loaded state is only observable through a stored name here.
        runBlocking { app.services.profile().completeOnboarding(OnboardingProfile("Jamie Lee")) }
        show()
        waitForField("Profile name", "Jamie Lee")

        rule.clickLabel("Select Female sex")
        rule.clickLabel("Save profile")

        rule.awaitUntil { backCount == 1 }
        assertEquals(Sex.FEMALE, storedProfile().sex)
    }

    @Test
    fun `rejects an out-of-range height and does not save`() {
        seedJamie()
        show()
        waitForField("Height in centimeters", "170")

        heightField().performTextReplacement("9")
        rule.clickLabel("Save profile")

        rule.waitForText("Height must be between 50 and 250.")
        rule.waitForIdle()
        assertEquals(0, backCount)
        assertEquals(170.0, storedProfile().heightCm)
    }

    @Test
    fun `pressing save before the profile finishes loading does not overwrite it with blanks`() {
        seedJamie()
        val gate = CompletableDeferred<Unit>()
        show(AppServices { gate.await(); app.store })

        rule.clickLabel("Save profile")
        rule.waitForIdle()
        assertEquals(0, backCount)
        gate.complete(Unit)

        waitForField("Profile name", "Jamie Lee")
        val stored = storedProfile()
        assertEquals("Jamie Lee", stored.name)
        assertEquals(Sex.FEMALE, stored.sex)
        assertEquals("1990-06-15", stored.birthDate)
        assertEquals(170.0, stored.heightCm)
        assertEquals(0, backCount)
    }

    @Test
    fun `cancel discards changes without saving`() {
        seedJamie()
        show()
        waitForField("Profile name", "Jamie Lee")

        nameField().performTextReplacement("Someone Else")
        rule.clickLabel("Close")

        assertEquals(1, backCount)
        assertEquals("Jamie Lee", storedProfile().name)
    }

    // Added beyond the RN suite.

    @Test
    fun `tapping the selected sex again clears it`() {
        seedJamie()
        show()
        waitForField("Profile name", "Jamie Lee")

        rule.clickLabel("Select Female sex")
        rule.clickLabel("Save profile")

        rule.awaitUntil { backCount == 1 }
        assertNull(storedProfile().sex)
    }

    @Test
    fun `picking a birth date shows it, bounds the picker and saves the same calendar day`() {
        seedJamie()
        show()
        waitForField("Profile name", "Jamie Lee")

        pickDate(1985, 3, 20)

        rule.waitForText("3/20/1985")
        rule.clickLabel("Save profile")
        rule.awaitUntil { backCount == 1 }
        assertEquals("1985-03-20", storedProfile().birthDate)
    }

    @Test
    fun `the picked birth date is saved as the same calendar day in UTC+14`() = pickedDateIsNotShifted("Pacific/Kiritimati")

    @Test
    fun `the picked birth date is saved as the same calendar day in UTC-11`() = pickedDateIsNotShifted("Pacific/Pago_Pago")

    private fun pickedDateIsNotShifted(zoneId: String) {
        TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
        seedJamie()
        show()
        waitForField("Profile name", "Jamie Lee")

        pickDate(1990, 1, 1)
        rule.waitForText("1/1/1990")
        rule.clickLabel("Save profile")

        rule.awaitUntil { backCount == 1 }
        assertEquals("1990-01-01", storedProfile().birthDate)
    }

    @Test
    fun `the date dialog starts on the stored date and allows nothing after today`() {
        seedJamie()
        show()
        waitForField("Profile name", "Jamie Lee")

        rule.clickLabel("Birth date")
        rule.awaitUntil { ShadowDialog.getLatestDialog() is DatePickerDialog }
        val picker = (ShadowDialog.getLatestDialog() as DatePickerDialog).datePicker

        assertEquals(1990, picker.year)
        assertEquals(5, picker.month)
        assertEquals(15, picker.dayOfMonth)
        val maxDay = java.time.Instant.ofEpochMilli(picker.maxDate).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        assertEquals(LocalDate.now(), maxDay)
    }

    @Test
    fun `dismissing the date dialog keeps the previous birth date`() {
        seedJamie()
        show()
        waitForField("Profile name", "Jamie Lee")

        rule.clickLabel("Birth date")
        rule.awaitUntil { ShadowDialog.getLatestDialog() is DatePickerDialog }
        (ShadowDialog.getLatestDialog() as DatePickerDialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        rule.waitForIdle()

        rule.waitForText("6/15/1990")
    }

    @Test
    fun `reports a save failure from the store`() {
        seedJamie()
        // The first access (loading the form) works, the second (saving) fails.
        var calls = 0
        show(AppServices { if (calls++ == 0) app.store else error("disk full") })
        waitForField("Profile name", "Jamie Lee")

        rule.clickLabel("Save profile")

        rule.waitForText("disk full")
        assertEquals(0, backCount)
    }

    @Test
    fun `does not reload over edits when the screen is started again`() {
        seedJamie()
        show()
        waitForField("Profile name", "Jamie Lee")
        nameField().performTextReplacement("Typed")

        // Leave the app and come back: STARTED happens again, which must not reload the form.
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()

        nameField().assertTextEquals("Typed")
    }

    @Test
    fun `keeps heightCm blank when none is stored`() {
        show()

        rule.waitForText("Not set")
        heightField().assertTextEquals("")
        rule.onNodeWithTag("profile-name-input").assertTextEquals("")
    }
}
