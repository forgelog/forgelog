package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.HeaderLeading
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

/** Read-only routine view (port of `RoutineDetailScreen.tsx`). */
@Composable
fun RoutineDetailScreen(
    routineId: String,
    onBack: () -> Unit,
) {
    val services = LocalAppServices.current
    val vm = viewModel(key = "routine-detail-$routineId") { RoutineDetailViewModel(services, routineId) }
    val state by vm.state.collectAsState()
    val c = ForgeTheme.colors

    Column(Modifier.fillMaxSize().background(c.bg)) {
        when (val current = state) {
            RoutineDetailState.Loading -> {
                ScreenHeader(title = "Routine", leading = HeaderLeading.Back, onLeadingPress = onBack)
                CenteredMessage("Loading routine...")
            }
            is RoutineDetailState.Failed -> {
                ScreenHeader(title = "Routine", leading = HeaderLeading.Back, onLeadingPress = onBack)
                CenteredMessage(current.message)
            }
            is RoutineDetailState.Loaded -> {
                ScreenHeader(title = current.detail.name, leading = HeaderLeading.Back, onLeadingPress = onBack)
                RoutineDetailBody(current.detail, vm)
            }
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    )
}

@Composable
private fun RoutineDetailBody(detail: RoutineDetailUi, vm: RoutineDetailViewModel) {
    val c = ForgeTheme.colors
    LazyColumn(
        state = vm.listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 32.dp),
    ) {
        item(key = "summary", contentType = "summary") {
            Column {
                ForgeText(text = detail.name, color = c.fg, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                detail.notes?.let {
                    ForgeText(
                        text = it,
                        color = c.sub,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                ForgeText(
                    text = detail.summary,
                    color = c.sub,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
                )
            }
        }
        if (detail.exercises.isEmpty()) {
            item(key = "empty", contentType = "empty") { CenteredMessage("No exercises in this routine.") }
        }
        items(detail.exercises, key = { it.id }, contentType = { "exercise" }) { exercise ->
            Column(Modifier.fillMaxWidth().borderTop(c.sep, 1.dp).padding(top = 15.dp, bottom = 14.dp)) {
                ForgeText(
                    text = exercise.name,
                    color = c.fg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                if (exercise.sets.isEmpty()) {
                    ForgeText(
                        text = "No target sets",
                        color = c.sub,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else {
                    for (set in exercise.sets) {
                        Row(
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ForgeText(
                                text = set.index,
                                color = c.sub,
                                fontSize = 13.sp,
                                modifier = Modifier.width(20.dp),
                            )
                            ForgeText(text = set.text, color = c.fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
