package dev.bishnoi.forgelog.core.validation

import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.util.jsToNumber
import java.time.Clock
import java.time.LocalDate

const val HEIGHT_MIN_CM: Int = 50
const val HEIGHT_MAX_CM: Int = 250
const val BODYWEIGHT_MIN_KG: Int = 20
const val BODYWEIGHT_MAX_KG: Int = 400
private const val BIRTH_DATE_MIN_YEAR = 1900

data class ValidateNumberOptions(
    val min: Double,
    val max: Double,
    val fieldLabel: String,
) {
    constructor(min: Int, max: Int, fieldLabel: String) : this(min.toDouble(), max.toDouble(), fieldLabel)
}

data class ValidateNumberResult(
    val value: Double?,
    val error: String?,
)

fun validateNumber(value: Double?, opts: ValidateNumberOptions): ValidateNumberResult {
    val (min, max, fieldLabel) = opts

    if (value == null) {
        return ValidateNumberResult(null, null)
    }

    if (value.isNaN()) {
        return ValidateNumberResult(value, "$fieldLabel must be a number.")
    }

    if (value < min || value > max) {
        return ValidateNumberResult(
            value,
            "$fieldLabel must be between ${jsNumberToString(min)} and ${jsNumberToString(max)}.",
        )
    }

    return ValidateNumberResult(value, null)
}

data class ValidateDateResult(
    val value: String?,
    val error: String?,
)

/**
 * Validates a calendar date chosen in the local time zone. The TS version took a JS `Date`
 * (local midnight from the native picker); here that is a [LocalDate], and `null` stands for
 * "unset". A JS "Invalid Date" has no [LocalDate] equivalent; it only arises from
 * [validateBirthDateIso] on unparseable text, which returns the same error.
 */
fun validateBirthDate(date: LocalDate?, clock: Clock = Clock.systemDefaultZone()): ValidateDateResult {
    if (date == null) {
        return ValidateDateResult(null, null)
    }

    if (date.atStartOfDay(clock.zone).toInstant().toEpochMilli() > clock.millis()) {
        return ValidateDateResult(null, "Birth date cannot be in the future.")
    }

    if (date.year < BIRTH_DATE_MIN_YEAR) {
        return ValidateDateResult(null, "Birth date must be after 1900.")
    }

    return ValidateDateResult(toIsoDate(date), null)
}

fun validateBirthDateIso(iso: String?, clock: Clock = Clock.systemDefaultZone()): ValidateDateResult {
    if (iso == null) {
        return ValidateDateResult(null, null)
    }
    val date = parseIsoDate(iso) ?: return ValidateDateResult(null, "Birth date is invalid.")
    // JS Date normalizes out-of-range components (e.g. 2021-02-30 rolls over to March 2)
    // instead of erroring, so round-trip through toIsoDate to catch calendar dates that
    // don't actually exist.
    if (toIsoDate(date) != iso) {
        return ValidateDateResult(null, "Birth date is invalid.")
    }
    return validateBirthDate(date, clock)
}

/** Deliberately local-time throughout, so the day never shifts for a non-zero UTC offset. */
fun toIsoDate(date: LocalDate): String {
    val month = date.monthValue.toString().padStart(2, '0')
    val day = date.dayOfMonth.toString().padStart(2, '0')
    return "${date.year}-$month-$day"
}

// JS Date can represent +-8.64e15 ms around the epoch.
private const val MAX_DATE_DAYS = 100_000_000L

/**
 * Port of `new Date(year, month - 1, day)` on `iso.split('-').map(Number)`: out-of-range
 * month/day components roll over, years 0..99 map to 1900..1999, and `null` stands for
 * an Invalid Date (non-numeric parts, missing parts, or out of the representable range).
 */
fun parseIsoDate(iso: String): LocalDate? {
    val parts = iso.split('-').map(::jsToNumber)
    val year = parts.getOrElse(0) { Double.NaN }
    val month = parts.getOrElse(1) { Double.NaN } - 1
    val day = parts.getOrElse(2) { Double.NaN }
    if (!year.isFinite() || !month.isFinite() || !day.isFinite()) return null

    val truncatedYear = truncate(year)
    val fullYear = if (truncatedYear in 0.0..99.0) 1900 + truncatedYear else truncatedYear
    val monthIndex = truncate(month)
    val dayOfMonth = truncate(day)
    if (Math.abs(fullYear) > 1_000_000 || Math.abs(monthIndex) > 1.2e7 || Math.abs(dayOfMonth) > 1e9) return null

    val base = LocalDate.of(fullYear.toInt(), 1, 1).plusMonths(monthIndex.toLong())
    val date = base.plusDays(dayOfMonth.toLong() - 1)
    return if (Math.abs(date.toEpochDay()) > MAX_DATE_DAYS) null else date
}

private fun truncate(value: Double): Double = if (value < 0) Math.ceil(value) else Math.floor(value)
