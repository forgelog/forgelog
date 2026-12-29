package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.Card
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheet
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheetAction
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheetCancel
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

/** Tab 'History'. Routine editor seeded from a workout (`sourceWorkoutId`), edit workout, workout detail. */
@Composable
fun HistoryScreen(
    onCreateRoutineFromWorkout: (String) -> Unit,
    onEditWorkout: (String) -> Unit,
    onOpenWorkoutDetail: (String) -> Unit,
) {
    val c = ForgeTheme.colors
    val services = LocalAppServices.current
    val vm = viewModel { HistoryViewModel(services) }
    FocusEffect(vm) { vm.load() }

    val state = vm.state
    val onOpenOptions = remember(vm) { { item: HistoryListItem.WorkoutRow -> vm.openOptions(item) } }

    Box(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .testTag("screen-History"),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item(key = "title", contentType = "title") {
                ForgeText(
                    text = "History",
                    color = c.fg,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
            item(key = "week", contentType = "week") { WeekStrip(state.weekDays) }

            when {
                state.loading -> item(key = "status", contentType = "status") { HistoryMessage("Loading history...") }
                state.loadFailed -> item(key = "status", contentType = "status") {
                    HistoryMessage("Could not load workout history.")
                }
                state.items.isEmpty() -> item(key = "status", contentType = "status") {
                    HistoryMessage("No finished workouts yet.")
                }
                else -> items(
                    items = state.items,
                    key = { it.key },
                    contentType = { if (it is HistoryListItem.MonthHeader) "month" else "workout" },
                ) { item ->
                    when (item) {
                        is HistoryListItem.MonthHeader -> MonthHeaderText(item.display)
                        is HistoryListItem.WorkoutRow -> WorkoutRow(item, onOpenWorkoutDetail, onOpenOptions)
                    }
                }
            }
        }
    }

    vm.sheet?.let { sheet ->
        WorkoutActionsSheet(
            sheet = sheet,
            onClose = vm::closeSheet,
            onClosed = vm::sheetClosed,
            onEditWorkout = {
                vm.sheetClosed()
                onEditWorkout(sheet.workoutId)
            },
            onSaveAsRoutine = {
                vm.sheetClosed()
                onCreateRoutineFromWorkout(sheet.workoutId)
            },
        )
    }
}

@Composable
private fun HistoryMessage(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
    )
}

@Composable
private fun WeekStrip(days: List<WeekDayUi>) {
    val c = ForgeTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        for (day in days) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ForgeText(text = day.letter, color = c.sub, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Box(
                    Modifier
                        .size(32.dp)
                        .background(if (day.hasWorkout) c.accent else c.fill, CircleShape)
                        .then(if (day.isToday) Modifier.border(2.dp, c.accent, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    ForgeText(
                        text = day.dayOfMonth,
                        color = if (day.hasWorkout) Color.White else c.sub,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun MonthHeaderText(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
    )
}

@Composable
private fun WorkoutRow(
    item: HistoryListItem.WorkoutRow,
    onOpen: (String) -> Unit,
    onOptions: (HistoryListItem.WorkoutRow) -> Unit,
) {
    val c = ForgeTheme.colors
    Card(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier
                    .weight(1f)
                    .pressable(onClick = { onOpen(item.id) }, label = "Open workout ${item.name}"),
            ) {
                ForgeText(
                    text = item.name,
                    color = c.fg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                ForgeText(
                    text = item.meta,
                    color = c.sub,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Box(
                Modifier
                    .size(32.dp)
                    .pressable(onClick = { onOptions(item) }, label = "Workout options ${item.name}"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(IconName.DOTS_VERTICAL, size = 20.dp, variant = IconVariant.Sub)
            }
        }
    }
}

@Composable
private fun WorkoutActionsSheet(
    sheet: WorkoutSheetState,
    onClose: () -> Unit,
    onClosed: () -> Unit,
    onEditWorkout: () -> Unit,
    onSaveAsRoutine: () -> Unit,
) {
    OptionsSheet(
        title = sheet.workoutName,
        testTag = "workout-actions-sheet",
        closing = sheet.closing,
        onClosed = onClosed,
    ) {
        OptionsSheetAction(
            label = "Edit workout",
            icon = IconName.PENCIL_OUTLINE,
            onPress = onEditWorkout,
            accessibilityLabel = "Edit workout ${sheet.workoutName}",
            testTag = "workout-action-edit",
        )
        OptionsSheetAction(
            label = "Save as routine",
            icon = IconName.CONTENT_SAVE_OUTLINE,
            onPress = onSaveAsRoutine,
            accessibilityLabel = "Save as routine from ${sheet.workoutName}",
            testTag = "workout-action-save-as-routine",
        )
        OptionsSheetCancel(onPress = onClose, accessibilityLabel = "Cancel workout options")
    }
}
