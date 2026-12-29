package dev.bishnoi.forgelog.core.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pins the JavaScript semantics the ported logic leans on (additions, not ported from TS). */
class JsCompatTest {
    @Test
    fun `jsNumberToString matches Number toString`() {
        val cases = mapOf(
            80.0 to "80",
            77.5 to "77.5",
            0.1 to "0.1",
            -0.0 to "0",
            0.0 to "0",
            1e21 to "1e+21",
            1e20 to "100000000000000000000",
            123456789012345680000.0 to "123456789012345680000",
            1.5e-7 to "1.5e-7",
            0.000001 to "0.000001",
            0.0000001 to "1e-7",
            -12.25 to "-12.25",
            1.7976931348623157e308 to "1.7976931348623157e+308",
            5e-324 to "5e-324",
            0.1 + 0.2 to "0.30000000000000004",
            100.0 / 3 to "33.333333333333336",
            Double.NaN to "NaN",
            Double.POSITIVE_INFINITY to "Infinity",
            Double.NEGATIVE_INFINITY to "-Infinity",
        )
        for ((value, expected) in cases) assertEquals(expected, jsNumberToString(value), "for $value")
    }

    @Test
    fun `jsToNumber matches Number string conversion`() {
        assertEquals(0.0, jsToNumber(""))
        assertEquals(0.0, jsToNumber("   "))
        assertEquals(12.0, jsToNumber(" 12\n"))
        assertEquals(255.0, jsToNumber("0xff"))
        assertEquals(8.0, jsToNumber("0o10"))
        assertEquals(5.0, jsToNumber("0b101"))
        assertEquals(0.5, jsToNumber(".5"))
        assertEquals(Double.NEGATIVE_INFINITY, jsToNumber("-Infinity"))
        assertEquals(1e3, jsToNumber("1E3"))
        for (bad in listOf("abc", "1f", "1d", "0x", "0xg", "-0x10", "1 2", "NaN", "Infinityx", "+", ".", "1e", "٣")) {
            assertTrue(jsToNumber(bad).isNaN(), "expected NaN for '$bad'")
        }
    }

    @Test
    fun `whitespace and trimming follow ECMAScript not Java`() {
        assertEquals("a", jsTrim("\uFEFF\u00A0a\u2028"))
        // U+001C..U+001F are whitespace to Java but not to JS.
        assertEquals("\u001Fa", jsTrim("\u001Fa "))
        assertTrue(isJsWhitespace('\u3000'))
        assertFalse(isJsWhitespace('\u0085'))
        assertEquals(listOf("", "a", "b", ""), jsSplitOnWhitespace(" a \t b "))
    }

    @Test
    fun `jsLocaleCompare is collation order and compareCodeUnits is code-unit order`() {
        assertTrue(jsLocaleCompare("a", "B") < 0)
        assertTrue(compareCodeUnits("a", "B") > 0)
        assertTrue(jsLocaleCompare("a", "A") < 0)
        assertTrue(jsLocaleCompare("bench#0", "bench#1") < 0)
        assertTrue(jsLocaleCompare("source:a", "source:b") < 0)
        assertTrue(jsLocaleCompare("2026-07-01T10:00:00.000Z", "2026-07-08T10:00:00.000Z") < 0)
        assertEquals(0, jsLocaleCompare("same", "same"))
        assertTrue(jsLocaleCompare("est_1rm", "max_reps") < 0)
        assertTrue(jsLocaleCompare("max_reps", "max_volume") < 0)
        assertTrue(jsLocaleCompare("max_volume", "max_weight") < 0)
        assertTrue(compareCodeUnits("\uD83D\uDE00", "\uFFFF") < 0)
    }
}
