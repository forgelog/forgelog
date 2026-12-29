package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.mobile.ui.components.Card
import dev.bishnoi.forgelog.mobile.ui.components.Chip
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.HeaderLeading
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeMode

private val THEME_OPTIONS = listOf(
    ThemeMode.System to "System",
    ThemeMode.Light to "Light",
    ThemeMode.Dark to "Dark",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onEditProfile: () -> Unit,
) {
    val c = ForgeTheme.colors
    val theme = ForgeTheme.controller

    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenHeader(title = "Settings", leading = HeaderLeading.Back, onLeadingPress = onBack)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp)) {
            SettingsSectionTitle("Account")
            // `paddingVertical: 0` on the card: the rows bring their own 10dp.
            Card(Modifier.fillMaxWidth(), contentPadding = 0.dp) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressable(onClick = onEditProfile, label = "Edit profile")
                        .heightIn(min = 58.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(IconName.ACCOUNT, size = 20.dp, variant = IconVariant.Sub)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ForgeText(text = "Profile", color = c.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        ForgeText(text = "Name and body details", color = c.sub, fontSize = 13.sp)
                    }
                    Icon(IconName.CHEVRON_RIGHT, size = 20.dp, variant = IconVariant.Sub)
                }
            }

            SettingsSectionTitle("Preferences")
            Card(Modifier.fillMaxWidth(), contentPadding = 0.dp) {
                FlowRow(
                    Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(IconName.THEME_LIGHT_DARK, size = 20.dp, variant = IconVariant.Sub)
                    ForgeText(text = "Theme", color = c.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    // `marginLeft: 'auto'`: the options take the rest of the line, right-aligned.
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for ((mode, label) in THEME_OPTIONS) {
                                Chip(
                                    label = label,
                                    selected = theme.themeMode == mode,
                                    onPress = { theme.setThemeMode(mode) },
                                    accessibilityLabel = "Use $label theme",
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

@Composable
private fun SettingsSectionTitle(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.fg,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
    )
}
