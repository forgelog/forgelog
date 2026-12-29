package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.domain.formatSet
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertButton
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
internal data class SetRowUi(val key: String, val index: String, val text: String, val isPr: Boolean, val completed: Boolean)

@Immutable
internal data class ExerciseSectionUi(val key: String, val name: String, val sets: List<SetRowUi>)

@Immutable
internal data class WorkoutDetailUi(
    val title: String,
    val meta: String,
    val notes: String?,
    val exercises: List<ExerciseSectionUi>,
)

internal class WorkoutDetailViewModel(
    private val services: AppServices,
    private val workoutId: String,
) : ViewModel() {
    /** Null until loaded; the RN screen renders nothing at all in that state. */
    var detail by mutableStateOf<WorkoutDetailUi?>(null)
        private set

    var alert by mutableStateOf<ForgeAlertState?>(null)
        private set

    private val deleted = Channel<Unit>(Channel.BUFFERED)

    /** Fires once after the workout was deleted; the screen then goes back. */
    val deletedEvents = deleted.receiveAsFlow()

    private var started = false

    /** Port of the `useEffect([workoutId])`: loads once per screen, not on every focus. */
    fun start() {
        if (started) return
        started = true
        viewModelScope.launch {
            try {
                val workout = services.store().workouts.getDetail(workoutId)
                // A failing PR query must not hide the workout.
                val events = try {
                    services.store().records.getEventsForWorkout(workoutId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                if (workout != null) detail = withContext(Dispatchers.Default) { buildUi(workout, events) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // RN leaves the promise rejection unhandled and keeps rendering nothing.
            }
        }
    }

    fun confirmDelete() {
        alert = ForgeAlertState(
            title = "Delete workout",
            message = "This workout will be permanently deleted.",
            buttons = listOf(
                ForgeAlertButton("Cancel"),
                ForgeAlertButton("Delete", destructive = true, onPress = ::deleteWorkout),
            ),
        )
    }

    fun alertClosed() {
        alert = null
    }

    private fun deleteWorkout() {
        viewModelScope.launch {
            try {
                services.workoutHistory().deleteCompletedWorkout(workoutId)
                deleted.send(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                alert = ForgeAlertState(
                    title = "Could not delete workout",
                    message = "Your workout was not deleted. Please try again.",
                )
            }
        }
    }

    private fun buildUi(workout: WorkoutDetail, events: List<PersonalRecordEvent>): WorkoutDetailUi {
        val formats = ScreenFormats()
        val eventSetIds = events.mapNotNullTo(HashSet()) { it.loggedSetId }
        var volume = 0.0
        val sections = workout.exercises.map { we ->
            val rows = we.sets.mapIndexed { i, set ->
                val weight = set.weight
                val reps = set.reps
                if (set.completed && weight != null && reps != null) volume += weight * reps
                SetRowUi(set.id, (i + 1).toString(), formatSet(we.exerciseType, set), set.id in eventSetIds, set.completed)
            }
            ExerciseSectionUi(we.id, we.exercise.name, rows)
        }
        val meta = "${formats.weekdayMonthDay(workout.startedAt)} · " +
            "${ScreenFormats.duration(workout.startedAt, workout.endedAt)} · ${ScreenFormats.roundToTenth(volume)} kg"
        // RN: `detail.notes ? <Text>` skips null and the empty string.
        return WorkoutDetailUi(workout.name, meta, workout.notes?.takeIf { it.isNotEmpty() }, sections)
    }
}
