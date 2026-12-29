package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.util.jsToNumber

@Immutable
enum class NumericKind { Integer, Decimal }

private val INTEGER_DRAFT_PATTERN = Regex("^\\d*$")
private val DECIMAL_DRAFT_PATTERN = Regex("^\\d*(?:[.,]\\d*)?$")

/**
 * A numeric text field that preserves transient editing text such as "3." while exposing only
 * parsed numeric values to its parent. Port of `NumericTextInput.tsx`:
 *  - text that cannot become a number of this [kind] is rejected without being displayed;
 *  - `,` is accepted as a decimal separator and normalised;
 *  - [onValueChange] fires only when the parsed value actually changes;
 *  - an authoritative [value] change that the current draft does not represent replaces the draft;
 *  - blur drops the draft so the field shows the canonical formatting of [value].
 */
@Composable
fun NumericTextInput(
    value: Double?,
    kind: NumericKind,
    onValueChange: (Double?) -> Unit,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    placeholderColor: Color = Color.Unspecified,
    background: Color = Color.Transparent,
    shape: Shape = RectangleShape,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    contentDescription: String? = null,
    testTag: String? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
    resetKey: Int = 0,
) {
    // Saveable so half-typed text such as "80." is still there when the screen is recreated after
    // another screen was on top of it (navigation restores saveable state for the entry).
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    var blurPending by remember { mutableStateOf(false) }
    var previousValue by remember { mutableStateOf(value) }
    var wasFocused by remember { mutableStateOf(false) }

    // Mirrors the RN effect: when the parent changes the value to something the draft does not
    // already represent, the draft is replaced by the canonical text.
    LaunchedEffect(value) {
        if (previousValue == value) return@LaunchedEffect
        previousValue = value
        val current = draft
        if (current != null && !draftRepresentsValue(current, value)) draft = formatNumericValue(value)
    }

    // A rejected edit can put the old value back before the new one was ever composed. [value] then
    // never appears to change, so the parent changes [resetKey] to drop the rejected text.
    var previousResetKey by remember { mutableIntStateOf(resetKey) }
    LaunchedEffect(resetKey) {
        if (previousResetKey == resetKey) return@LaunchedEffect
        previousResetKey = resetKey
        if (draft != null) draft = formatNumericValue(value)
    }

    // Blur drops the draft one recomposition later, not in the focus callback: when the field
    // leaves the screen while focused it also reports "lost focus", and the draft must survive that
    // so it can be saved with the screen's state. A real blur keeps the composable alive, so this runs.
    LaunchedEffect(blurPending) {
        if (blurPending) {
            blurPending = false
            draft = null
        }
    }

    val text = draft ?: formatNumericValue(value)

    BasicTextField(
        value = text,
        onValueChange = { next ->
            if (isPotentialNumericValue(next, kind)) {
                draft = next
                val parsed = parseNumericDraft(next)
                if (parsed != value) onValueChange(parsed)
            }
        },
        modifier = modifier
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .background(background, shape)
            .padding(contentPadding)
            .keyboardInputBottomOffset()
            .onFocusChanged { state ->
                val focused = state.isFocused
                if (focused != wasFocused) {
                    wasFocused = focused
                    if (focused) {
                        blurPending = false
                        draft = formatNumericValue(value)
                    } else {
                        blurPending = true
                    }
                    onFocusChange?.invoke(focused)
                }
            }
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        enabled = enabled,
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = SolidColor(textStyle.color),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (kind == NumericKind.Integer) KeyboardType.Number else KeyboardType.Decimal,
        ),
        decorationBox = { inner ->
            Box(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                contentAlignment = Alignment.CenterStart,
            ) {
                // Full width (so centred text is centred in the field) but its own height, so the
                // text sits in the vertical middle of a taller field.
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterStart,
                    propagateMinConstraints = true,
                ) {
                    if (text.isEmpty() && placeholder != null) {
                        BasicText(
                            text = placeholder,
                            style = textStyle.copy(color = placeholderColor),
                            maxLines = 1,
                        )
                    }
                    inner()
                }
            }
        },
    )
}

private fun isPotentialNumericValue(value: String, kind: NumericKind): Boolean =
    (if (kind == NumericKind.Integer) INTEGER_DRAFT_PATTERN else DECIMAL_DRAFT_PATTERN).matches(value)

private fun parseNumericDraft(value: String): Double? {
    if (value == "" || value == "." || value == ",") return null
    return jsToNumber(value.replace(',', '.'))
}

private fun draftRepresentsValue(draft: String, value: Double?): Boolean = parseNumericDraft(draft) == value

private fun formatNumericValue(value: Double?): String = value?.let(::jsNumberToString) ?: ""
