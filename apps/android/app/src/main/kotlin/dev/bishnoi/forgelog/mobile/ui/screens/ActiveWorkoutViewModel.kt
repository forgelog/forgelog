package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.application.WorkoutFinishAction
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.domain.ExerciseType
import dev.bishnoi.forgelog.core.domain.ExerciseTypeFieldDescriptor
import dev.bishnoi.forgelog.core.domain.ParsedNumber
import dev.bishnoi.forgelog.core.domain.SetFieldKey
import dev.bishnoi.forgelog.core.domain.fieldsForExerciseType
import dev.bishnoi.forgelog.core.domain.formatCompactSet
import dev.bishnoi.forgelog.core.domain.hasLoggedValue
import dev.bishnoi.forgelog.core.domain.parseSetFieldValue
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.model.SetValues
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.application.WorkoutFinishPlan
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.util.parseIsoMillis
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.ui.components.FinishWorkoutSheetState
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertButton
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlertState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- what the composables see ------------------------------------------------------------------

@Immutable
data class SetView(
    val id: String,
    /** 1-based, shown in the SET column. */
    val number: Int,
    val weight: Double?,
    val reps: Int?,
    val durationSeconds: Int?,
    val distanceMeters: Double?,
    val completed: Boolean,
    /** The PREV column text (a dash when there is no earlier set at this position). */
    val previous: String,
    val isRecord: Boolean,
    /** Changes when a failed save put the stored values back, so inputs drop what was typed. */
    val rollbackCount: Int,
) {
    fun valueFor(key: SetFieldKey): Double? = when (key) {
        SetFieldKey.WEIGHT -> weight
        SetFieldKey.REPS -> reps?.toDouble()
        SetFieldKey.DURATION -> durationSeconds?.toDouble()
        SetFieldKey.DISTANCE -> distanceMeters
    }
}

@Immutable
data class ExerciseView(
    /** The workout-exercise id (list key). */
    val id: String,
    val exerciseId: String,
    val name: String,
    val fields: List<ExerciseTypeFieldDescriptor>,
    val sets: List<SetView>,
)

@Immutable
enum class WorkoutNoticeKind { PersonalRecord, OtherWorkout }

/** A short message over the workout that goes away by itself. */
@Immutable
data class WorkoutNotice(val id: Int, val kind: WorkoutNoticeKind, val title: String, val detail: String)

@Immutable
data class ExerciseOptionsState(
    val workoutExerciseId: String,
    val exerciseId: String,
    val name: String,
    val closing: Boolean = false,
)

@Immutable
data class ActiveWorkoutUiState(
    val loading: Boolean = true,
    val loadError: String? = null,
    /** Null when there is no workout to show (RN `detail === null`). */
    val title: String? = null,
    val startedAtMs: Long = 0L,
    val preparingFinish: Boolean = false,
    val exerciseOptions: ExerciseOptionsState? = null,
    val finishSheet: FinishWorkoutSheetState? = null,
    val notice: WorkoutNotice? = null,
    /** Pending `Alert.alert` calls; the first one is on screen. */
    val alerts: List<ForgeAlertState> = emptyList(),
)

sealed interface ActiveWorkoutEvent {
    /** RN `navigation.goBack()`. */
    data object GoBack : ActiveWorkoutEvent

    /** RN `navigation.popToTop()`. */
    data object PopToTop : ActiveWorkoutEvent
}

/** What a row can ask the screen to do. One stable object, so rows can skip recomposition. */
@Stable
interface WorkoutActions {
    fun openExercise(exerciseId: String)
    fun moveExercise(workoutExerciseId: String, delta: Int)
    fun showOptions(workoutExerciseId: String)
    fun editField(
        workoutExerciseId: String,
        exerciseId: String,
        setId: String,
        field: ExerciseTypeFieldDescriptor,
        raw: String,
    )
    fun toggleComplete(workoutExerciseId: String, setId: String, completed: Boolean)
    fun removeSet(workoutExerciseId: String, setId: String)
    fun addSet(workoutExerciseId: String)
}

// ---- the source of truth behind those views ----------------------------------------------------

private data class BaseSet(
    val id: String,
    val weight: Double?,
    val reps: Int?,
    val durationSeconds: Int?,
    val distanceMeters: Double?,
    val completed: Boolean,
)

private data class BaseExercise(
    val id: String,
    val exerciseId: String,
    val name: String,
    val type: ExerciseType,
    val sets: List<BaseSet>,
)

private data class Header(val name: String, val startedAtMs: Long)

private data class Model(
    val header: Header? = null,
    val exercises: List<BaseExercise> = emptyList(),
    /** exercise id -> PREV text for each set position of the last finished workout with it. */
    val previous: Map<String, List<String>> = emptyMap(),
    val recordSetIds: Set<String> = emptySet(),
    val rollbackCount: Int = 0,
)

private fun LoggedSet.toBase() = BaseSet(id, weight, reps, durationSeconds, distanceMeters, completed)

private fun BaseSet.asSetValues() = SetValues(weight, reps, durationSeconds, distanceMeters)

private fun buildViews(model: Model): List<ExerciseView> = model.exercises.map { exercise ->
    val previous = model.previous[exercise.exerciseId]
    ExerciseView(
        id = exercise.id,
        exerciseId = exercise.exerciseId,
        name = exercise.name,
        fields = fieldsForExerciseType(exercise.type),
        sets = exercise.sets.mapIndexed { index, set ->
            SetView(
                id = set.id,
                number = index + 1,
                weight = set.weight,
                reps = set.reps,
                durationSeconds = set.durationSeconds,
                distanceMeters = set.distanceMeters,
                completed = set.completed,
                previous = previous?.getOrNull(index) ?: "–",
                isRecord = set.id in model.recordSetIds,
                rollbackCount = model.rollbackCount,
            )
        },
    )
}

private fun buildModel(
    detail: WorkoutDetail,
    previousSets: Map<String, List<LoggedSet>>,
    recordEvents: List<PersonalRecordEvent>,
    rollbackCount: Int,
): Model {
    val exercises = detail.exercises.map { we ->
        BaseExercise(
            id = we.id,
            exerciseId = we.exercise.id,
            name = we.exercise.name,
            type = requireExerciseType(we.exerciseType),
            sets = we.sets.map { it.toBase() },
        )
    }
    val types = exercises.associate { it.exerciseId to it.type }
    return Model(
        header = Header(detail.name, parseIsoMillis(detail.startedAt) ?: 0L),
        exercises = exercises,
        previous = previousSets.mapValues { (exerciseId, sets) ->
            val type = types.getValue(exerciseId)
            sets.map { formatCompactSet(type.wire, it) ?: "" }
        },
        recordSetIds = recordSetIdsOf(recordEvents),
        rollbackCount = rollbackCount,
    )
}

private fun recordSetIdsOf(events: List<PersonalRecordEvent>): Set<String> =
    events.mapNotNullTo(HashSet()) { it.loggedSetId }

// ---- personal-record toast text ----------------------------------------------------------------

private fun recordLabel(type: RecordType) = when (type) {
    RecordType.MAX_WEIGHT -> "Max weight"
    RecordType.MAX_REPS -> "Max reps"
    RecordType.MAX_VOLUME -> "Max volume"
    RecordType.EST_1RM -> "Est. 1RM"
}

/** JS `Math.round(value * 10) / 10`. */
private fun roundTenth(value: Double): Double = Math.floor(value * 10 + 0.5) / 10

private fun formatRecordValue(event: PersonalRecordEvent): String {
    val value = jsNumberToString(roundTenth(event.value))
    return when (event.recordType) {
        RecordType.MAX_REPS -> "$value reps"
        RecordType.MAX_VOLUME -> "$value kg volume"
        else -> "$value kg"
    }
}

internal fun noticeTextFor(events: List<PersonalRecordEvent>): Pair<String, String> =
    if (events.size == 1) {
        val event = events.single()
        "New personal record" to "${recordLabel(event.recordType)} · ${formatRecordValue(event)}"
    } else {
        "${events.size} new personal records" to events.joinToString(" · ") { recordLabel(it.recordType) }
    }

// ---- writes ------------------------------------------------------------------------------------

/**
 * Runs the database writes one after another, in the order the user made them, like RN's
 * serialized database. It lives in its own scope, so closing it (the screen is gone) still lets
 * every queued write finish: a value typed just before leaving is never dropped.
 */
private class WriteQueue {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val submitted = AtomicLong(0)

    /** Grows with every submitted job, so a job can tell whether another was queued behind it. */
    val submittedCount: Long get() = submitted.get()

    init {
        scope.launch {
            for (job in jobs) {
                try {
                    job()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Each job reports its own failure to the user; nothing may stop the queue.
                }
            }
        }
    }

    fun submit(job: suspend () -> Unit) {
        submitted.incrementAndGet()
        jobs.trySend(job)
    }

    /** Returns once every write queued before this call has run. Never call it from inside a job. */
    suspend fun awaitQueued() {
        val reached = CompletableDeferred<Unit>()
        if (jobs.trySend { reached.complete(Unit) }.isSuccess) reached.await()
    }

    /** No more writes will arrive; the ones already queued still run. */
    fun close() {
        jobs.close()
    }
}

/**
 * State and logic of [ActiveWorkoutScreen]: loading with RN's stale-request guard, optimistic
 * edits with rollback, serialized persistence, finish / discard flows, the PR toast.
 */
class ActiveWorkoutViewModel(
    private val services: AppServices,
    private val workoutId: String,
) : ViewModel() {
    private val _ui = MutableStateFlow(ActiveWorkoutUiState())
    val ui: StateFlow<ActiveWorkoutUiState> = _ui.asStateFlow()

    private val modelLock = Any()

    @Volatile
    private var model = Model()

    private val _exercises = MutableStateFlow<List<ExerciseView>>(emptyList())

    /** The rows, always in step with [model] (building them is a few small allocations). */
    val exercises: StateFlow<List<ExerciseView>> = _exercises.asStateFlow()

    /** How many local edits [model] has had. Guarded by [modelLock]. */
    private var editCount = 0L

    private fun setModel(next: Model, views: List<ExerciseView> = buildViews(next)) {
        synchronized(modelLock) {
            model = next
            _exercises.value = views
        }
    }

    private inline fun updateModel(change: (Model) -> Model) {
        synchronized(modelLock) {
            val next = change(model)
            editCount++
            model = next
            _exercises.value = buildViews(next)
        }
    }

    private val eventChannel = Channel<ActiveWorkoutEvent>(Channel.BUFFERED)
    val events: Flow<ActiveWorkoutEvent> = eventChannel.receiveAsFlow()

    private val queue = WriteQueue()
    private val reloadRequestId = AtomicLong(0)
    private val rollbackCount = AtomicInteger(0)
    private val reorderPending = AtomicBoolean(false)
    private var noticeId = 0

    /** The active workouts seen so far, to tell when the watch brings another. Null until first read. */
    private var knownWorkoutIds: Set<String>? = null

    @Volatile
    private var focused = false

    @Volatile
    private var exitWhenFocused = false

    /** For the exercise count the list last scrolled for (survives leaving and re-entering the screen). */
    var lastExerciseCount: Int? = null

    private val unsubscribeSync: () -> Unit

    init {
        unsubscribeSync = services.syncSignal.subscribeApplied {
            viewModelScope.launch { onMailboxApplied() }
        }
        viewModelScope.launch { readKnownWorkouts() }
    }

    override fun onCleared() {
        unsubscribeSync()
        queue.close()
    }

    // ---- loading ----

    /**
     * Runs while the screen is in front (RN `useFocusEffect`). Finishes only when the screen
     * leaves, which also discards any load still in flight.
     */
    suspend fun onFocused(pickedExercisePending: Boolean): Nothing {
        focused = true
        try {
            if (exitWhenFocused) {
                exitWhenFocused = false
                eventChannel.trySend(ActiveWorkoutEvent.GoBack)
            } else {
                // RN shows the loading state unless an exercise was just picked; here it is also
                // skipped when there is already something to show, so coming back is flash-free.
                reload(showLoading = !pickedExercisePending && model.header == null)
            }
            awaitCancellation()
        } finally {
            focused = false
            reloadRequestId.incrementAndGet()
        }
    }

    /** [reload] for callers inside a queued write, which must not wait for the queue themselves. */
    private fun requestReload(showLoading: Boolean) {
        viewModelScope.launch { reload(showLoading) }
    }

    /**
     * Reads the workout once every write queued so far has reached the database, and shows it only
     * if nothing was edited meanwhile. Otherwise the old values would replace an edit on screen
     * that is still waiting to be saved.
     */
    private suspend fun reload(showLoading: Boolean) {
        val requestId = reloadRequestId.incrementAndGet()

        fun isCurrent() = reloadRequestId.get() == requestId
        if (showLoading) _ui.update { it.copy(loading = true) }
        _ui.update { it.copy(loadError = null) }
        try {
            val editsBefore = synchronized(modelLock) { editCount }
            val submittedBefore = queue.submittedCount
            queue.awaitQueued()
            val store = services.store()
            val detail = store.workouts.getDetail(workoutId)
            if (!isCurrent()) return
            if (detail == null) {
                setModel(Model())
                _ui.update { it.copy(title = null, loadError = "Workout not found.") }
                return
            }
            val previousSets = detail.exercises.associate { we ->
                we.exercise.id to store.workouts.getPreviousExerciseSets(we.exercise.id, workoutId)
            }
            val recordEvents = services.activeWorkout().getActiveWorkoutRecordEvents(workoutId)
            if (!isCurrent()) return
            val (built, views) = withContext(Dispatchers.Default) {
                val built = buildModel(detail, previousSets, recordEvents, rollbackCount.get())
                built to buildViews(built)
            }
            if (!isCurrent()) return
            val applied = synchronized(modelLock) {
                val unedited = editCount == editsBefore && queue.submittedCount == submittedBefore
                if (unedited) setModel(built, views)
                unedited
            }
            if (!applied) {
                // The user edited something while this was reading; read again after that write.
                requestReload(showLoading)
                return
            }
            _ui.update { it.copy(title = detail.name, startedAtMs = built.header?.startedAtMs ?: 0L) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent()) return
            setModel(Model())
            _ui.update { it.copy(title = null, loadError = "Could not load workout.") }
        } finally {
            if (isCurrent()) _ui.update { it.copy(loading = false) }
        }
    }

    private suspend fun readKnownWorkouts() {
        try {
            val ids = services.store().workouts.listActive().map { it.id }.toSet()
            if (knownWorkoutIds == null) knownWorkoutIds = ids
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The workout's own load reports a database problem.
        }
    }

    /** Leaves only if this workout was closed. Another one arriving from the watch is just announced. */
    private suspend fun onMailboxApplied() {
        try {
            val active = services.store().workouts.listActive()
            val known = knownWorkoutIds
            knownWorkoutIds = active.map { it.id }.toSet()
            if (active.none { it.id == workoutId }) {
                if (focused) eventChannel.trySend(ActiveWorkoutEvent.GoBack) else exitWhenFocused = true
                return
            }
            active.firstOrNull { known != null && it.id != workoutId && it.id !in known }?.let {
                showNotice(
                    WorkoutNoticeKind.OtherWorkout,
                    "${it.name} was also started on your watch",
                    "Switch to it from the Workout tab",
                )
            }
            reload(showLoading = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reload(showLoading = false)
        }
    }

    private suspend fun refreshRecordSetIds() {
        val events = services.activeWorkout().getActiveWorkoutRecordEvents(workoutId)
        val ids = recordSetIdsOf(events)
        updateModel { it.copy(recordSetIds = ids) }
    }

    // ---- optimistic patches ----

    private fun patchExercise(workoutExerciseId: String, change: (BaseExercise) -> BaseExercise) {
        updateModel { current ->
            if (current.header == null) {
                current
            } else {
                current.copy(exercises = current.exercises.map { if (it.id == workoutExerciseId) change(it) else it })
            }
        }
    }

    private fun patchSet(workoutExerciseId: String, setId: String, change: (BaseSet) -> BaseSet) =
        patchExercise(workoutExerciseId) { exercise ->
            exercise.copy(sets = exercise.sets.map { if (it.id == setId) change(it) else it })
        }

    private fun alert(title: String, message: String, buttons: List<ForgeAlertButton> = listOf(ForgeAlertButton("OK"))) {
        _ui.update { it.copy(alerts = it.alerts + ForgeAlertState(title, message, buttons)) }
    }

    fun alertClosed() {
        _ui.update { it.copy(alerts = it.alerts.drop(1)) }
    }

    /** A failed write: tell the user and reload what is really stored (RN `reload()`). */
    private fun rollback(message: String) {
        alert(SAVE_FAILED_TITLE, message)
        rollbackCount.incrementAndGet()
        requestReload(showLoading = true)
    }

    // ---- picked exercise ----

    /** Adds the exercise chosen in the library. Call once per pick. */
    fun addPickedExercise(exerciseId: String) {
        queue.submit {
            try {
                services.activeWorkout().addExerciseToWorkout(workoutId, exerciseId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                alert(SAVE_FAILED_TITLE, "Could not add exercise.")
            }
            requestReload(showLoading = false)
        }
    }

    // ---- edits ----

    fun addSet(workoutExerciseId: String) {
        queue.submit {
            try {
                val created = services.activeWorkout().addSetToWorkout(workoutExerciseId)
                patchExercise(workoutExerciseId) { it.copy(sets = it.sets + created.toBase()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                alert(SAVE_FAILED_TITLE, "Could not add set.")
            }
        }
    }

    fun moveExercise(exerciseId: String, delta: Int) {
        val current = model
        if (reorderPending.get() || current.header == null) return
        val index = current.exercises.indexOfFirst { it.id == exerciseId }
        val target = index + delta
        if (index < 0 || target < 0 || target >= current.exercises.size) return
        reorderPending.set(true)
        updateModel { m ->
            val from = m.exercises.indexOfFirst { it.id == exerciseId }
            val to = from + delta
            if (from < 0 || to < 0 || to >= m.exercises.size) {
                m
            } else {
                val list = m.exercises.toMutableList()
                val moved = list[from]
                list[from] = list[to]
                list[to] = moved
                m.copy(exercises = list)
            }
        }
        queue.submit {
            try {
                services.activeWorkout().moveExerciseInWorkout(exerciseId, delta)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rollback("Could not reorder exercise.")
            } finally {
                reorderPending.set(false)
            }
        }
    }

    fun editSetField(
        workoutExerciseId: String,
        exerciseId: String,
        setId: String,
        field: ExerciseTypeFieldDescriptor,
        raw: String,
    ) {
        val value = when (val parsed = parseSetFieldValue(field, raw)) {
            ParsedNumber.Rejected -> return
            ParsedNumber.Cleared -> null
            is ParsedNumber.Value -> parsed.value
        }
        val update: LoggedSetValueUpdate
        when (field.key) {
            SetFieldKey.WEIGHT -> {
                patchSet(workoutExerciseId, setId) { it.copy(weight = value) }
                update = LoggedSetValueUpdate(weight = Opt.Of(value))
            }
            SetFieldKey.REPS -> {
                patchSet(workoutExerciseId, setId) { it.copy(reps = value?.toInt()) }
                update = LoggedSetValueUpdate(reps = Opt.Of(value?.toInt()))
            }
            SetFieldKey.DURATION -> {
                patchSet(workoutExerciseId, setId) { it.copy(durationSeconds = value?.toInt()) }
                update = LoggedSetValueUpdate(durationSeconds = Opt.Of(value?.toInt()))
            }
            SetFieldKey.DISTANCE -> {
                patchSet(workoutExerciseId, setId) { it.copy(distanceMeters = value) }
                update = LoggedSetValueUpdate(distanceMeters = Opt.Of(value))
            }
        }
        queue.submit {
            try {
                services.activeWorkout().updateSetAndRecomputeRecords(setId, exerciseId, update)
                refreshRecordSetIds()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rollback("Could not save field value.")
            }
        }
    }

    fun toggleComplete(workoutExerciseId: String, setId: String, completed: Boolean) {
        val exercise = model.exercises.firstOrNull { it.id == workoutExerciseId } ?: return
        if (completed) {
            val set = exercise.sets.firstOrNull { it.id == setId }
            if (set == null || !hasLoggedValue(exercise.type.wire, set.asSetValues())) {
                alert("Missing values", "Enter reps (or time) before marking this set complete.")
                return
            }
        }
        patchSet(workoutExerciseId, setId) { it.copy(completed = completed) }
        queue.submit {
            try {
                if (completed) {
                    val result = services.activeWorkout().completeSet(setId, exercise.exerciseId)
                    refreshRecordSetIds()
                    if (result.recordEvents.isNotEmpty()) showRecordToast(result.recordEvents)
                } else {
                    services.activeWorkout().uncompleteSet(setId, exercise.exerciseId)
                    refreshRecordSetIds()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rollback("Could not save set status.")
            }
        }
    }

    fun removeSet(workoutExerciseId: String, setId: String) {
        val exerciseId = model.exercises.firstOrNull { it.id == workoutExerciseId }?.exerciseId ?: return
        patchExercise(workoutExerciseId) { exercise -> exercise.copy(sets = exercise.sets.filter { it.id != setId }) }
        queue.submit {
            try {
                services.activeWorkout().deleteSet(setId, exerciseId)
                refreshRecordSetIds()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rollback("Could not delete set.")
            }
        }
    }

    // ---- exercise options ----

    fun showExerciseOptions(workoutExerciseId: String) {
        val exercise = model.exercises.firstOrNull { it.id == workoutExerciseId } ?: return
        _ui.update { it.copy(exerciseOptions = ExerciseOptionsState(exercise.id, exercise.exerciseId, exercise.name)) }
    }

    fun closeExerciseOptions() {
        _ui.update { it.copy(exerciseOptions = it.exerciseOptions?.copy(closing = true)) }
    }

    fun exerciseOptionsClosed() {
        _ui.update { it.copy(exerciseOptions = null) }
    }

    fun confirmRemoveExercise() {
        val options = _ui.value.exerciseOptions ?: return
        closeExerciseOptions()
        alert(
            "Remove exercise",
            "Remove ${options.name} from this workout?",
            listOf(
                ForgeAlertButton("Cancel"),
                ForgeAlertButton("Remove", destructive = true, onPress = { removeExercise(options) }),
            ),
        )
    }

    private fun removeExercise(options: ExerciseOptionsState) {
        queue.submit {
            try {
                services.activeWorkout().deleteExerciseFromWorkout(options.workoutExerciseId, options.exerciseId)
                refreshRecordSetIds()
                updateModel { m -> m.copy(exercises = m.exercises.filter { it.id != options.workoutExerciseId }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rollback("Could not remove exercise.")
            }
        }
    }

    // ---- finishing and discarding ----

    fun finish() {
        val current = model
        val hasCompletedSet = current.exercises.any { exercise -> exercise.sets.any { it.completed } }
        if (current.header == null || !hasCompletedSet) {
            alert("No sets completed", "Complete at least one set before finishing.")
            return
        }
        if (_ui.value.preparingFinish) return
        _ui.update { it.copy(preparingFinish = true) }
        // Queued behind every pending edit, so the plan sees all of them.
        queue.submit {
            try {
                val plan = services.activeWorkout().getWorkoutFinishPlan(workoutId)
                _ui.update {
                    it.copy(
                        finishSheet = FinishWorkoutSheetState(
                            plan = plan,
                            routineName = if (plan is WorkoutFinishPlan.Freestyle) plan.suggestedName else "",
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                alert("Finish failed", "Could not prepare this workout for finishing.")
            } finally {
                _ui.update { it.copy(preparingFinish = false) }
            }
        }
    }

    fun closeFinishSheet() {
        _ui.update { it.copy(finishSheet = it.finishSheet?.copy(closing = true)) }
    }

    fun finishSheetClosed() {
        _ui.update { it.copy(finishSheet = null) }
    }

    fun finishRoutineNameChanged(name: String) {
        _ui.update { it.copy(finishSheet = it.finishSheet?.copy(routineName = name)) }
    }

    fun finishWithAction(action: WorkoutFinishAction) {
        _ui.update { it.copy(finishSheet = it.finishSheet?.copy(saving = true, error = null)) }
        queue.submit {
            try {
                services.activeWorkout().finishWorkoutWithRoutineAction(workoutId, action)
                eventChannel.trySend(ActiveWorkoutEvent.PopToTop)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        finishSheet = it.finishSheet?.copy(
                            saving = false,
                            error = "Could not finish this workout. Your workout is still active.",
                        ),
                    )
                }
            }
        }
    }

    fun discard() {
        alert(
            "Discard workout",
            "This workout will be permanently deleted.",
            listOf(
                ForgeAlertButton("Cancel"),
                ForgeAlertButton("Discard", destructive = true, onPress = ::discardConfirmed),
            ),
        )
    }

    private fun discardConfirmed() {
        queue.submit {
            try {
                services.activeWorkout().discardWorkout(workoutId)
                eventChannel.trySend(ActiveWorkoutEvent.PopToTop)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                alert(SAVE_FAILED_TITLE, "Could not discard workout.")
            }
        }
    }

    // ---- toast ----

    private fun showRecordToast(events: List<PersonalRecordEvent>) {
        val (title, detail) = noticeTextFor(events)
        showNotice(WorkoutNoticeKind.PersonalRecord, title, detail)
    }

    private fun showNotice(kind: WorkoutNoticeKind, title: String, detail: String) {
        val id = synchronized(this) { ++noticeId }
        _ui.update { it.copy(notice = WorkoutNotice(id, kind, title, detail)) }
    }

    fun noticeHidden(id: Int) {
        _ui.update { if (it.notice?.id == id) it.copy(notice = null) else it }
    }
}
