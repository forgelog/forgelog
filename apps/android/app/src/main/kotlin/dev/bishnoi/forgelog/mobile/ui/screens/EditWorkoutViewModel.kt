package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.ValidateTextOptions
import dev.bishnoi.forgelog.core.validation.validateText
import dev.bishnoi.forgelog.mobile.AppServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

private val NAME_OPTIONS = ValidateTextOptions(
    maxLength = NAME_MAX_LENGTH,
    fieldLabel = "Workout name",
    required = true,
)

internal class EditWorkoutViewModel(
    private val services: AppServices,
    private val workoutId: String,
) : ViewModel() {
    var name by mutableStateOf("")
        private set
    var loaded by mutableStateOf(false)
        private set
    var loadFailed by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var nameError by mutableStateOf<String?>(null)
        private set
    var generalError by mutableStateOf<String?>(null)
        private set

    private val saved = Channel<Unit>(Channel.BUFFERED)

    /** Fires once after a successful save; the screen then goes back. */
    val savedEvents = saved.receiveAsFlow()

    /** Set once the workout was read, so returning from the background never discards typing. */
    private var populated = false

    /**
     * Port of the `useFocusEffect` body. RN reloads on every focus, but nothing is pushed above
     * this screen, so focus happens once; here STARTED also happens after the app was in the
     * background, which must not overwrite what the user has typed.
     */
    suspend fun load() {
        if (populated) return
        loaded = false
        loadFailed = false
        nameError = null
        generalError = null
        try {
            val workout = services.store().workouts.getDetail(workoutId)
            if (workout == null) {
                loadFailed = true
            } else {
                name = workout.name
                populated = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        }
        loaded = true
    }

    fun updateName(value: String) {
        name = value.take(NAME_MAX_LENGTH)
        nameError = validateText(name, NAME_OPTIONS).error
    }

    fun save() {
        if (!loaded || saving || loadFailed) return
        val result = validateText(name, NAME_OPTIONS)
        nameError = result.error
        generalError = null
        if (result.error != null) return

        saving = true
        viewModelScope.launch {
            try {
                services.workoutHistory().renameCompletedWorkout(workoutId, result.value)
                saved.send(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                generalError = "Could not save workout."
                saving = false
            }
        }
    }
}
