package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.util.jsSplitOnWhitespace
import dev.bishnoi.forgelog.core.util.jsToNumber
import dev.bishnoi.forgelog.core.util.jsTrim
import java.time.Clock
import java.time.LocalDate
import java.util.Locale

/**
 * Whole years since [birthDateIso] (`YYYY-MM-DD`). Mirrors the TS arithmetic, including
 * its behaviour for malformed input: the pieces are converted with JS `Number()` semantics
 * and a NaN result (TS returns NaN) is returned here as 0.
 */
fun computeAge(birthDateIso: String, clock: Clock = Clock.systemDefaultZone()): Int {
    val parts = birthDateIso.split('-').map(::jsToNumber)
    val year = parts.getOrElse(0) { Double.NaN }
    val month = parts.getOrElse(1) { Double.NaN }
    val day = parts.getOrElse(2) { Double.NaN }
    val today = LocalDate.now(clock)
    var age = today.year - year
    val hasHadBirthdayThisYear =
        today.monthValue > month || (today.monthValue.toDouble() == month && today.dayOfMonth >= day)
    if (!hasHadBirthdayThisYear) age -= 1
    return if (age.isNaN()) 0 else age.toInt()
}

fun initials(name: String): String {
    val parts = jsSplitOnWhitespace(jsTrim(name)).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return ""
    return parts
        .take(2)
        // JS indexes UTF-16 units: p[0] is one code unit, and toUpperCase may expand it (ß -> SS).
        .joinToString("") { it[0].toString().uppercase(Locale.ROOT) }
}
