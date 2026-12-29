package dev.bishnoi.forgelog.core.domain

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class DatesTest {
    @Test
    fun `localDateKey formats date in local time`() {
        val d = LocalDate.of(2026, 7, 10) // local: July 10, 2026
        assertEquals("2026-07-10", localDateKey(d))
    }

    @Test
    fun `currentWeekDays starts on Monday and covers 7 days`() {
        val thursday = LocalDate.of(2026, 7, 9) // Thursday July 9 2026
        val week = currentWeekDays(thursday)
        assertEquals(7, week.size)
        assertEquals("2026-07-06", localDateKey(week[0])) // Monday
        assertEquals("2026-07-12", localDateKey(week[6])) // Sunday
    }

    @Test
    fun `currentWeekDays when today is Sunday`() {
        val sunday = LocalDate.of(2026, 7, 12) // Sunday July 12 2026
        val week = currentWeekDays(sunday)
        assertEquals("2026-07-06", localDateKey(week[0])) // Monday same week
        assertEquals("2026-07-12", localDateKey(week[6])) // Sunday = today
    }
}
