package dev.bishnoi.forgelog.mobile.ui.screens

import android.text.format.DateFormat
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.domain.formatSet
import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.util.parseIsoMillis
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.ui.components.capitalizeWords
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
enum class ExerciseDetailTab { About, History }

@Immutable
data class InstructionUi(val number: Int, val text: String)

@Immutable
data class ExerciseAboutUi(
    val name: String,
    val images: List<String>,
    val primaryMuscle: String,
    /** Null when the exercise has no secondary muscles (RN hides the row). */
    val secondaryMuscles: String?,
    val equipment: String,
    val instructions: List<InstructionUi>,
)

@Immutable
data class HistorySetUi(val id: String, val number: Int, val text: String, val isRecord: Boolean)

@Immutable
data class HistoryEntryUi(
    val workoutId: String,
    val workoutName: String,
    val dateText: String,
    val sets: List<HistorySetUi>,
)

@Immutable
data class ExerciseDetailUiState(
    val tab: ExerciseDetailTab = ExerciseDetailTab.About,
    /** False until the exercise lookup finished: RN shows "Loading exercise..." until then. */
    val loaded: Boolean = false,
    val about: ExerciseAboutUi? = null,
    val loadError: String? = null,
    /** History loads independently; until it does it reads as empty, like RN. */
    val history: List<HistoryEntryUi> = emptyList(),
    val historyLoadFailed: Boolean = false,
)

/**
 * State of one [ExerciseDetailScreen]. Both lookups start immediately and finish independently,
 * as in RN; the screen survives going forward and back without reloading.
 */
class ExerciseDetailViewModel(
    private val services: AppServices,
    private val exerciseId: String,
) : ViewModel() {
    private val _state = MutableStateFlow(ExerciseDetailUiState())
    val state: StateFlow<ExerciseDetailUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { loadExercise() }
        viewModelScope.launch { loadHistory() }
    }

    fun selectTab(tab: ExerciseDetailTab) {
        _state.update { it.copy(tab = tab) }
    }

    private suspend fun loadExercise() {
        try {
            val exercise = services.store().exercises.get(exerciseId)
            val about = exercise?.let { withContext(Dispatchers.Default) { aboutOf(it) } }
            _state.update {
                it.copy(loaded = true, about = about, loadError = if (exercise == null) "Exercise not found." else null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loaded = true, about = null, loadError = "Could not load exercise.") }
        }
    }

    private suspend fun loadHistory() {
        try {
            val entries = services.store().workouts.listExerciseHistory(exerciseId)
            val rows = withContext(Dispatchers.Default) {
                val dateFormat = historyDateFormat()
                entries.map { entry ->
                    val recordSetIds = entry.recordEvents.mapNotNullTo(HashSet()) { it.loggedSetId }
                    HistoryEntryUi(
                        workoutId = entry.workoutId,
                        workoutName = entry.workoutName,
                        dateText = formatDate(dateFormat, entry.startedAt),
                        sets = entry.sets.mapIndexed { index, set ->
                            HistorySetUi(set.id, index + 1, formatSet(entry.exerciseType, set), set.id in recordSetIds)
                        },
                    )
                }
            }
            _state.update { it.copy(history = rows, historyLoadFailed = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(history = emptyList(), historyLoadFailed = true) }
        }
    }

    private fun aboutOf(exercise: Exercise) = ExerciseAboutUi(
        name = exercise.name,
        images = exercise.images,
        primaryMuscle = capitalizeWords(exercise.muscleGroup),
        secondaryMuscles = exercise.secondaryMuscles.takeIf { it.isNotEmpty() }?.let { capitalizeWords(it.joinToString(", ")) },
        equipment = capitalizeWords(exercise.equipment),
        instructions = exercise.instructions.mapIndexed { index, step -> InstructionUi(index + 1, step) },
    )
}

/** JS `toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric' })`. */
private fun historyDateFormat(): SimpleDateFormat {
    val locale = Locale.getDefault()
    return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEMMMd"), locale)
}

private fun formatDate(format: SimpleDateFormat, iso: String): String {
    val millis = parseIsoMillis(iso) ?: return "Invalid Date"
    return format.format(Date(millis))
}
