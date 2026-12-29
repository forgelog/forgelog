package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.HeaderLeading
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.borderBottom
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val ImageShape = RoundedCornerShape(12.dp)
private val PrBadgeShape = RoundedCornerShape(10.dp)

/** Port of `ExerciseDetailScreen.tsx`: About / History tabs for one exercise. */
@Composable
fun ExerciseDetailScreen(
    exerciseId: String,
    onBack: () -> Unit,
) {
    val services = LocalAppServices.current
    val vm = viewModel { ExerciseDetailViewModel(services, exerciseId) }
    val state by vm.state.collectAsState()
    val c = ForgeTheme.colors

    if (!state.loaded) {
        Box(Modifier.fillMaxSize().background(c.bg), contentAlignment = Alignment.Center) {
            Message("Loading exercise...", Modifier)
        }
        return
    }

    val about = state.about
    if (state.loadError != null || about == null) {
        Column(Modifier.fillMaxSize().background(c.bg)) {
            ScreenHeader(title = "Exercise", leading = HeaderLeading.Back, onLeadingPress = onBack)
            Message(state.loadError ?: "Exercise not found.", Modifier.padding(top = 24.dp))
        }
        return
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenHeader(title = about.name, leading = HeaderLeading.Back, onLeadingPress = onBack)
        Row(Modifier.fillMaxWidth().borderBottom(c.sep, 1.dp)) {
            TabButton("About", state.tab == ExerciseDetailTab.About, { vm.selectTab(ExerciseDetailTab.About) }, Modifier.weight(1f))
            TabButton("History", state.tab == ExerciseDetailTab.History, { vm.selectTab(ExerciseDetailTab.History) }, Modifier.weight(1f))
        }
        when (state.tab) {
            ExerciseDetailTab.About -> AboutTab(about)
            ExerciseDetailTab.History -> HistoryTab(state.history, state.historyLoadFailed)
        }
    }
}

@Composable
private fun Message(text: String, modifier: Modifier) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
}

@Composable
private fun TabButton(label: String, active: Boolean, onPress: () -> Unit, modifier: Modifier) {
    val c = ForgeTheme.colors
    Box(
        modifier = modifier
            .pressable(onClick = onPress, label = "$label tab", role = Role.Tab)
            .semantics { selected = active }
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        ForgeText(
            text = label,
            color = if (active) c.accent else c.sub,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        if (active) {
            // RN: absolute underline at bottom -1, covering the tab bar's separator.
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(c.accent),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    BasicText(
        text = text,
        style = TextStyle(
            color = ForgeTheme.colors.sub,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        ),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    val c = ForgeTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ForgeText(text = label, color = c.sub, fontSize = 14.sp)
        ForgeText(text = value, color = c.fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun AboutTab(about: ExerciseAboutUi) {
    val c = ForgeTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (about.images.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp)) {
                for (url in about.images) {
                    ExerciseImage(
                        url = url,
                        targetPx = 480,
                        shape = ImageShape,
                        placeholder = c.fill,
                        modifier = Modifier.padding(end = 12.dp).size(160.dp),
                    )
                }
            }
        }

        ForgeText(
            text = about.name,
            color = c.fg,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )

        SectionTitle("MUSCLES WORKED")
        InfoRow("Primary", about.primaryMuscle)
        if (about.secondaryMuscles != null) InfoRow("Secondary", about.secondaryMuscles)
        InfoRow("Equipment", about.equipment)

        if (about.instructions.isNotEmpty()) {
            SectionTitle("INSTRUCTIONS")
            for (step in about.instructions) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(24.dp).background(c.asoft, CircleShape), contentAlignment = Alignment.Center) {
                        ForgeText(text = step.number.toString(), color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    ForgeText(
                        text = step.text,
                        color = c.fg,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryTab(history: List<HistoryEntryUi>, loadFailed: Boolean) {
    if (loadFailed) {
        Message("Could not load exercise history.", Modifier.padding(top = 24.dp))
        return
    }
    if (history.isEmpty()) {
        Message("No exercise history yet.", Modifier.padding(top = 24.dp))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(history, key = { _, entry -> entry.workoutId }, contentType = { _, _ -> "entry" }) { index, entry ->
            HistoryEntry(entry, showSeparator = index > 0)
        }
    }
}

@Composable
private fun HistoryEntry(entry: HistoryEntryUi, showSeparator: Boolean) {
    val c = ForgeTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (showSeparator) Modifier.borderTop(c.sep, 1.dp) else Modifier)
            .padding(16.dp),
    ) {
        ForgeText(text = entry.workoutName, color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        ForgeText(
            text = entry.dateText,
            color = c.accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        for (set in entry.sets) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ForgeText(text = set.number.toString(), color = c.sub, fontSize = 13.sp, modifier = Modifier.width(20.dp))
                ForgeText(text = set.text, color = c.fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
                if (set.isRecord) {
                    Box(Modifier.background(c.asoft, PrBadgeShape).padding(horizontal = 8.dp, vertical = 3.dp)) {
                        ForgeText(text = "PR", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
