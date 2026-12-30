package dev.bishnoi.forgelog.mobile.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.core.db.ActiveWorkoutSummary
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.Card
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlert
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheet
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheetAction
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheetCancel
import dev.bishnoi.forgelog.mobile.ui.components.PillButton
import dev.bishnoi.forgelog.mobile.ui.components.StarterRoutineActionsSheet
import dev.bishnoi.forgelog.mobile.ui.components.StarterRoutineGrid
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val DeleteButtonShape = RoundedCornerShape(14.dp)

/** Tab 'Workout' (port of `HomeScreen.tsx`): start / resume a workout, saved routines, starter routines. */
@Composable
fun HomeScreen(
    onOpenActiveWorkout: (String) -> Unit,
    onCreateRoutine: () -> Unit,
    onCreateRoutineFromTemplate: (String) -> Unit,
    onEditRoutine: (String) -> Unit,
    onOpenRoutineDetail: (String) -> Unit,
) {
    val services = LocalAppServices.current
    val vm = viewModel { HomeViewModel(services) }
    FocusEffect(vm) { vm.reload() }

    val state by vm.state.collectAsState()
    val c = ForgeTheme.colors

    Box(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        LazyColumn(
            state = vm.listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header", contentType = "header") {
                HomeHeader(
                    activeWorkouts = state.activeWorkouts,
                    onResume = onOpenActiveWorkout,
                    onStartEmpty = { vm.startEmptyWorkout(onOpenActiveWorkout) },
                    onCreateRoutine = onCreateRoutine,
                )
            }
            if (state.routines.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    HomeEmptyState(loading = state.loading, loadFailed = state.loadFailed)
                }
            }
            items(state.routines, key = { it.id }, contentType = { "routine" }) { row ->
                RoutineRow(
                    row = row,
                    onView = { onOpenRoutineDetail(row.id) },
                    onOptions = { vm.openRoutineActions(row.summary) },
                    onStart = { vm.startRoutine(row.summary, onOpenActiveWorkout) },
                )
            }
            item(key = "starter", contentType = "starter") {
                StarterRoutineGrid(onOpenActions = vm::openStarterRoutineActions)
            }
        }
        RoutineActionsSheet(
            state = state.routineSheet,
            onClose = vm::closeRoutineSheet,
            onEdit = { vm.editRoutine(it, onEditRoutine) },
            onPrepareDelete = vm::prepareDeleteRoutine,
            onDelete = vm::deleteRoutine,
            onClosed = vm::onRoutineSheetClosed,
        )
        StarterRoutineActionsSheet(
            state = state.starterSheet,
            onClose = vm::closeStarterRoutineSheet,
            onClosed = vm::onStarterRoutineSheetClosed,
            onCreate = { vm.createFromStarterRoutine(it, onCreateRoutineFromTemplate) },
        )
        ForgeAlert(state.alert, onClosed = vm::dismissAlert)
    }
}

@Composable
private fun HomeHeader(
    activeWorkouts: List<ActiveWorkoutSummary>,
    onResume: (String) -> Unit,
    onStartEmpty: () -> Unit,
    onCreateRoutine: () -> Unit,
) {
    val c = ForgeTheme.colors
    Column {
        ForgeText(
            text = "Workout",
            color = c.fg,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 16.dp),
        )
        if (activeWorkouts.size > 1) {
            WorkoutsInProgress(activeWorkouts, onResume)
        } else {
            PillButton(
                label = if (activeWorkouts.isEmpty()) "Start Empty Workout" else "Resume Workout",
                onPress = onStartEmpty,
                modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ForgeText(text = "My Routines", color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .testTag("create-routine")
                    .background(c.accent, CircleShape)
                    .pressable(onClick = onCreateRoutine, label = "Create routine"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(IconName.PLUS, size = 20.dp, color = Color.White)
            }
        }
    }
}

/** The choice between workouts, for when one was started on the phone and another on the watch. */
@Composable
private fun WorkoutsInProgress(workouts: List<ActiveWorkoutSummary>, onResume: (String) -> Unit) {
    val c = ForgeTheme.colors
    Column(Modifier.padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ForgeText(text = "Workouts in progress", color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        for (workout in workouts) {
            Card(Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        ForgeText(text = workout.name, color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        ForgeText(
                            text = "Started ${startLabel(workout.startedAtMs)} · ${setsDoneLabel(workout.completedSets)}",
                            color = c.sub,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    PillButton(
                        label = "Resume",
                        onPress = { onResume(workout.id) },
                        accessibilityLabel = "Resume workout ${workout.name}",
                    )
                }
            }
        }
    }
}

private fun setsDoneLabel(count: Int): String = if (count == 1) "1 set done" else "$count sets done"

/** The time, in the phone's 12 or 24 hour format, with the date too if it was not today. */
@Composable
private fun startLabel(startedAtMs: Long): String {
    val context = LocalContext.current
    return remember(context, startedAtMs) {
        val date = if (DateUtils.isToday(startedAtMs)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL
        DateUtils.formatDateTime(context, startedAtMs, DateUtils.FORMAT_SHOW_TIME or date)
    }
}

@Composable
private fun HomeEmptyState(loading: Boolean, loadFailed: Boolean) {
    val message = when {
        loading -> "Loading routines..."
        loadFailed -> "Could not load routines."
        else -> "No saved routines yet. Create one above."
    }
    ForgeText(
        text = message,
        color = ForgeTheme.colors.sub,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
    )
}

/**
 * One saved routine. The "View routine" tap target is an overlay behind the content, not a
 * clickable parent: a clickable parent would merge the name and meta texts into its own node,
 * and UI automation (Maestro) needs the routine name as a node of its own.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RoutineRow(
    row: HomeRoutineRow,
    onView: () -> Unit,
    onOptions: () -> Unit,
    onStart: () -> Unit,
) {
    val c = ForgeTheme.colors
    Card(Modifier.fillMaxWidth()) {
        Box {
            Box(
                Modifier
                    .matchParentSize()
                    .combinedClickable(
                        interactionSource = null,
                        indication = null,
                        role = Role.Button,
                        onClick = onView,
                        onLongClick = onOptions,
                    )
                    .semantics { contentDescription = "View routine ${row.name}" },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ForgeText(
                        text = row.name,
                        color = c.fg,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    ForgeText(
                        text = row.meta,
                        color = c.sub,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                PillButton(label = "Start", onPress = onStart, accessibilityLabel = "Start routine ${row.name}")
                Box(Modifier.pressable(onClick = onOptions, label = "Routine options ${row.name}")) {
                    Icon(IconName.DOTS_VERTICAL, size = 20.dp, variant = IconVariant.Sub)
                }
            }
        }
    }
}

@Composable
private fun RoutineActionsSheet(
    state: RoutineSheetState?,
    onClose: () -> Unit,
    onEdit: (dev.bishnoi.forgelog.core.db.RoutineSummary) -> Unit,
    onPrepareDelete: (dev.bishnoi.forgelog.core.db.RoutineSummary) -> Unit,
    onDelete: (dev.bishnoi.forgelog.core.db.RoutineSummary) -> Unit,
    onClosed: () -> Unit,
) {
    if (state == null) return
    val c = ForgeTheme.colors
    val routine = state.routine

    OptionsSheet(
        title = routine.name,
        testTag = "routine-actions-sheet",
        closing = state.closing,
        enablePanDownToClose = !state.deleting,
        onClosed = onClosed,
    ) {
        if (state.mode == RoutineSheetMode.Actions) {
            OptionsSheetAction(
                label = "Edit Routine",
                icon = IconName.PENCIL_OUTLINE,
                onPress = { onEdit(routine) },
                testTag = "routine-action-edit",
            )
            OptionsSheetAction(
                label = "Delete Routine",
                icon = IconName.TRASH_CAN_OUTLINE,
                onPress = { onPrepareDelete(routine) },
                testTag = "routine-action-delete",
                destructive = true,
            )
            OptionsSheetCancel(onPress = onClose, accessibilityLabel = "Cancel routine options")
        } else {
            ForgeText(text = "Delete this routine?", color = c.fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            ForgeText(text = "This cannot be undone.", color = c.sub, fontSize = 14.sp, lineHeight = 20.sp)
            state.error?.let {
                ForgeText(text = it, color = c.danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DeleteSheetButton(
                    text = "Cancel",
                    label = "Cancel delete routine",
                    background = c.fill,
                    textColor = c.fg,
                    enabled = !state.deleting,
                    onClick = onClose,
                    modifier = Modifier.weight(1f),
                )
                DeleteSheetButton(
                    text = if (state.deleting) "Deleting..." else "Delete",
                    label = "Confirm delete routine",
                    background = c.danger,
                    textColor = Color.White,
                    enabled = !state.deleting,
                    onClick = { onDelete(routine) },
                    modifier = Modifier.weight(1f).testTag("routine-delete-confirm").alpha(if (state.deleting) 0.6f else 1f),
                )
            }
        }
    }
}

@Composable
private fun DeleteSheetButton(
    text: String,
    label: String,
    background: Color,
    textColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .background(background, DeleteButtonShape)
            .pressable(onClick = onClick, label = label, enabled = enabled)
            .heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        ForgeText(text = text, color = textColor, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}
