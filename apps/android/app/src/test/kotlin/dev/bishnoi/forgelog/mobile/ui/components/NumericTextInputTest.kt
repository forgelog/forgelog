package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextStyle
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NumericTextInputTest {
    @get:Rule
    val rule = createComposeRule()

    private var focusManager: FocusManager? = null
    private val published = mutableListOf<Double?>()

    @Composable
    private fun Harness(initialValue: Double?, kind: NumericKind) {
        var value by remember { mutableStateOf(initialValue) }
        focusManager = LocalFocusManager.current
        NumericTextInput(
            value = value,
            kind = kind,
            onValueChange = { next ->
                published += next
                value = next
            },
            textStyle = TextStyle.Default,
            contentDescription = "Numeric value",
        )
    }

    private fun input() = rule.onNodeWithContentDescription("Numeric value")

    private fun focus() {
        input().performClick()
        rule.waitForIdle()
    }

    private fun blur() {
        rule.runOnIdle { focusManager!!.clearFocus() }
        rule.waitForIdle()
    }

    private fun type(text: String) {
        input().performTextReplacement(text)
        rule.waitForIdle()
    }

    @Test
    fun `preserves a decimal separator while publishing only changed numeric values`() {
        rule.setContent { ForgeTheme(FakeThemeStore) { Harness(3.0, NumericKind.Decimal) } }

        focus()
        type("3.")
        input().assertTextEquals("3.")
        assertEquals(emptyList<Double?>(), published)

        type("3.5")
        input().assertTextEquals("3.5")
        assertEquals(listOf<Double?>(3.5), published)

        blur()
        input().assertTextEquals("3.5")
    }

    @Test
    fun `publishes the numeric value when text with a trailing separator is pasted`() {
        rule.setContent { ForgeTheme(FakeThemeStore) { Harness(null, NumericKind.Decimal) } }

        focus()
        type("7.")

        input().assertTextEquals("7.")
        assertEquals(listOf<Double?>(7.0), published)

        blur()
        input().assertTextEquals("7")
    }

    @Test
    fun `normalizes a comma decimal while preserving it during editing`() {
        rule.setContent { ForgeTheme(FakeThemeStore) { Harness(null, NumericKind.Decimal) } }

        focus()
        type("3,5")

        input().assertTextEquals("3,5")
        assertEquals(listOf<Double?>(3.5), published)

        blur()
        input().assertTextEquals("3.5")
    }

    @Test
    fun `rejects decimal text for integer fields without displaying it`() {
        rule.setContent { ForgeTheme(FakeThemeStore) { Harness(4.0, NumericKind.Integer) } }

        focus()
        type("4.")
        input().assertTextEquals("4")

        type("4.5")
        input().assertTextEquals("4")
        assertEquals(emptyList<Double?>(), published)
    }

    @Test
    fun `publishes null when the field is cleared`() {
        rule.setContent { ForgeTheme(FakeThemeStore) { Harness(4.0, NumericKind.Integer) } }

        focus()
        type("")

        input().assertTextEquals("")
        assertEquals(listOf<Double?>(null), published)
    }

    @Test
    fun `drops rejected text when the parent restores the old value at once`() {
        var resetKey by mutableStateOf(0)
        rule.setContent {
            ForgeTheme(FakeThemeStore) {
                NumericTextInput(
                    value = 50.0,
                    kind = NumericKind.Decimal,
                    // Rejected before the new value was ever shown: only the key tells the field.
                    onValueChange = { resetKey++ },
                    textStyle = TextStyle.Default,
                    contentDescription = "Numeric value",
                    resetKey = resetKey,
                )
            }
        }

        focus()
        type("60")

        input().assertTextEquals("50")
    }

    @Test
    fun `shows an authoritative value change while focused`() {
        var external by mutableStateOf(3.0)
        rule.setContent {
            ForgeTheme(FakeThemeStore) {
                NumericTextInput(
                    value = external,
                    kind = NumericKind.Decimal,
                    onValueChange = {},
                    textStyle = TextStyle.Default,
                    contentDescription = "Numeric value",
                )
            }
        }

        focus()
        type("3.5")
        input().assertTextEquals("3.5")

        external = 2.0
        rule.waitForIdle()

        input().assertTextEquals("2")
    }
}
