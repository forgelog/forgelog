package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val CardShape = RoundedCornerShape(16.dp)

/**
 * Port of `Card.tsx` (radius 16, padding 16, `card` background). RN's `style` overrides map to
 * [modifier], [contentPadding] and [clip] (`overflow: 'hidden'`).
 */
@Composable
fun Card(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 16.dp,
    clip: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = ForgeTheme.colors
    Column(
        modifier = modifier
            .background(c.card, CardShape)
            .then(if (clip) Modifier.clip(CardShape) else Modifier)
            .padding(contentPadding),
        content = content,
    )
}
