package dev.bishnoi.forgelog.mobile.ui.screens

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.core.db.ActiveWorkoutSummary
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlert
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertButton
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertState
import dev.bishnoi.forgelog.sync.Writer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Two workouts in progress at once, the more recently started one first. */
@Immutable
data class WorkoutConflict(val newer: ActiveWorkoutSummary, val older: ActiveWorkoutSummary)

/**
 * Only one workout may be in progress, but the phone and watch can each start one while they are
 * disconnected. This notices that when they reconnect.
 */
class WorkoutConflictViewModel(private val services: AppServices) : ViewModel() {
    private val _conflict = MutableStateFlow<WorkoutConflict?>(null)
    val conflict: StateFlow<WorkoutConflict?> = _conflict.asStateFlow()

    private val unsubscribeSync = services.syncSignal.subscribeApplied { viewModelScope.launch { check() } }

    override fun onCleared() {
        unsubscribeSync()
    }

    suspend fun check() {
        try {
            val active = services.store().workouts.listActive()
            _conflict.value = if (active.size > 1) WorkoutConflict(active[0], active[1]) else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The screens report a database problem; the next check tries again.
        }
    }

    /** Deletes [discarded] and calls [onKept], unless either workout was closed in the meantime. */
    fun keep(kept: ActiveWorkoutSummary, discarded: ActiveWorkoutSummary, onKept: () -> Unit) {
        _conflict.value = null
        viewModelScope.launch {
            try {
                if (services.activeWorkout().discardInFavourOf(discarded.id, kept.id)) {
                    onKept()
                    // The other screens must notice that a workout is gone, as when the watch closes one.
                    services.syncSignal.notifyApplied()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Nothing was deleted, so the check below asks again.
            }
            check()
        }
    }
}

/** Asks which workout to keep. [onKept] gets the id of the deleted workout, then the kept one. */
@Composable
fun WorkoutConflictDialog(onKept: (discardedId: String, keptId: String) -> Unit) {
    val services = LocalAppServices.current
    val vm = viewModel { WorkoutConflictViewModel(services) }
    FocusEffect(vm) { vm.check() }

    val conflict by vm.conflict.collectAsState()
    val context = LocalContext.current
    val alert = remember(conflict, context) {
        conflict?.let { (newer, older) ->
            // Phone first, so the buttons are always in the same place.
            val (first, second) = if (newer.startedOn == Writer.PHONE) newer to older else older to newer
            val sameDevice = first.startedOn == second.startedOn
            fun title(workout: ActiveWorkoutSummary) = when {
                sameDevice -> if (workout == newer) "Newer" else "Older"
                workout.startedOn == Writer.PHONE -> "Phone"
                else -> "Watch"
            }
            fun button(kept: ActiveWorkoutSummary, other: ActiveWorkoutSummary) =
                ForgeAlertButton("Keep ${title(kept).lowercase()}") { vm.keep(kept, other) { onKept(other.id, kept.id) } }
            ForgeAlertState(
                title = "Which workout do you want to keep?",
                message = "Two workouts are in progress. The one you don't keep will be deleted.\n\n" +
                    "${title(first)}: ${describe(context, first)}\n\n${title(second)}: ${describe(context, second)}",
                buttons = listOf(button(first, second), button(second, first)),
            )
        }
    }
    ForgeAlert(alert, onClosed = {})
}

private fun describe(context: Context, workout: ActiveWorkoutSummary): String {
    // The time in the phone's 12 or 24 hour format, with the date too if it was not today.
    val date = if (DateUtils.isToday(workout.startedAtMs)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL
    val started = DateUtils.formatDateTime(context, workout.startedAtMs, DateUtils.FORMAT_SHOW_TIME or date)
    val sets = if (workout.completedSets == 1) "1 set done" else "${workout.completedSets} sets done"
    return "${workout.name}, started $started, $sets"
}
