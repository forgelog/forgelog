package dev.bishnoi.forgelog.core.util

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.text.Collator
import java.util.Locale

/*
 * Helpers that reproduce the exact JavaScript semantics the TypeScript app relied on, so
 * ported logic keeps identical edge-case behaviour. Only APIs available on Android API 24
 * (with core library desugaring) are used.
 */

/** ECMAScript WhiteSpace + LineTerminator, which is what String.prototype.trim and `\s` use. */
fun isJsWhitespace(c: Char): Boolean = when (c) {
    '\u0009', '\u000A', '\u000B', '\u000C', '\u000D', '\u0020', '\u00A0', '\u1680',
    '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF',
    -> true
    else -> c in '\u2000'..'\u200A'
}

/** Equivalent of JS `String.prototype.trim`. */
fun jsTrim(value: String): String {
    var start = 0
    var end = value.length
    while (start < end && isJsWhitespace(value[start])) start++
    while (end > start && isJsWhitespace(value[end - 1])) end--
    return value.substring(start, end)
}

/** Equivalent of JS `value.split(/\s+/)` (keeps leading/trailing empty segments). */
fun jsSplitOnWhitespace(value: String): List<String> {
    val parts = ArrayList<String>()
    var inWhitespace = false
    var index = 0
    var segmentStart = 0
    while (index < value.length) {
        if (isJsWhitespace(value[index])) {
            if (!inWhitespace) {
                parts.add(value.substring(segmentStart, index))
                inWhitespace = true
            }
        } else if (inWhitespace) {
            inWhitespace = false
            segmentStart = index
        }
        index++
    }
    if (inWhitespace) parts.add("") else parts.add(value.substring(segmentStart))
    return parts
}

private val DECIMAL_LITERAL = Regex("^[+-]?(Infinity|([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][+-]?[0-9]+)?)$")

/** Equivalent of JS `Number(string)`: NaN for anything that is not a numeric literal. */
fun jsToNumber(raw: String): Double {
    val s = jsTrim(raw)
    if (s.isEmpty()) return 0.0
    if (s.length > 2 && s[0] == '0') {
        val radix = when (s[1]) {
            'x', 'X' -> 16
            'o', 'O' -> 8
            'b', 'B' -> 2
            else -> 0
        }
        if (radix != 0) {
            val digits = s.substring(2)
            if (!digits.all { Character.digit(it, radix) >= 0 && it.code < 128 }) return Double.NaN
            return BigInteger(digits, radix).toDouble()
        }
    }
    if (!DECIMAL_LITERAL.matches(s)) return Double.NaN
    return when (s.trimStart('+', '-')) {
        "Infinity" -> if (s.startsWith('-')) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        else -> s.toDouble()
    }
}

/** Equivalent of JS `Number.isInteger`. */
fun jsIsInteger(value: Double): Boolean = value.isFinite() && Math.floor(value) == value

/**
 * Equivalent of `Number.prototype.toString()` / template-literal interpolation: 80.0 prints
 * as "80", 0.1 as "0.1", 1e21 as "1e+21", NaN as "NaN".
 */
fun jsNumberToString(value: Double): String {
    if (value.isNaN()) return "NaN"
    if (value == 0.0) return "0"
    if (value.isInfinite()) return if (value > 0) "Infinity" else "-Infinity"
    val sign = if (value < 0) "-" else ""
    val magnitude = Math.abs(value)

    // Shortest decimal digits that round-trip (nearest p-digit decimal, smallest p).
    val exact = BigDecimal(magnitude)
    var shortest = exact
    for (precision in 1..17) {
        val candidate = exact.round(MathContext(precision))
        if (candidate.toDouble() == magnitude) {
            shortest = candidate
            break
        }
    }
    val stripped = shortest.stripTrailingZeros()
    val digits = stripped.unscaledValue().toString()
    val k = digits.length
    val n = k - stripped.scale()

    val body = when {
        n in k..21 -> digits + "0".repeat(n - k)
        n in 1..21 -> digits.substring(0, n) + "." + digits.substring(n)
        n in -5..0 -> "0." + "0".repeat(-n) + digits
        else -> {
            val exponent = n - 1
            val exponentText = (if (exponent < 0) "-" else "+") + Math.abs(exponent)
            val mantissa = if (k == 1) digits else digits[0] + "." + digits.substring(1)
            mantissa + "e" + exponentText
        }
    }
    return sign + body
}

private val collator: Collator = Collator.getInstance(Locale.ROOT).apply {
    strength = Collator.TERTIARY
    decomposition = Collator.CANONICAL_DECOMPOSITION
}

/**
 * Stand-in for JS `a.localeCompare(b)` (ICU collation with the default locale and default
 * sensitivity). Only the sign is meaningful. Ordering differs from code-unit order, e.g. "a" < "B".
 */
fun jsLocaleCompare(left: String, right: String): Int = Integer.signum(collator.compare(left, right))

/** Canonical UTF-16 code-unit order (JS `<`/`>` on strings, Kotlin `String.compareTo`). */
fun compareCodeUnits(left: String, right: String): Int = Integer.signum(left.compareTo(right))
