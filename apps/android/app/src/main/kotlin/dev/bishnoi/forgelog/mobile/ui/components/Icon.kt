package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

@Immutable
enum class IconVariant { Fg, Sub, Accent }

// Built lazily, once per glyph per process: parsing path data is the only real work and most
// screens use a handful of the 23 glyphs.
private val vectors = Array(IconName.entries.size) { index ->
    lazy(LazyThreadSafetyMode.NONE) { buildVector(IconName.entries[index]) }
}

internal val IconName.imageVector: ImageVector get() = vectors[ordinal].value

private fun buildVector(icon: IconName): ImageVector =
    ImageVector.Builder(
        name = icon.glyph,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = PathParser().parsePathString(icon.pathData).toNodes(),
        pathFillType = PathFillType.NonZero,
        fill = SolidColor(Color.Black),
    ).build()

/**
 * Port of `Icon.tsx`. [color] overrides the [variant] colour (fg / sub / accent from the theme).
 * Decorative: the owning control carries the accessibility label.
 */
@Composable
fun Icon(
    name: IconName,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    color: Color = Color.Unspecified,
    variant: IconVariant = IconVariant.Fg,
) {
    val c = ForgeTheme.colors
    val resolved = if (color != Color.Unspecified) {
        color
    } else {
        when (variant) {
            IconVariant.Accent -> c.accent
            IconVariant.Sub -> c.sub
            IconVariant.Fg -> c.fg
        }
    }
    Image(
        painter = rememberVectorPainter(name.imageVector),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(resolved),
    )
}
