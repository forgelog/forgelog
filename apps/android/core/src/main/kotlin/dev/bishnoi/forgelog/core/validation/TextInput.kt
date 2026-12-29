package dev.bishnoi.forgelog.core.validation

import dev.bishnoi.forgelog.core.util.jsTrim

/** Name-like fields (profile name, routine name): short, single line. */
const val NAME_MAX_LENGTH: Int = 100

/** Notes-like fields (routine notes): longer, free-form, multiline. */
const val NOTES_MAX_LENGTH: Int = 1000

private fun isControl(c: Char): Boolean = c in '\u0000'..'\u001F' || c == '\u007F'

/**
 * Strips control chars (incl. DEL), except `\n` when [multiline], then trims
 * (JS `trim` whitespace set).
 */
fun sanitizeText(value: String, multiline: Boolean = false): String {
    val stripped = buildString(value.length) {
        for (c in value) {
            if (isControl(c) && !(multiline && c == '\n')) continue
            append(c)
        }
    }
    return jsTrim(stripped)
}

data class ValidateTextOptions(
    val maxLength: Int,
    val fieldLabel: String,
    val required: Boolean = false,
    val multiline: Boolean = false,
)

data class ValidateTextResult(
    val value: String,
    val error: String?,
)

fun validateText(value: String, opts: ValidateTextOptions): ValidateTextResult {
    val sanitized = sanitizeText(value, opts.multiline)

    if (opts.required && sanitized.isEmpty()) {
        return ValidateTextResult(sanitized, "${opts.fieldLabel} is required.")
    }

    if (sanitized.length > opts.maxLength) {
        return ValidateTextResult(
            sanitized,
            "${opts.fieldLabel} must be ${opts.maxLength} characters or fewer.",
        )
    }

    return ValidateTextResult(sanitized, null)
}
