package dev.bishnoi.forgelog.mobile.ui.screens

import android.app.AlertDialog
import android.app.DatePickerDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import dev.bishnoi.forgelog.core.db.MeasurementValueInput
import dev.bishnoi.forgelog.core.db.RecordMeasurementsInput
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Port of `MeasurementsScreen.flows.test.tsx`, plus focused cases for `RecordMeasurementsScreen`. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class MeasurementsScreenTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val app = AppServicesRule()

    private sealed interface Route {
        data object List : Route
        data object Record : Route
    }

    private var recordBackCount = 0

    @Composable
    private fun MeasurementsFlow() {
        var route by remember { mutableStateOf<Route>(Route.List) }
        when (route) {
            Route.List -> MeasurementsScreen(onBack = {}, onRecordMeasurements = { route = Route.Record })
            Route.Record -> RecordMeasurementsScreen(onBack = { route = Route.List })
        }
    }

    private fun typeInto(tag: String, text: String) = rule.onNodeWithTag(tag).performTextInput(text)

    @Test
    fun `shows every measurement type and an empty state for unrecorded values`() {
        rule.setScreen(app.services) { MeasurementsFlow() }

        rule.waitForText("Body Weight")
        assertEquals(1, rule.countText("Right Calf"))
        assertEquals(18, rule.countText("Not recorded"))
    }

    @Test
    fun `records entered measurements and returns to the current values`() {
        rule.setScreen(app.services) { MeasurementsFlow() }
        rule.waitForLabel("Record measurements")

        rule.clickLabel("Record measurements")
        rule.waitForTag("measurement-right-calf-input")
        typeInto("measurement-bodyweight-input", "80.5")
        typeInto("measurement-waist-input", "91")
        rule.clickLabel("Save measurements")

        rule.waitForText("80.5 kg")
        assertEquals(1, rule.countText("91 cm"))
        assertEquals(16, rule.countText("Not recorded"))
    }

    @Test
    fun `keeps the record screen open when a value is invalid`() {
        rule.setScreen(app.services) { MeasurementsFlow() }
        rule.waitForLabel("Record measurements")
        rule.clickLabel("Record measurements")
        rule.waitForTag("measurement-body-fat-input")

        typeInto("measurement-body-fat-input", "not-a-number")
        rule.clickLabel("Save measurements")

        rule.waitForText("Body Fat must be a number.")
        assertEquals(1, rule.countLabel("Save measurements"))
    }

    // Added beyond the RN suite: MeasurementsScreen.

    @Test
    fun `reports a measurements load failure`() {
        rule.setScreen(failingServices()) { MeasurementsScreen(onBack = {}, onRecordMeasurements = {}) }

        rule.waitForText("Could not load measurements.")
        assertEquals(0, rule.countLabel("Loading measurements"))
    }

    @Test
    fun `shows a spinner until the measurements arrive`() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        rule.setScreen(dev.bishnoi.forgelog.mobile.AppServices { gate.await(); app.store }) {
            MeasurementsScreen(onBack = {}, onRecordMeasurements = {})
        }

        rule.waitForLabel("Loading measurements")
        gate.complete(Unit)
        rule.waitForText("Body Weight")
        assertEquals(0, rule.countLabel("Loading measurements"))
    }

    @Test
    fun `shows the latest value with its date`() {
        runBlocking {
            app.store.measurements.record(
                RecordMeasurementsInput("2026-03-04", listOf(MeasurementValueInput("bodyweight", 81.234))),
            )
        }
        rule.setScreen(app.services) { MeasurementsFlow() }

        rule.waitForText("81.23 kg")
        rule.waitForText("3/4/2026")
        assertEquals(17, rule.countText("Not recorded"))
    }

    // Added beyond the RN suite: RecordMeasurementsScreen.

    private fun openRecord() {
        rule.setScreen(app.services) {
            RecordMeasurementsScreen(onBack = { recordBackCount++ })
        }
        rule.waitForTag("measurement-right-calf-input")
    }

    private fun currentMeasurements() = rule.dbRead { app.store.measurements.listCurrent() }

    @Test
    fun `saving with nothing entered asks for a measurement`() {
        openRecord()

        rule.clickLabel("Save measurements")

        rule.waitForText("Enter at least one measurement.")
        assertEquals(0, recordBackCount)
    }

    @Test
    fun `accepts a comma decimal separator and saves under today's date`() {
        openRecord()

        typeInto("measurement-bodyweight-input", "80,5")
        rule.clickLabel("Save measurements")

        rule.awaitUntil { recordBackCount == 1 }
        val bodyweight = currentMeasurements().first { it.id == "bodyweight" }.current!!
        assertEquals(80.5, bodyweight.canonicalValue, 0.0)
        assertEquals(LocalDate.now().toString(), bodyweight.measuredAt)
    }

    @Test
    fun `rejects a negative value next to the field`() {
        openRecord()

        typeInto("measurement-waist-input", "-5")
        rule.clickLabel("Save measurements")

        rule.waitForText("Waist must be zero or greater.")
        assertEquals(0, recordBackCount)
    }

    @Test
    fun `editing a field clears its error`() {
        openRecord()
        typeInto("measurement-body-fat-input", "x")
        rule.clickLabel("Save measurements")
        rule.waitForText("Body Fat must be a number.")

        typeInto("measurement-body-fat-input", "1")

        assertEquals(0, rule.countText("Body Fat must be a number."))
    }

    @Test
    fun `shows the error from the store when a value is out of range`() {
        openRecord()

        typeInto("measurement-bodyweight-input", "500")
        rule.clickLabel("Save measurements")

        rule.waitForText("Bodyweight must be between 20 and 400.")
        assertEquals(0, recordBackCount)
        // Saving can be tried again.
        assertEquals(1, rule.countLabel("Save measurements"))
    }

    @Test
    fun `records the measurement under the picked date`() {
        openRecord()
        val picked = LocalDate.now().minusDays(3)

        rule.clickLabel("Measurement date")
        rule.awaitUntil { ShadowDialog.getLatestDialog() is DatePickerDialog }
        val dialog = ShadowDialog.getLatestDialog() as DatePickerDialog
        val maxDay = java.time.Instant.ofEpochMilli(dialog.datePicker.maxDate).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        assertEquals(LocalDate.now(), maxDay)
        dialog.datePicker.updateDate(picked.year, picked.monthValue - 1, picked.dayOfMonth)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        rule.waitForIdle()

        typeInto("measurement-waist-input", "91")
        rule.clickLabel("Save measurements")

        rule.awaitUntil { recordBackCount == 1 }
        assertEquals(picked.toString(), currentMeasurements().first { it.id == "waist" }.current!!.measuredAt)
    }

    @Test
    fun `typed values survive the screen being shown again`() {
        rule.setScreen(app.services) { MeasurementsFlow() }
        rule.waitForLabel("Record measurements")
        rule.clickLabel("Record measurements")
        rule.waitForTag("measurement-waist-input")
        typeInto("measurement-waist-input", "88")

        // Back to the list and forward again in the same session: the draft is still there.
        rule.clickLabel("Close")
        rule.waitForLabel("Record measurements")
        rule.clickLabel("Record measurements")
        rule.waitForTag("measurement-waist-input")

        rule.onNodeWithTag("measurement-waist-input").assertTextEquals("88")
    }
}
