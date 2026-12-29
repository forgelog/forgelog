package dev.bishnoi.forgelog.core.domain

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileTest {
    @Test
    fun `initials takes the first letter of the first two words`() {
        assertEquals("AR", initials("Alex Rivera"))
    }

    @Test
    fun `initials handles a single word`() {
        assertEquals("M", initials("Madonna"))
    }

    @Test
    fun `initials returns empty for an empty name`() {
        assertEquals("", initials(""))
        assertEquals("", initials("   "))
    }

    @Test
    fun `initials ignores extra whitespace and extra words`() {
        assertEquals("AR", initials("  Alex   Rivera Jones  "))
    }

    // Builds a birth date relative to the real "today" so these assertions hold
    // regardless of what day the suite happens to run on. plusYears/minusYears clamp
    // Feb 29 to Feb 28, the same result the TS helper reaches by hand.
    private fun isoDateNYearsAgo(years: Long, dayOffset: Long = 0): String {
        val d = LocalDate.now().minusYears(years).plusDays(dayOffset)
        return "${d.year}-${d.monthValue.toString().padStart(2, '0')}-${d.dayOfMonth.toString().padStart(2, '0')}"
    }

    @Test
    fun `computeAge returns the exact age on the birthday itself`() {
        assertEquals(30, computeAge(isoDateNYearsAgo(30)))
    }

    @Test
    fun `computeAge has not incremented yet the day before the birthday`() {
        assertEquals(29, computeAge(isoDateNYearsAgo(30, 1)))
    }

    @Test
    fun `computeAge has already incremented the day after the birthday`() {
        assertEquals(30, computeAge(isoDateNYearsAgo(30, -1)))
    }
}
