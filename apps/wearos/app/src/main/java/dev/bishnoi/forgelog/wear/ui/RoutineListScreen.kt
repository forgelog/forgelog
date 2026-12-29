package dev.bishnoi.forgelog.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipColors
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import dev.bishnoi.forgelog.wear.logic.lastSyncedLabel
import dev.bishnoi.forgelog.wear.logic.waitingForPhoneLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val workoutStartFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun syncButtonLabel(state: SyncRequestState): String = when (state) {
    SyncRequestState.IDLE -> "Sync"
    SyncRequestState.SENDING -> "Syncing…"
    SyncRequestState.SYNCED -> "Synced"
    SyncRequestState.FAILED -> "Sync failed"
}

private fun exerciseCountLabel(count: Int): String =
    if (count == 1) "1 exercise" else "$count exercises"

/** Home screen (issue #28 "Home / Start"): pick a routine, then open its detail. */
@Composable
fun RoutineListScreen(
    routines: List<RoutineListItem>,
    activeWorkout: ActiveWorkoutListItem? = null,
    workoutStorageError: Boolean = false,
    syncRequestState: SyncRequestState = SyncRequestState.IDLE,
    lastSyncedAtMs: Long? = null,
    waitingForPhone: Int = 0,
    nowMs: Long = System.currentTimeMillis(),
    onOpenRoutine: (String) -> Unit,
    onResumeWorkout: (String) -> Unit = {},
    onRequestSync: () -> Unit = {},
) {
    MaterialTheme {
        if (routines.isEmpty() && activeWorkout == null) {
            // Companion-required, no watch-side routine creation (see #7/#8): a
            // fresh install has nothing until the phone app syncs a snapshot.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (workoutStorageError) "Workout storage unavailable" else "No routines yet",
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                )
                Text(
                    if (workoutStorageError) {
                        "Workout data could not be read. Existing data was preserved."
                    } else {
                        "Sync from ForgeLog on your phone to start training."
                    },
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                )
                SyncChip(syncRequestState, onRequestSync, ChipDefaults.primaryChipColors())
                SyncStatusText(lastSyncedAtMs, waitingForPhone, nowMs)
            }
        } else {
            val listState = rememberScalingLazyListState()
            ScrollScaffold(listState) {
                ScalingLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                ) {
                    if (workoutStorageError) {
                        item { ListHeader { Text("Workout storage unavailable") } }
                    }
                    if (activeWorkout != null) {
                        item { ListHeader { Text("Active Workout") } }
                        item {
                            Chip(
                                label = { Text("Resume Workout") },
                                secondaryLabel = {
                                    Column {
                                        Text(activeWorkout.name, maxLines = 1)
                                        Text(workoutStartLabel(activeWorkout.startedAt), maxLines = 1)
                                    }
                                },
                                onClick = { onResumeWorkout(activeWorkout.id) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ChipDefaults.primaryChipColors(),
                            )
                        }
                    }
                    if (routines.isNotEmpty()) {
                        item { ListHeader { Text("Routines") } }
                        items(routines) { routine ->
                            Chip(
                                label = { Text(routine.name, maxLines = 1) },
                                secondaryLabel = { Text(exerciseCountLabel(routine.exerciseCount)) },
                                onClick = { onOpenRoutine(routine.id) },
                                enabled = !workoutStorageError,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ChipDefaults.secondaryChipColors(),
                            )
                        }
                    }
                    item { SyncChip(syncRequestState, onRequestSync, ChipDefaults.secondaryChipColors()) }
                    if (lastSyncedAtMs != null || waitingForPhone > 0) {
                        item { SyncStatusText(lastSyncedAtMs, waitingForPhone, nowMs) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncChip(state: SyncRequestState, onClick: () -> Unit, colors: ChipColors) {
    Chip(
        label = { Text(syncButtonLabel(state)) },
        secondaryLabel = if (state == SyncRequestState.FAILED) {
            { Text("Open or update ForgeLog on your phone", maxLines = 3) }
        } else {
            null
        },
        onClick = onClick,
        enabled = state != SyncRequestState.SENDING,
        modifier = Modifier.fillMaxWidth(),
        colors = colors,
    )
}

@Composable
private fun SyncStatusText(lastSyncedAtMs: Long?, waitingForPhone: Int, nowMs: Long) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (lastSyncedAtMs != null) {
            Text(lastSyncedLabel(nowMs, lastSyncedAtMs), style = MaterialTheme.typography.caption3, textAlign = TextAlign.Center)
        }
        if (waitingForPhone > 0) {
            Text(waitingForPhoneLabel(waitingForPhone), style = MaterialTheme.typography.caption3, textAlign = TextAlign.Center)
        }
    }
}

private fun workoutStartLabel(startedAt: String): String {
    val localTime = runCatching {
        workoutStartFormatter.format(Instant.parse(startedAt).atZone(ZoneId.systemDefault()))
    }.getOrNull()
    return localTime?.let { "Started $it" } ?: "In progress"
}
