package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val CompletedShape = RoundedCornerShape(10.dp)

/** Port of `SetRow.tsx`: set index, a flexible row of [fields], optional [trailing] controls. */
@Composable
fun SetRow(
    index: Int,
    fields: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    completed: Boolean = false,
) {
    val c = ForgeTheme.colors
    Row(
        modifier = modifier
            .background(if (completed) c.asoft else Color.Transparent, CompletedShape)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ForgeText(
            text = index.toString(),
            color = c.sub,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(26.dp),
        )
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = fields,
        )
        trailing?.invoke(this)
    }
}
