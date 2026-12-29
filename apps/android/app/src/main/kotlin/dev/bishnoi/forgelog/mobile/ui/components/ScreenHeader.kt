package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

@Immutable
enum class HeaderLeading { Close, Back }

/**
 * Port of `ScreenHeader.tsx`. Layout matches RN: 16dp side padding, `insets.top + 14` top padding,
 * 14dp bottom padding, 12dp gaps, a 1dp separator below. The leading button's touch target is
 * 40x40 (RN `hitSlop={8}` around a 24dp icon); its padding is taken out of the surrounding
 * padding so the visible layout is identical.
 */
@Composable
fun ScreenHeader(
    title: String,
    onLeadingPress: () -> Unit,
    modifier: Modifier = Modifier,
    leading: HeaderLeading = HeaderLeading.Close,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = ForgeTheme.colors
    val topInset = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .borderBottom(c.sep, 1.dp)
            .padding(PaddingValues(start = 8.dp, end = 16.dp, top = topInset + 6.dp, bottom = 6.dp + 1.dp)),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .pressable(
                    onClick = onLeadingPress,
                    label = if (leading == HeaderLeading.Close) "Close" else "Back",
                    role = null,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (leading == HeaderLeading.Close) IconName.CLOSE else IconName.ARROW_LEFT)
        }
        Spacer(Modifier.width(4.dp))
        ForgeText(
            text = title,
            color = c.fg,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        if (trailing != null) {
            // The rest of RN's 14dp: the row only has 6dp, because the leading target is 40dp tall.
            Box(Modifier.padding(vertical = 8.dp)) { trailing() }
        } else {
            Spacer(Modifier.width(24.dp))
        }
    }
}
