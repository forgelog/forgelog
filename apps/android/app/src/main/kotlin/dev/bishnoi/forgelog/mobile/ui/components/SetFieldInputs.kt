package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import dev.bishnoi.forgelog.core.domain.ExerciseTypeFieldDescriptor
import dev.bishnoi.forgelog.core.domain.FieldParser
import dev.bishnoi.forgelog.core.domain.SetFieldKey
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

/**
 * Port of `SetFieldInputs.tsx`: one [NumericTextInput] per field descriptor.
 *
 * [inputModifier] / [inputTextStyle] / [inputShape] are the RN `inputStyle` (size, radius, font,
 * alignment); colours come from the theme. Without [containerModifier] the inputs are emitted
 * straight into the caller's layout (so `Modifier.weight(1f)` created in the caller's RowScope
 * can be passed as [inputModifier]); with it they are wrapped in a row with an 8dp gap.
 */
@Composable
fun SetFieldInputs(
    fields: List<ExerciseTypeFieldDescriptor>,
    inputModifier: Modifier,
    inputTextStyle: TextStyle,
    inputShape: Shape,
    valueForField: (SetFieldKey) -> Double?,
    onChangeField: (ExerciseTypeFieldDescriptor, String) -> Unit,
    contentDescriptionForField: (ExerciseTypeFieldDescriptor) -> String,
    testTagForField: (SetFieldKey) -> String,
    editable: Boolean = true,
    containerModifier: Modifier? = null,
    resetKey: Int = 0,
) {
    val c = ForgeTheme.colors
    val style = inputTextStyle.copy(color = c.fg)

    @Composable
    fun Inputs() {
        for (field in fields) {
            key(field.key) {
                NumericTextInput(
                    value = valueForField(field.key),
                    kind = if (field.parser == FieldParser.INTEGER) NumericKind.Integer else NumericKind.Decimal,
                    onValueChange = { next -> onChangeField(field, next?.let(::jsNumberToString) ?: "") },
                    textStyle = style,
                    modifier = inputModifier,
                    background = c.fill,
                    shape = inputShape,
                    placeholder = field.placeholder,
                    placeholderColor = c.sub,
                    enabled = editable,
                    contentDescription = contentDescriptionForField(field),
                    testTag = testTagForField(field.key),
                    resetKey = resetKey,
                )
            }
        }
    }

    if (containerModifier != null) {
        Row(containerModifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Inputs() }
    } else {
        Inputs()
    }
}
