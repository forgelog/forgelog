package dev.bishnoi.forgelog.mobile.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Port of `ColorScheme` in `src/theme/colors.ts`. Field names are kept for easy cross-reading. */
@Immutable
data class ForgeColors(
    val bg: Color,
    val card: Color,
    val fg: Color,
    val sub: Color,
    val fill: Color,
    val sep: Color,
    val accent: Color,
    val asoft: Color,
    val bar: Color,
    val pill: Color,
    val chipbd: Color,
    val danger: Color,
)

// CSS `rgba(r,g,b,.NN)` strings from the RN theme, converted to the exact ARGB bytes React
// Native produced: alpha = round(NN * 255).
val LightColors = ForgeColors(
    bg = Color(0xFFFBFBF9),
    card = Color(0xFFF1EFEC),
    fg = Color(0xFF1B1B1B),
    sub = Color(0xFF6B6B6B),
    fill = Color(0xFFECEAE7),
    sep = Color(0x12000000), // rgba(0,0,0,.07)
    accent = Color(0xFF00AA77),
    asoft = Color(0x2400AA77), // rgba(0,170,119,.14)
    bar = Color(0xFFF4F2EF),
    pill = Color(0x3300AA77), // rgba(0,170,119,.20)
    chipbd = Color(0x33000000), // rgba(0,0,0,.20)
    danger = Color(0xFFE5484D),
)

val DarkColors = ForgeColors(
    bg = Color(0xFF121212),
    card = Color(0xFF232323),
    fg = Color(0xFFEAEAEA),
    sub = Color(0xFFA1A1A1),
    fill = Color(0xFF2B2B2B),
    sep = Color(0x14FFFFFF), // rgba(255,255,255,.08)
    accent = Color(0xFF00AA77),
    asoft = Color(0x3800AA77), // rgba(0,170,119,.22)
    bar = Color(0xFF1E1E1E),
    pill = Color(0x4700AA77), // rgba(0,170,119,.28)
    chipbd = Color(0x33FFFFFF), // rgba(255,255,255,.20)
    danger = Color(0xFFE5484D),
)
