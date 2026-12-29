package dev.bishnoi.forgelog.core.util

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val ISO_MILLIS: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

/** Equivalent of `new Date(ms).toISOString()`: always three millisecond digits and a `Z`. */
fun toIsoString(epochMs: Long): String = ISO_MILLIS.format(Instant.ofEpochMilli(epochMs))

/**
 * Equivalent of `Date.parse(text)` for the formats the app stores (ISO-8601 with `Z` or an
 * offset, date-only as UTC, date-time without offset as local time). Returns null for NaN.
 */
fun parseIsoMillis(text: String): Long? {
    val value = text.trim()
    return attempt { Instant.parse(value).toEpochMilli() }
        ?: attempt { OffsetDateTime.parse(value).toInstant().toEpochMilli() }
        ?: attempt { LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
        ?: attempt {
            LocalDateTime.parse(value.replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
}

private inline fun attempt(parse: () -> Long): Long? =
    try {
        parse()
    } catch (_: Exception) {
        null
    }
