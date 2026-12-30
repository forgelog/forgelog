package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.application.StartOrResumeResult
import dev.bishnoi.forgelog.core.db.RoutineSummary
import dev.bishnoi.forgelog.core.domain.RoutineTemplate
import dev.bishnoi.forgelog.core.sync.WorkoutSyncSignal
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertButton
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertState
import dev.bishnoi.forgelog.mobile.ui.components.StarterRoutineSheetState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

@Immutable
enum class RoutineSheetMode { Actions, Delete }

@Immutable
data class RoutineSheetState(
    val routine: RoutineSummary,
    val mode: RoutineSheetMode,
    val deleting: Boolean = false,
    val error: String? = null,
    val closing: Boolean = false,
)

/** A routine row with its display strings already built, so scrolling does no string work. */
@Immutable
data class HomeRoutineRow(val summary: RoutineSummary, val meta: String) {
    val id: String get() = summary.id
    val name: String get() = summary.name
}

@Immutable
data class HomeUiState(
    val hasActiveWorkout: Boolean = false,
    val routines: List<HomeRoutineRow> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val routineSheet: RoutineSheetState? = null,
    val starterSheet: StarterRoutineSheetState? = null,
    val alert: ForgeAlertState? = null,
)

/**
 * Port of `subscribeHomeSyncReload`: reloads (without a loading indicator) every time a watch
 * update is applied, and on cleanup cancels the latest pending reload.
 */
fun subscribeHomeSyncReload(
    signal: WorkoutSyncSignal,
    reload: (showLoading: Boolean) -> (() -> Unit),
): () -> Unit {
    val cancelReload = AtomicReference<(() -> Unit)?>(null)
    val unsubscribe = signal.subscribeApplied { cancelReload.set(reload(false)) }
    return {
        unsubscribe()
        cancelReload.get()?.invoke()
    }
}

class HomeViewModel(private val services: AppServices) : ViewModel() {
    private val mutableState = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = mutableState.asStateFlow()

    /** Hoisted so the scroll position survives leaving and re-entering the screen. */
    val listState = LazyListState()

    private var reloadRequestId = 0

    /** The open workout that the alert on screen asks about, if it does. */
    private var alertWorkoutId: String? = null
    private val unsubscribeSync: () -> Unit

    init {
        unsubscribeSync = subscribeHomeSyncReload(services.syncSignal) { showLoading ->
            val job = viewModelScope.launch { reload(showLoading) }
            return@subscribeHomeSyncReload { job.cancel() }
        }
    }

    override fun onCleared() {
        unsubscribeSync()
    }

    /**
     * Loads the active workout and routines. A newer call (or cancelling this one, which happens
     * when the screen loses focus) makes older results stale, so they are dropped.
     */
    suspend fun reload(showLoading: Boolean = true) {
        val requestId = ++reloadRequestId
        fun isCurrent() = requestId == reloadRequestId
        if (showLoading) mutableState.update { it.copy(loading = true) }
        mutableState.update { it.copy(loadFailed = false) }
        try {
            val store = services.store()
            val (active, routines) = coroutineScope {
                val activeWorkout = async { store.workouts.getActive() }
                val summaries = async { store.routines.getWithSummaries() }
                activeWorkout.await() to summaries.await()
            }
            if (!isCurrent()) return
            val rows = routines.map { HomeRoutineRow(it, routineMeta(it)) }
            mutableState.update { it.copy(hasActiveWorkout = active != null, routines = rows) }
            // Its buttons would act on a workout that was closed meanwhile.
            if (alertWorkoutId != null && alertWorkoutId != active?.id) dismissAlert()
        } catch (e: CancellationException) {
            if (isCurrent()) reloadRequestId += 1
            throw e
        } catch (e: Exception) {
            if (isCurrent()) {
                mutableState.update { it.copy(hasActiveWorkout = false, routines = emptyList(), loadFailed = true) }
            }
        } finally {
            if (isCurrent()) mutableState.update { it.copy(loading = false) }
        }
    }

    fun startEmptyWorkout(onOpenActiveWorkout: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val result = services.activeWorkout().startOrResumeWorkout()
                onOpenActiveWorkout(result.workout.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError("Could not start workout.")
            }
        }
    }

    fun startRoutine(routine: RoutineSummary, onOpenActiveWorkout: (String) -> Unit) {
        viewModelScope.launch {
            val result = try {
                services.activeWorkout().startOrResumeWorkout(routine.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError("Could not start workout.")
                return@launch
            }
            openOrAsk(result, routine, onOpenActiveWorkout)
        }
    }

    /** Two workouts can be active after a sync, so discarding one may only uncover the other: then this asks again. */
    private fun openOrAsk(result: StartOrResumeResult, routine: RoutineSummary, onOpenActiveWorkout: (String) -> Unit) {
        val workoutId = result.workout.id
        if (!result.resumed) {
            onOpenActiveWorkout(workoutId)
            return
        }
        alertWorkoutId = workoutId
        mutableState.update {
            it.copy(
                alert = ForgeAlertState(
                    title = "Workout in progress",
                    message = "\"${result.workout.name}\" is still open. Resume it or discard it to start this routine.",
                    buttons = listOf(
                        ForgeAlertButton("Cancel"),
                        ForgeAlertButton("Resume") { onOpenActiveWorkout(workoutId) },
                        ForgeAlertButton("Discard & start", destructive = true) {
                            discardAndStart(workoutId, routine, onOpenActiveWorkout)
                        },
                    ),
                ),
            )
        }
    }

    private fun discardAndStart(workoutId: String, routine: RoutineSummary, onOpenActiveWorkout: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val activeWorkout = services.activeWorkout()
                activeWorkout.discardWorkout(workoutId)
                openOrAsk(activeWorkout.startOrResumeWorkout(routine.id), routine, onOpenActiveWorkout)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError("Could not discard the current workout.")
                // The discard may have worked and only the start failed.
                reload(showLoading = false)
            }
        }
    }

    fun dismissAlert() {
        alertWorkoutId = null
        mutableState.update { it.copy(alert = null) }
    }

    private fun showError(message: String) {
        alertWorkoutId = null
        mutableState.update { it.copy(alert = ForgeAlertState("Error", message)) }
    }

    // Starter routine sheet

    fun openStarterRoutineActions(template: RoutineTemplate) {
        mutableState.update { it.copy(starterSheet = StarterRoutineSheetState(template)) }
    }

    fun closeStarterRoutineSheet() {
        mutableState.update { state ->
            val current = state.starterSheet
            if (current == null || current.closing) state else state.copy(starterSheet = current.copy(closing = true))
        }
    }

    fun onStarterRoutineSheetClosed() {
        mutableState.update { it.copy(starterSheet = null) }
    }

    fun createFromStarterRoutine(template: RoutineTemplate, onCreate: (String) -> Unit) {
        mutableState.update { it.copy(starterSheet = null) }
        onCreate(template.id)
    }

    // Routine actions sheet

    fun openRoutineActions(routine: RoutineSummary) {
        mutableState.update { it.copy(routineSheet = RoutineSheetState(routine, RoutineSheetMode.Actions)) }
    }

    fun closeRoutineSheet() {
        mutableState.update { state ->
            val current = state.routineSheet
            if (current == null || current.deleting || current.closing) {
                state
            } else {
                state.copy(routineSheet = current.copy(closing = true))
            }
        }
    }

    fun onRoutineSheetClosed() {
        mutableState.update { it.copy(routineSheet = null) }
    }

    fun editRoutine(routine: RoutineSummary, onEdit: (String) -> Unit) {
        mutableState.update { it.copy(routineSheet = null) }
        onEdit(routine.id)
    }

    fun prepareDeleteRoutine(routine: RoutineSummary) {
        mutableState.update { it.copy(routineSheet = RoutineSheetState(routine, RoutineSheetMode.Delete)) }
    }

    fun deleteRoutine(routine: RoutineSummary) {
        mutableState.update {
            it.copy(routineSheet = RoutineSheetState(routine, RoutineSheetMode.Delete, deleting = true))
        }
        viewModelScope.launch {
            try {
                services.store().routines.remove(routine.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update {
                    it.copy(
                        routineSheet = RoutineSheetState(
                            routine,
                            RoutineSheetMode.Delete,
                            error = "Could not delete this routine.",
                        ),
                    )
                }
                return@launch
            }
            mutableState.update { state ->
                state.copy(routineSheet = state.routineSheet?.copy(deleting = false, closing = true))
            }
            reload()
        }
    }
}

private fun routineMeta(routine: RoutineSummary): String =
    "${routine.exerciseCount} exercises" +
        if (routine.exerciseNames.isNotEmpty()) " · ${routine.exerciseNames.joinToString(", ")}" else ""
