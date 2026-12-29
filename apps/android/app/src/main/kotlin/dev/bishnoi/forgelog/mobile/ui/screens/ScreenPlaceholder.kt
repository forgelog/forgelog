package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

/** Stand-in body for screens that the next stage ports. */
@Composable
internal fun ScreenPlaceholder(name: String, text: String = name) {
    val c = ForgeTheme.colors
    Box(Modifier.fillMaxSize().testTag("screen-$name"), contentAlignment = Alignment.Center) {
        ForgeText(text = text, color = c.fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}
