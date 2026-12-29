package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private const val ALL = "All"
private val FieldShape = RoundedCornerShape(12.dp)
private val SheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
private val Scrim = Color(0x66000000) // rgba(0,0,0,0.4)

/**
 * Port of `Select.tsx`: a labelled field that opens a fade-in bottom list ("All" first, which maps
 * to `null`). Pass `Modifier.weight(1f)` for RN's `flex: 1`.
 */
@Composable
fun Select(
    label: String,
    value: String?,
    options: List<String>,
    onChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = ForgeTheme.colors
    var open by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .border(BorderStroke(1.dp, c.chipbd), FieldShape)
            .pressable(onClick = { open = true }, label = "$label filter")
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            ForgeText(
                text = label.uppercase(),
                color = c.sub,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            ForgeText(
                text = capitalizeWords(value ?: ALL),
                color = c.fg,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(IconName.CHEVRON_DOWN, size = 20.dp, variant = IconVariant.Sub)
    }

    if (open) {
        SelectDialog(
            label = label,
            value = value,
            options = options,
            onSelect = { chosen ->
                onChange(chosen)
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun SelectDialog(
    label: String,
    value: String?,
    options: List<String>,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = ForgeTheme.colors
    val allOptions = remember(options) { listOf(ALL) + options }
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        TaggedWindowRoot {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Scrim)
                    .pressable(onDismiss, role = null),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxHeight * 0.7f)
                        .background(c.card, SheetShape)
                        // The sheet swallows taps so only the scrim dismisses.
                        .pressable({}, role = null, label = null)
                        .padding(top = 16.dp, bottom = bottomInset + 16.dp),
                ) {
                    ForgeText(
                        text = label,
                        color = c.fg,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                    )
                    LazyColumn(Modifier.padding(horizontal = 20.dp)) {
                        items(allOptions, key = { it }, contentType = { "option" }) { item ->
                            val optionValue = if (item == ALL) null else item
                            val selected = value == optionValue
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pressable(
                                        onClick = { onSelect(optionValue) },
                                        label = "Select $label $item",
                                    )
                                    .semantics { this.selected = selected }
                                    .padding(vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ForgeText(text = capitalizeWords(item), color = c.fg, fontSize = 16.sp)
                                if (selected) Icon(IconName.CHECK, size = 20.dp, variant = IconVariant.Accent)
                            }
                        }
                    }
                }
            }
        }
    }
}
