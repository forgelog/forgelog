package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextStyle
import dev.bishnoi.forgelog.core.domain.ExerciseType
import dev.bishnoi.forgelog.core.domain.ExerciseTypeFieldDescriptor
import dev.bishnoi.forgelog.core.domain.ParsedNumber
import dev.bishnoi.forgelog.core.domain.SetFieldKey
import dev.bishnoi.forgelog.core.domain.fieldsForExerciseType
import dev.bishnoi.forgelog.core.domain.parseSetFieldValue
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val fields: List<ExerciseTypeFieldDescriptor> = listOf(
    fieldsForExerciseType(ExerciseType.WEIGHT_REPS)[0],
    fieldsForExerciseType(ExerciseType.WEIGHT_REPS)[1],
    fieldsForExerciseType(ExerciseType.DURATION)[0],
    fieldsForExerciseType(ExerciseType.WEIGHT_DISTANCE)[1],
)

@RunWith(RobolectricTestRunner::class)
class SetFieldInputsTest {
    @get:Rule
    val rule = createComposeRule()

    private var focusManager: FocusManager? = null

    @Composable
    private fun Harness() {
        var values by remember {
            mutableStateOf<Map<SetFieldKey, Double?>>(SetFieldKey.entries.associateWith { null })
        }
        focusManager = LocalFocusManager.current
        SetFieldInputs(
            fields = fields,
            inputModifier = Modifier,
            inputTextStyle = TextStyle.Default,
            inputShape = RectangleShape,
            valueForField = { values.getValue(it) },
            onChangeField = { field, raw ->
                when (val parsed = parseSetFieldValue(field, raw)) {
                    ParsedNumber.Rejected -> Unit
                    ParsedNumber.Cleared -> values = values + (field.key to null)
                    is ParsedNumber.Value -> values = values + (field.key to parsed.value)
                }
            },
            contentDescriptionForField = { it.inputLabel },
            testTagForField = { "set-${it.name.lowercase()}" },
        )
    }

    private fun enterKeySequence(tag: String, values: List<String>) {
        rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
        for (value in values) {
            rule.onNodeWithTag(tag).performTextReplacement(value)
            rule.waitForIdle()
            rule.onNodeWithTag(tag).assertTextEquals(value)
        }
    }

    private fun preservesDecimalEditing(field: String, expected: String) {
        rule.setContent { ForgeTheme(FakeThemeStore) { Harness() } }
        val tag = "set-$field"

        enterKeySequence(tag, listOf(expected.take(1), "${expected[0]}.", expected))

        rule.onNodeWithTag(tag).assertTextEquals(expected)
        rule.runOnIdle { focusManager!!.clearFocus() }
        rule.waitForIdle()
        rule.onNodeWithTag(tag).assertTextEquals(expected)
    }

    private fun rejectsDecimalText(field: String, integer: String) {
        rule.setContent { ForgeTheme(FakeThemeStore) { Harness() } }
        val tag = "set-$field"

        enterKeySequence(tag, listOf(integer))
        rule.onNodeWithTag(tag).performTextReplacement("$integer.")
        rule.waitForIdle()
        rule.onNodeWithTag(tag).assertTextEquals(integer)

        rule.onNodeWithTag(tag).performTextReplacement("$integer.5")
        rule.waitForIdle()
        rule.onNodeWithTag(tag).assertTextEquals(integer)
    }

    @Test
    fun `preserves decimal editing for weight`() = preservesDecimalEditing("weight", "3.5")

    @Test
    fun `preserves decimal editing for distance`() = preservesDecimalEditing("distance", "7.5")

    @Test
    fun `rejects decimal text immediately for reps`() = rejectsDecimalText("reps", "4")

    @Test
    fun `rejects decimal text immediately for duration`() = rejectsDecimalText("duration", "5")
}
