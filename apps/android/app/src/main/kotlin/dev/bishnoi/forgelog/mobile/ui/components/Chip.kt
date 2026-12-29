package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val ChipShape = RoundedCornerShape(16.dp)

/** Port of `Chip.tsx`. */
@Composable
fun Chip(
    label: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    disabled: Boolean = false,
    showCheck: Boolean = false,
    accessibilityLabel: String? = null,
    testTag: String? = null,
) {
    val c = ForgeTheme.colors
    val displayLabel = remember(label) { capitalizeWords(label) }

    Row(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .alpha(if (disabled) 0.5f else 1f)
            .background(if (selected) c.asoft else androidx.compose.ui.graphics.Color.Transparent, ChipShape)
            .border(BorderStroke(1.dp, if (selected) c.accent else c.chipbd), ChipShape)
            .pressable(onClick = onPress, label = accessibilityLabel ?: label, enabled = !disabled)
            .semantics { this.selected = selected }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected && showCheck) Icon(IconName.CHECK, size = 14.dp, variant = IconVariant.Accent)
        ForgeText(
            text = displayLabel,
            color = if (selected) c.accent else c.fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
