package dev.bishnoi.forgelog.core.validation

import java.time.Clock
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NumericInputTest {
    private fun height() = ValidateNumberOptions(min = HEIGHT_MIN_CM, max = HEIGHT_MAX_CM, fieldLabel = "Height")

    // validateNumber

    @Test
    fun `validateNumber - accepts a value within range`() {
        assertEquals(ValidateNumberResult(180.0, null), validateNumber(180.0, height()))
    }

    @Test
    fun `validateNumber - treats null as unset, not an error`() {
        assertEquals(ValidateNumberResult(null, null), validateNumber(null, height()))
    }

    @Test
    fun `validateNumber - rejects a value below the minimum`() {
        val error = assertNotNull(validateNumber(10.0, height()).error)
        assertTrue(Regex("between 50 and 250").containsMatchIn(error))
    }

    @Test
    fun `validateNumber - rejects a value above the maximum`() {
        val error = assertNotNull(
            validateNumber(
                999.0,
                ValidateNumberOptions(min = BODYWEIGHT_MIN_KG, max = BODYWEIGHT_MAX_KG, fieldLabel = "Bodyweight"),
            ).error,
        )
        assertTrue(Regex("between 20 and 400").containsMatchIn(error))
    }

    @Test
    fun `validateNumber - rejects NaN`() {
        assertEquals("Height must be a number.", validateNumber(Double.NaN, height()).error)
    }

    // validateBirthDate

    @Test
    fun `validateBirthDate - treats null as unset, not an error`() {
        assertEquals(ValidateDateResult(null, null), validateBirthDate(null))
    }

    @Test
    fun `validateBirthDate - accepts a valid past date and returns an ISO YYYY-MM-DD string`() {
        val date = LocalDate.of(1990, 6, 15)
        assertEquals(ValidateDateResult("1990-06-15", null), validateBirthDate(date))
    }

    @Test
    fun `validateBirthDate - rejects a date in the future`() {
        val future = LocalDate.now().plusDays(1)
        assertEquals("Birth date cannot be in the future.", validateBirthDate(future).error)
    }

    @Test
    fun `validateBirthDate - rejects a date before 1900`() {
        val tooOld = LocalDate.of(1899, 12, 31)
        assertEquals("Birth date must be after 1900.", validateBirthDate(tooOld).error)
    }

    // JS `new Date(NaN)` ("Invalid Date") has no LocalDate counterpart; the same branch is reached
    // through unparseable ISO text, which is how an invalid Date arises in practice.
    @Test
    fun `validateBirthDate - rejects an invalid Date`() {
        assertEquals("Birth date is invalid.", validateBirthDateIso("not-a-date").error)
    }

    // toIsoDate / parseIsoDate

    @Test
    fun `toIsoDate - parseIsoDate - round-trips a local calendar date without shifting days`() {
        val date = LocalDate.of(2000, 1, 1) // Jan 1, 2000, local midnight
        val iso = toIsoDate(date)
        assertEquals("2000-01-01", iso)

        val parsed = assertNotNull(parseIsoDate(iso))
        assertEquals(2000, parsed.year)
        assertEquals(0, parsed.monthValue - 1)
        assertEquals(1, parsed.dayOfMonth)
    }

    // validateBirthDateIso

    @Test
    fun `validateBirthDateIso - treats null as unset, not an error`() {
        assertEquals(ValidateDateResult(null, null), validateBirthDateIso(null))
    }

    @Test
    fun `validateBirthDateIso - accepts a valid ISO date string`() {
        assertEquals(ValidateDateResult("1990-06-15", null), validateBirthDateIso("1990-06-15"))
    }

    @Test
    fun `validateBirthDateIso - rejects an ISO date string before 1900`() {
        assertEquals("Birth date must be after 1900.", validateBirthDateIso("1899-12-31").error)
    }

    @Test
    fun `validateBirthDateIso - rejects a calendar date that does not exist`() {
        assertEquals("Birth date is invalid.", validateBirthDateIso("2021-02-30").error)
    }

    // Additions: pin JS Date quirks the port reproduces, and clock injection.

    @Test
    fun `extra - injected clock decides what counts as the future`() {
        val clock = Clock.fixed(java.time.Instant.parse("2026-07-10T12:00:00Z"), java.time.ZoneOffset.UTC)
        assertEquals("1990-06-15", validateBirthDate(LocalDate.of(1990, 6, 15), clock).value)
        assertEquals("2026-07-10", validateBirthDate(LocalDate.of(2026, 7, 10), clock).value)
        assertEquals("Birth date cannot be in the future.", validateBirthDate(LocalDate.of(2026, 7, 11), clock).error)
    }

    @Test
    fun `extra - parseIsoDate follows JS Date rollover and two-digit year rules`() {
        assertEquals(LocalDate.of(2021, 3, 2), parseIsoDate("2021-02-30"))
        assertEquals(LocalDate.of(1999, 1, 1), parseIsoDate("0099-01-01"))
        assertEquals(null, parseIsoDate("1990-06-15T00:00"))
        assertEquals(null, parseIsoDate("1990-06"))
        // Non-canonical text parses but fails the round trip in validateBirthDateIso.
        assertEquals("Birth date is invalid.", validateBirthDateIso("1990-6-15").error)
    }
}
