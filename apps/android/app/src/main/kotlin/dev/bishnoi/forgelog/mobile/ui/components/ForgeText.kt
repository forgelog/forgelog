package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

private val WithFontPadding = PlatformTextStyle(includeFontPadding = true)

/**
 * Thin wrapper over [BasicText] mirroring the RN `<Text style={{fontSize, fontWeight, color}}>`
 * surface: no theme typography, only the properties the RN styles set.
 */
@Composable
fun ForgeText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign = TextAlign.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    tabularNums: Boolean = false,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            lineHeight = lineHeight,
            textAlign = textAlign,
            fontFeatureSettings = if (tabularNums) "tnum" else null,
            // RN keeps Android's font padding, which makes lines slightly taller; Compose drops it.
            // An explicit line height is exact in RN, so those lines get no padding.
            platformStyle = if (lineHeight == TextUnit.Unspecified) WithFontPadding else null,
        ),
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        maxLines = maxLines,
    )
}

/** RN `textTransform: 'capitalize'`: upper-cases the first letter of every word, leaves the rest. */
fun capitalizeWords(text: String): String {
    if (text.isEmpty()) return text
    val out = StringBuilder(text.length)
    var startOfWord = true
    for (ch in text) {
        out.append(if (startOfWord && ch.isLetter()) ch.uppercaseChar() else ch)
        startOfWord = ch.isWhitespace()
    }
    return out.toString()
}
