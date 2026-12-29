package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.db.ExerciseFilters
import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.util.jsTrim
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.ui.components.capitalizeWords
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One library row, with every string already formatted so scrolling does no work. */
@Immutable
data class ExerciseRowUi(
    val id: String,
    val name: String,
    /** `muscle_group · equipment`, capitalised (RN `textTransform: 'capitalize'`). */
    val meta: String,
    val imageUrl: String?,
    val label: String,
)

@Immutable
data class ExerciseLibraryUiState(
    val muscleGroups: List<String> = emptyList(),
    val equipmentList: List<String> = emptyList(),
    val muscleGroup: String? = null,
    val equipment: String? = null,
    val rows: List<ExerciseRowUi> = emptyList(),
    val loading: Boolean = true,
    val error: Boolean = false,
)

/** RN waits this long after the last change before it queries. */
internal const val LIBRARY_SEARCH_DEBOUNCE_MS = 200L

/**
 * State of [ExerciseLibraryScreen]. Search text lives here as plain state so typing never waits for
 * the database; the query itself runs 200 ms after the last change, off the main thread, and a
 * newer change cancels (and so discards) an older query.
 */
class ExerciseLibraryViewModel(
    private val services: AppServices,
    private val mode: ExerciseLibraryMode,
) : ViewModel() {
    var search by mutableStateOf("")
        private set

    private val _state = MutableStateFlow(ExerciseLibraryUiState())
    val state: StateFlow<ExerciseLibraryUiState> = _state.asStateFlow()

    private var queryJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val store = services.store()
                _state.update { it.copy(muscleGroups = store.exercises.listMuscleGroups()) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // RN leaves the list empty when the lookup fails.
            }
        }
        viewModelScope.launch {
            try {
                val store = services.store()
                _state.update { it.copy(equipmentList = store.exercises.listEquipment()) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The equipment filter is optional; the list still works without it.
            }
        }
        scheduleQuery()
    }

    fun onSearchChange(value: String) {
        if (value == search) return
        resetForFilterChange()
        search = value
        scheduleQuery()
    }

    fun onMuscleGroupChange(value: String?) {
        if (value == _state.value.muscleGroup) return
        resetForFilterChange()
        _state.update { it.copy(muscleGroup = value) }
        scheduleQuery()
    }

    fun onEquipmentChange(value: String?) {
        if (value == _state.value.equipment) return
        resetForFilterChange()
        _state.update { it.copy(equipment = value) }
        scheduleQuery()
    }

    private fun resetForFilterChange() {
        _state.update { it.copy(loading = true, error = false) }
    }

    private fun scheduleQuery() {
        val text = search
        val current = _state.value
        queryJob?.cancel()
        queryJob = viewModelScope.launch {
            delay(LIBRARY_SEARCH_DEBOUNCE_MS)
            try {
                val filters = ExerciseFilters(
                    search = jsTrim(text).ifEmpty { null },
                    muscleGroup = current.muscleGroup,
                    equipment = current.equipment,
                )
                val exercises = services.store().exercises.list(filters)
                val rows = withContext(Dispatchers.Default) { exercises.map(::rowOf) }
                _state.update { it.copy(rows = rows, error = false, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(rows = emptyList(), error = true, loading = false) }
            }
        }
    }

    private fun rowOf(exercise: Exercise) = ExerciseRowUi(
        id = exercise.id,
        name = exercise.name,
        meta = capitalizeWords("${exercise.muscleGroup} · ${exercise.equipment}"),
        imageUrl = exercise.images.firstOrNull(),
        label = "${if (mode == ExerciseLibraryMode.Pick) "Select" else "Open"} ${exercise.name}",
    )
}
