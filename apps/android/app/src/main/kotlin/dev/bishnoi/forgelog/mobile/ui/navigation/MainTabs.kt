package dev.bishnoi.forgelog.mobile.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private fun MainTab.icon(): IconName = when (this) {
    MainTab.Workout -> IconName.DUMBBELL
    MainTab.History -> IconName.HISTORY
    MainTab.Profile -> IconName.ACCOUNT
}

/**
 * Port of `MainTabs.tsx`: three tabs, no header, accent / sub tint, `bar` background with a `sep`
 * top border. Like react-navigation's bottom tabs, each visited tab keeps its state while it is
 * hidden, and Back from another tab returns to the first tab before leaving the app.
 */
@Composable
fun MainTabs(
    workout: @Composable () -> Unit,
    history: @Composable () -> Unit,
    profile: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }
    val selected = MainTab.entries[selectedIndex]
    val stateHolder = rememberSaveableStateHolder()

    BackHandler(enabled = selected != MainTab.Workout) { selectedIndex = 0 }

    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            stateHolder.SaveableStateProvider(selected.name) {
                when (selected) {
                    MainTab.Workout -> workout()
                    MainTab.History -> history()
                    MainTab.Profile -> profile()
                }
            }
        }
        MainTabBar(selected = selected, onSelect = { selectedIndex = it.ordinal })
    }
}

@Composable
private fun MainTabBar(selected: MainTab, onSelect: (MainTab) -> Unit) {
    val c = ForgeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.bar)
            .borderTop(c.sep, 1.dp)
            .navigationBarsPadding()
            .height(49.dp),
    ) {
        for (tab in MainTab.entries) {
            val isSelected = tab == selected
            val tint = if (isSelected) c.accent else c.sub
            val interaction = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .selectable(
                        selected = isSelected,
                        interactionSource = interaction,
                        indication = ripple(bounded = false),
                        role = Role.Tab,
                        onClick = { onSelect(tab) },
                    )
                    .padding(5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(tab.icon(), size = 25.dp, color = tint)
                ForgeText(text = tab.label, color = tint, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
