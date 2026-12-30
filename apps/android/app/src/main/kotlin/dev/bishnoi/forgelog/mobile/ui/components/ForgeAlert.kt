package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

@Immutable
data class ForgeAlertButton(val text: String, val destructive: Boolean = false, val onPress: () -> Unit = {})

/** One `Alert.alert(title, message, buttons)` call. No buttons means a single "OK", as in RN. */
@Immutable
data class ForgeAlertState(
    val title: String,
    val message: String? = null,
    val buttons: List<ForgeAlertButton> = listOf(ForgeAlertButton("OK")),
)

/**
 * Port of RN `Alert` on Android: only a button closes it (`cancelable` defaults to false there).
 * [onClosed] must clear the state; it runs before the pressed button's action, so that action may
 * show another alert.
 */
@Composable
fun ForgeAlert(state: ForgeAlertState?, onClosed: () -> Unit) {
    if (state == null) return
    val c = ForgeTheme.colors
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        modifier = Modifier.testTagsAsResourceIds(),
        containerColor = c.card,
        titleContentColor = c.fg,
        textContentColor = c.sub,
        title = { Text(state.title, fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = state.message?.let { { Text(it, fontSize = 15.sp) } },
        confirmButton = {
            // Wraps, because three buttons do not fit next to each other on a narrow phone.
            FlowRow(horizontalArrangement = Arrangement.End) {
                for (button in state.buttons) {
                    TextButton(onClick = { onClosed(); button.onPress() }) {
                        Text(button.text, color = if (button.destructive) c.danger else c.accent)
                    }
                }
            }
        },
    )
}
