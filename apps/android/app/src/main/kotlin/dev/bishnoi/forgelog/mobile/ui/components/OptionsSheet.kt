package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val CancelShape = RoundedCornerShape(14.dp)

/** Port of `OptionsSheet`: titled bottom sheet whose body is [content] (actions + cancel). */
@Composable
fun OptionsSheet(
    title: String,
    testTag: String,
    onClosed: () -> Unit,
    closing: Boolean = false,
    enablePanDownToClose: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = ForgeTheme.colors
    ForgeBottomSheet(closing = closing, enablePanDownToClose = enablePanDownToClose, onClosed = onClosed) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp)
                .navigationBarsPadding(),
        ) {
            Column(Modifier.testTag(testTag)) {
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ForgeText(
                        text = title,
                        color = c.fg,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
                content()
            }
        }
    }
}

/** Port of `OptionsSheetAction`: icon + label row with a top separator. */
@Composable
fun OptionsSheetAction(
    label: String,
    icon: IconName,
    onPress: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    accessibilityLabel: String = label,
) {
    val c = ForgeTheme.colors
    val color = if (destructive) c.danger else c.fg
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .borderTop(c.sep, 1.dp)
            .pressable(onClick = onPress, label = accessibilityLabel)
            .heightIn(min = 52.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, size = 20.dp, color = color)
        ForgeText(text = label, color = color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Port of `OptionsSheetCancel`: filled cancel button, 48dp min height. */
@Composable
fun OptionsSheetCancel(
    onPress: () -> Unit,
    accessibilityLabel: String,
    modifier: Modifier = Modifier,
    label: String = "Cancel",
) {
    val c = ForgeTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 8.dp)
            .background(c.fill, CancelShape)
            .pressable(onClick = onPress, label = accessibilityLabel)
            .heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        ForgeText(text = label, color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}
