package dev.bishnoi.forgelog.core.validation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TextInputTest {
    // sanitizeText

    @Test
    fun `sanitizeText - trims leading and trailing whitespace`() {
        assertEquals("hello", sanitizeText("  hello  "))
    }

    @Test
    fun `sanitizeText - strips control characters`() {
        assertEquals("abcd", sanitizeText("a\u0000b\u001Fc\u007Fd"))
    }

    @Test
    fun `sanitizeText - strips newlines by default (single-line mode)`() {
        assertEquals("line1line2", sanitizeText("line1\nline2"))
    }

    @Test
    fun `sanitizeText - keeps newlines when multiline is true`() {
        assertEquals("line1\nline2", sanitizeText("line1\nline2", true))
    }

    @Test
    fun `sanitizeText - still strips other control chars when multiline is true`() {
        assertEquals("a\nb", sanitizeText("a\u0000\nb", true))
    }

    @Test
    fun `sanitizeText - strips carriage returns even in multiline mode`() {
        assertEquals("line1\nline2line3", sanitizeText("line1\r\nline2\rline3", true))
    }

    // validateText

    @Test
    fun `validateText - valid input returns trimmed value with no error`() {
        val result = validateText("  Push Day  ", ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Name"))
        assertEquals(ValidateTextResult("Push Day", null), result)
    }

    @Test
    fun `validateText - empty string with required true errors`() {
        val result = validateText(
            "",
            ValidateTextOptions(maxLength = NAME_MAX_LENGTH, required = true, fieldLabel = "Routine name"),
        )
        assertEquals("Routine name is required.", result.error)
    }

    @Test
    fun `validateText - whitespace-only value is treated as empty when required`() {
        val result = validateText(
            "   ",
            ValidateTextOptions(maxLength = NAME_MAX_LENGTH, required = true, fieldLabel = "Routine name"),
        )
        assertEquals("Routine name is required.", result.error)
        assertEquals("", result.value)
    }

    @Test
    fun `validateText - empty value is fine when not required`() {
        val result = validateText("", ValidateTextOptions(maxLength = NOTES_MAX_LENGTH, fieldLabel = "Notes"))
        assertEquals(ValidateTextResult("", null), result)
    }

    @Test
    fun `validateText - value over max length errors`() {
        val long = "a".repeat(NAME_MAX_LENGTH + 1)
        val result = validateText(long, ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Name"))
        assertEquals("Name must be $NAME_MAX_LENGTH characters or fewer.", result.error)
    }

    @Test
    fun `validateText - value exactly at max length is valid`() {
        val exact = "a".repeat(NAME_MAX_LENGTH)
        val result = validateText(exact, ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Name"))
        assertNull(result.error)
        assertEquals(exact, result.value)
    }

    @Test
    fun `validateText - strips control characters before validating`() {
        val result = validateText("Push\u0000Day", ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Name"))
        assertEquals("PushDay", result.value)
        assertNull(result.error)
    }

    @Test
    fun `validateText - single-line fields strip embedded newlines`() {
        val result = validateText("Push\nDay", ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Name"))
        assertEquals("PushDay", result.value)
    }

    @Test
    fun `validateText - multiline fields keep embedded newlines`() {
        val result = validateText(
            "Line one\nLine two",
            ValidateTextOptions(maxLength = NOTES_MAX_LENGTH, fieldLabel = "Notes", multiline = true),
        )
        assertEquals("Line one\nLine two", result.value)
        assertNull(result.error)
    }
}
