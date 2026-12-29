package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

@Immutable
enum class PillButtonVariant { Filled, Outlined, Dark }

private val PillShape = RoundedCornerShape(percent = 50)

/** Port of `PillButton.tsx`. Disabled = 50% opacity and not clickable; there is no pressed style. */
@Composable
fun PillButton(
    label: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    variant: PillButtonVariant = PillButtonVariant.Filled,
    icon: (@Composable () -> Unit)? = null,
    disabled: Boolean = false,
    accessibilityLabel: String? = null,
    testTag: String? = null,
) {
    val c = ForgeTheme.colors
    val background = when (variant) {
        PillButtonVariant.Filled -> c.accent
        PillButtonVariant.Dark -> c.fg
        PillButtonVariant.Outlined -> Color.Transparent
    }
    val borderColor = if (variant == PillButtonVariant.Outlined) c.chipbd else background
    val textColor = when (variant) {
        PillButtonVariant.Outlined -> c.fg
        PillButtonVariant.Dark -> c.bg
        PillButtonVariant.Filled -> Color.White
    }

    Row(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .alpha(if (disabled) 0.5f else 1f)
            .background(background, PillShape)
            .border(BorderStroke(1.dp, borderColor), PillShape)
            .pressable(onClick = onPress, label = accessibilityLabel ?: label, enabled = !disabled)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.invoke()
        ForgeText(text = label, color = textColor, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}
