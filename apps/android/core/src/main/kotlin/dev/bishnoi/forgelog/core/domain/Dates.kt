package dev.bishnoi.forgelog.core.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** `YYYY-MM-DD` in local time. Years are not padded, matching the TS template string. */
fun localDateKey(date: LocalDate): String {
    val month = date.monthValue.toString().padStart(2, '0')
    val day = date.dayOfMonth.toString().padStart(2, '0')
    return "${date.year}-$month-$day"
}

/** Monday through Sunday of the week containing [today] (weeks start on Monday). */
fun currentWeekDays(today: LocalDate): List<LocalDate> {
    // JS getDay(): Sunday = 0 ... Saturday = 6.
    val dow = today.dayOfWeek.value % 7
    val mondayOffset = if (today.dayOfWeek == DayOfWeek.SUNDAY) -6 else 1 - dow
    val monday = today.plusDays(mondayOffset.toLong())
    return List(7) { monday.plusDays(it.toLong()) }
}

/** Long month name and year, e.g. "July 2026", in [locale] (JS `toLocaleDateString(undefined, ...)`). */
fun monthLabel(date: LocalDate, locale: Locale = Locale.getDefault()): String =
    DateTimeFormatter.ofPattern("LLLL y", locale).format(date)
