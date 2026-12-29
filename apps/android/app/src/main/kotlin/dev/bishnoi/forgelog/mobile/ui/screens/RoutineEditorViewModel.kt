package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.db.toSaveInput
import dev.bishnoi.forgelog.core.domain.ExerciseTypeFieldDescriptor
import dev.bishnoi.forgelog.core.domain.RoutineDraft
import dev.bishnoi.forgelog.core.domain.RoutineDraftValidationResult
import dev.bishnoi.forgelog.core.domain.addExerciseToDraft
import dev.bishnoi.forgelog.core.domain.addSetToDraft
import dev.bishnoi.forgelog.core.domain.createEmptyRoutineDraft
import dev.bishnoi.forgelog.core.domain.getRoutineTemplate
import dev.bishnoi.forgelog.core.domain.moveExerciseInDraft
import dev.bishnoi.forgelog.core.domain.removeExerciseFromDraft
import dev.bishnoi.forgelog.core.domain.removeSetFromDraft
import dev.bishnoi.forgelog.core.domain.routineDetailToDraft
import dev.bishnoi.forgelog.core.domain.routineTemplateToDraft
import dev.bishnoi.forgelog.core.domain.updateDraftName
import dev.bishnoi.forgelog.core.domain.updateDraftNotes
import dev.bishnoi.forgelog.core.domain.updateDraftSetField
import dev.bishnoi.forgelog.core.domain.validateRoutineDraft
import dev.bishnoi.forgelog.core.domain.workoutDetailToRoutineDraft
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.NOTES_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.ValidateTextOptions
import dev.bishnoi.forgelog.core.validation.validateText
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertButton
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * State of [RoutineEditorScreen]. It lives here, not in the composition, because the screen is
 * disposed while the exercise picker is on top and must come back exactly as it was: the draft
 * (including numbers typed halfway), errors, the open alert and the scroll position.
 *
 * Everything the user types goes straight into Compose snapshot state, never through a flow, so a
 * keystroke is never echoed back late (which would move the cursor or drop characters).
 */
class RoutineEditorViewModel(
    private val services: AppServices,
    val routineId: String?,
    private val templateId: String?,
    private val sourceWorkoutId: String?,
) : ViewModel() {
    var draft by mutableStateOf<RoutineDraft?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var loadFailed by mutableStateOf(false)
        private set
    var dirty by mutableStateOf(false)
        private set
    var submitting by mutableStateOf(false)
        private set
    var nameError by mutableStateOf<String?>(null)
        private set
    var notesError by mutableStateOf<String?>(null)
        private set
    var alert by mutableStateOf<ForgeAlertState?>(null)
        private set

    val isEdit: Boolean get() = routineId != null

    /** Counts exercises appended through the picker; the screen scrolls to the end once per append. */
    var appendedExerciseCount by mutableIntStateOf(0)
        private set
    private var scrolledToAppendCount = 0

    /** True once for each newly appended exercise, however many times the screen is recreated. */
    fun takeScrollToAppendedExercise(): Boolean {
        if (scrolledToAppendCount == appendedExerciseCount) return false
        scrolledToAppendCount = appendedExerciseCount
        return true
    }

    /** Hoisted so the scroll position survives going to the exercise picker and back. */
    val listState = LazyListState()

    private var nextLocalId = 0
    private var exitPromptOpen = false
    private val pendingPickedExerciseIds = ArrayDeque<String>()
    private var processingPickedExercises = false

    private fun makeLocalId(): String = "routine-draft-${nextLocalId++}"

    init {
        if (routineId == null && templateId == null && sourceWorkoutId == null) {
            draft = createEmptyRoutineDraft()
            loading = false
        } else {
            viewModelScope.launch { load() }
        }
    }

    private suspend fun load() {
        loading = true
        loadFailed = false
        nameError = null
        notesError = null
        try {
            val store = services.store()
            val loaded: RoutineDraft? = when {
                routineId != null -> store.routines.getDetail(routineId)?.let { routineDetailToDraft(it, ::makeLocalId) }
                sourceWorkoutId != null -> {
                    val workout = store.workouts.getDetail(sourceWorkoutId)
                        ?: throw IllegalStateException("Workout not found")
                    workoutDetailToRoutineDraft(workout, ::makeLocalId)
                }
                else -> {
                    val template = getRoutineTemplate(templateId!!)
                        ?: throw IllegalStateException("Routine template not found")
                    val exercises = template.exercises.mapNotNull { store.exercises.get(it.exerciseId) }
                    routineTemplateToDraft(template, exercises, ::makeLocalId)
                }
            }
            if (loaded == null) {
                draft = null
                loadFailed = true
            } else {
                draft = loaded
                dirty = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            draft = null
            loadFailed = true
        } finally {
            loading = false
        }
        drainPickedExercises()
    }

    // Draft edits

    private fun updateDraft(update: (RoutineDraft) -> RoutineDraft) {
        if (submitting) return
        val current = draft ?: return
        val next = update(current)
        if (next !== current) {
            draft = next
            dirty = true
        }
    }

    fun updateName(value: String) {
        if (submitting) return
        nameError = validateText(
            value,
            ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Routine name", required = true),
        ).error
        updateDraft { updateDraftName(it, value) }
    }

    fun updateNotes(value: String) {
        if (submitting) return
        notesError = validateText(
            value,
            ValidateTextOptions(maxLength = NOTES_MAX_LENGTH, fieldLabel = "Notes", multiline = true),
        ).error
        updateDraft { updateDraftNotes(it, value) }
    }

    fun addSet(exerciseLocalId: String) = updateDraft { addSetToDraft(it, exerciseLocalId, ::makeLocalId) }

    fun removeSet(exerciseLocalId: String, setLocalId: String) =
        updateDraft { removeSetFromDraft(it, exerciseLocalId, setLocalId) }

    fun removeExercise(exerciseLocalId: String) = updateDraft { removeExerciseFromDraft(it, exerciseLocalId) }

    fun moveExercise(index: Int, delta: Int) = updateDraft { moveExerciseInDraft(it, index, delta) }

    fun updateSetField(exerciseLocalId: String, setLocalId: String, field: ExerciseTypeFieldDescriptor, raw: String) =
        updateDraft { updateDraftSetField(it, exerciseLocalId, setLocalId, field, raw) }

    // Picked exercises: each id is appended exactly once, in the order received, after the draft
    // is available (an id that arrives during the initial load waits for it).

    fun onPickedExercise(exerciseId: String) {
        pendingPickedExerciseIds.addLast(exerciseId)
        drainPickedExercises()
    }

    private fun drainPickedExercises() {
        if (draft == null || processingPickedExercises || pendingPickedExerciseIds.isEmpty()) return
        processingPickedExercises = true
        viewModelScope.launch {
            try {
                while (true) {
                    val exerciseId = pendingPickedExerciseIds.removeFirstOrNull() ?: break
                    addPickedExercise(exerciseId)
                }
            } finally {
                processingPickedExercises = false
            }
        }
    }

    private suspend fun addPickedExercise(exerciseId: String) {
        if (submitting) return
        try {
            val exercise = services.store().exercises.get(exerciseId)
            if (exercise == null) {
                alert = ForgeAlertState(SAVE_FAILED_TITLE, "Could not add exercise.")
                return
            }
            val current = draft
            if (current == null || submitting) return
            dirty = true
            draft = addExerciseToDraft(current, exercise, ::makeLocalId)
            appendedExerciseCount += 1
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            alert = ForgeAlertState(SAVE_FAILED_TITLE, "Could not add exercise.")
        }
    }

    // Leaving and saving

    /**
     * Every way out of the screen (header close, system back, gesture back) comes through here
     * while there is something to protect: the RN `usePreventRemove(dirty || submitting)`.
     */
    fun requestClose(onBack: () -> Unit) {
        if (submitting) {
            alert = ForgeAlertState("Save in progress", "Wait for the routine to finish saving before leaving.")
            return
        }
        if (!dirty) {
            onBack()
            return
        }
        if (exitPromptOpen) return
        exitPromptOpen = true
        alert = ForgeAlertState(
            title = "Discard changes?",
            message = "You have unsaved changes. Discard them?",
            buttons = listOf(
                ForgeAlertButton("Keep editing") { exitPromptOpen = false },
                ForgeAlertButton("Discard", destructive = true) {
                    dirty = false
                    exitPromptOpen = false
                    onBack()
                },
            ),
        )
    }

    fun save(onSaved: () -> Unit) {
        val current = draft ?: return
        if (submitting) return
        submitting = true

        val result = validateRoutineDraft(current)
        nameError = result.errors.name
        notesError = result.errors.notes
        if (result !is RoutineDraftValidationResult.Valid) {
            submitting = false
            alert = when {
                result.errors.name != null -> ForgeAlertState("Name required", "Give this routine a name before saving.")
                result.errors.notes != null -> ForgeAlertState(SAVE_FAILED_TITLE, "Fix the highlighted fields before saving.")
                result.errors.exercises != null -> ForgeAlertState("No exercises", "Add at least one exercise before saving.")
                else -> alert
            }
            return
        }

        viewModelScope.launch {
            try {
                services.store().routines.saveDraft(result.value.toSaveInput())
                submitting = false
                dirty = false
                onSaved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                submitting = false
                alert = ForgeAlertState(SAVE_FAILED_TITLE, "Could not save routine.")
            }
        }
    }

    fun openExercisePicker(onPick: () -> Unit) {
        if (submitting) return
        onPick()
    }

    fun dismissAlert() {
        alert = null
    }
}
