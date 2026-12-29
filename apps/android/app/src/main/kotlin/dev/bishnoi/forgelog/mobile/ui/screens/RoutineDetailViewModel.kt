package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.domain.formatSet
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.core.model.RoutineSet
import dev.bishnoi.forgelog.core.model.SetValues
import dev.bishnoi.forgelog.mobile.AppServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Immutable
data class RoutineDetailSetUi(val id: String, val index: String, val text: String)

@Immutable
data class RoutineDetailExerciseUi(val id: String, val name: String, val sets: List<RoutineDetailSetUi>)

@Immutable
data class RoutineDetailUi(
    val name: String,
    val notes: String?,
    val summary: String,
    val exercises: List<RoutineDetailExerciseUi>,
)

@Immutable
sealed interface RoutineDetailState {
    data object Loading : RoutineDetailState

    data class Failed(val message: String) : RoutineDetailState

    data class Loaded(val detail: RoutineDetailUi) : RoutineDetailState
}

/** Loads once per screen instance (RN: `useEffect` on mount, not on focus). */
class RoutineDetailViewModel(private val services: AppServices, routineId: String) : ViewModel() {
    private val mutableState = MutableStateFlow<RoutineDetailState>(RoutineDetailState.Loading)
    val state: StateFlow<RoutineDetailState> = mutableState.asStateFlow()

    val listState = LazyListState()

    init {
        viewModelScope.launch {
            mutableState.value = try {
                val detail = services.store().routines.getDetail(routineId)
                if (detail == null) RoutineDetailState.Failed("Routine not found.") else RoutineDetailState.Loaded(toUi(detail))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RoutineDetailState.Failed("Could not load routine.")
            }
        }
    }
}

private fun toUi(detail: RoutineDetail): RoutineDetailUi = RoutineDetailUi(
    name = detail.name,
    notes = detail.notes?.takeIf { it.isNotEmpty() },
    summary = "${detail.exercises.size} exercises",
    exercises = detail.exercises.map { exercise ->
        RoutineDetailExerciseUi(
            id = exercise.id,
            name = exercise.exercise.name,
            sets = exercise.sets.mapIndexed { index, set ->
                RoutineDetailSetUi(set.id, (index + 1).toString(), formatRoutineSet(exercise.exerciseType, set))
            },
        )
    },
)

private fun formatRoutineSet(exerciseType: String, set: RoutineSet): String = formatSet(
    exerciseType,
    SetValues(
        weight = set.targetWeight,
        reps = set.targetReps,
        durationSeconds = set.targetDurationSeconds,
        distanceMeters = set.targetDistanceMeters,
    ),
)
