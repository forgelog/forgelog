package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlert
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.HeaderLeading
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

@Composable
fun WorkoutDetailScreen(
    workoutId: String,
    onBack: () -> Unit,
) {
    val c = ForgeTheme.colors
    val services = LocalAppServices.current
    val vm = viewModel(key = "WorkoutDetail:$workoutId") { WorkoutDetailViewModel(services, workoutId) }
    val currentOnBack by rememberUpdatedState(onBack)
    LaunchedEffect(vm) { vm.start() }
    LaunchedEffect(vm) { vm.deletedEvents.collect { currentOnBack() } }

    val detail = vm.detail
    Box(Modifier.fillMaxSize().background(c.bg)) {
        if (detail != null) {
            Column(Modifier.fillMaxSize()) {
                ScreenHeader(
                    title = detail.title,
                    leading = HeaderLeading.Back,
                    onLeadingPress = onBack,
                    trailing = {
                        HeaderIconButton(
                            icon = IconName.TRASH_CAN_OUTLINE,
                            label = "Delete workout",
                            onClick = vm::confirmDelete,
                            iconSize = 20.dp,
                            variant = IconVariant.Sub,
                        )
                    },
                )
                LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "meta", contentType = "meta") {
                        ForgeText(
                            text = detail.meta,
                            color = c.sub,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                        )
                    }
                    if (detail.notes != null) {
                        item(key = "notes", contentType = "notes") {
                            ForgeText(
                                text = detail.notes,
                                color = c.fg,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                            )
                        }
                    }
                    items(detail.exercises, key = { it.key }, contentType = { "exercise" }) { exercise ->
                        ExerciseSection(exercise)
                    }
                    item(key = "inset", contentType = "inset") {
                        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                    }
                }
            }
        }
    }

    ForgeAlert(state = vm.alert, onClosed = vm::alertClosed)
}

@Composable
private fun ExerciseSection(exercise: ExerciseSectionUi) {
    val c = ForgeTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .borderTop(c.sep, 1.dp)
            // RN `borderTopWidth: 1` adds a pixel of padding on top of paddingVertical 12.
            .padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 12.dp),
    ) {
        ForgeText(text = exercise.name, color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        for (set in exercise.sets) SetRow(set)
    }
}

@Composable
private fun SetRow(set: SetRowUi) {
    val c = ForgeTheme.colors
    Row(
        Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ForgeText(text = set.index, color = c.sub, fontSize = 13.sp, modifier = Modifier.width(20.dp))
        ForgeText(text = set.text, color = c.fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (set.isPr) {
            Box(
                Modifier.background(c.asoft, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                ForgeText(text = "PR", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Box(
            Modifier
                .background(if (set.completed) c.asoft else c.fill, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            ForgeText(
                text = if (set.completed) "Done" else "Skipped",
                color = if (set.completed) c.accent else c.sub,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
