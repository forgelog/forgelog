package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.DataStore
import dev.bishnoi.forgelog.sync.ExerciseEntry
import dev.bishnoi.forgelog.sync.NewExercise
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.Patch
import dev.bishnoi.forgelog.sync.SetEntry
import dev.bishnoi.forgelog.sync.SetValuesPatch
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.addSet
import dev.bishnoi.forgelog.sync.deleteExercise
import dev.bishnoi.forgelog.sync.deleteSet
import dev.bishnoi.forgelog.sync.discard
import dev.bishnoi.forgelog.sync.finish
import dev.bishnoi.forgelog.sync.materialize
import dev.bishnoi.forgelog.sync.setSetCompleted
import dev.bishnoi.forgelog.sync.setSetType
import dev.bishnoi.forgelog.sync.startWorkout
import dev.bishnoi.forgelog.sync.updateSetValues
import dev.bishnoi.forgelog.wear.logic.ExerciseType
import dev.bishnoi.forgelog.wear.logic.RecordType
import dev.bishnoi.forgelog.wear.logic.SetPerformance
import dev.bishnoi.forgelog.wear.logic.computeRecords
import dev.bishnoi.forgelog.wear.logic.newId
import dev.bishnoi.forgelog.wear.logic.nextSetType
import dev.bishnoi.forgelog.wear.logic.requireExerciseType
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class ActiveWorkoutExistsException(val workoutId: String) :
    IllegalStateException("An active workout already exists: $workoutId")

enum class WorkoutStorageStatus { AVAILABLE, UNAVAILABLE }

/**
 * What the UI does with workouts. Every edit is one DataStore update of a [WorkoutRecord] made
 * with the shared edit functions; [onChanged] tells the sync engine afterwards.
 */
class WorkoutRepository(
    private val store: DataStore<WorkoutState>,
    private val references: ReferenceRepository,
    private val now: () -> Instant = Instant::now,
    private val newId: () -> String = ::newId,
    private val onChanged: () -> Unit = {},
) {
    val state: Flow<WorkoutState> = store.data
    /** The workout to offer on the home screen. A screen that shows one workout follows it by id instead. */
    val activeWorkout: Flow<ActiveWorkout?> = activeWorkoutFlow { it.activeWorkout }

    fun activeWorkout(workoutId: String): Flow<ActiveWorkout?> = activeWorkoutFlow { it.activeWorkout(workoutId) }

    fun activeWorkoutWithExercise(workoutExerciseId: String): Flow<ActiveWorkout?> =
        activeWorkoutFlow { it.activeWorkoutWithExercise(workoutExerciseId) }

    private fun activeWorkoutFlow(select: (WorkoutState) -> ActiveWorkout?): Flow<ActiveWorkout?> = state
        .map(select)
        .catch { error ->
            error.rethrowIfCancellation()
            emit(null)
        }

    val storageStatus: Flow<WorkoutStorageStatus> = state
        .map { WorkoutStorageStatus.AVAILABLE }
        .catch { error ->
            error.rethrowIfCancellation()
            emit(WorkoutStorageStatus.UNAVAILABLE)
        }
        .distinctUntilChanged()

    /** Finished or discarded workouts the phone has not acknowledged yet. */
    val waitingForPhone: Flow<Int> = state
        .map { s -> s.open.values.count { !it.isActive && s.isPending(it) } }
        .catch { error ->
            error.rethrowIfCancellation()
            emit(0)
        }
        .distinctUntilChanged()

    suspend fun startWorkout(routineId: String, name: String? = null): ActiveWorkout {
        var started: ActiveWorkout? = null
        update { current ->
            current.currentRecord?.let { throw ActiveWorkoutExistsException(it.workoutId) }
            create(current, routineId, name).also { started = it.activeWorkout }
        }
        return requireNotNull(started)
    }

    suspend fun startOrResumeWorkout(routineId: String, name: String? = null): ActiveWorkout {
        var selected: ActiveWorkout? = null
        update { current ->
            current.activeWorkout?.let {
                selected = it
                return@update current
            }
            create(current, routineId, name).also { selected = it.activeWorkout }
        }
        return requireNotNull(selected)
    }

    private suspend fun create(current: WorkoutState, routineId: String, name: String?): WorkoutState {
        val reference = requireNotNull(references.workoutReference(routineId)) { "Routine not found: $routineId" }
        val routine = reference.routine
        val startedAtMs = maxOf(now().toEpochMilli(), (current.open.values.maxOfOrNull { it.startedAtMs } ?: -1L) + 1)
        val workoutId = newId()
        val initialRecords = mutableMapOf<String, Map<String, Double>>()
        val exercises = routine.exercises.sortedBy { it.position }.map { routineExercise ->
            val type = requireExerciseType(routineExercise.exerciseType)
            val exerciseId = newId()
            initialRecords[exerciseId] = reference.recordsByExercise[routineExercise.exerciseId].orEmpty()
            NewExercise(
                id = exerciseId,
                exerciseId = routineExercise.exerciseId,
                exerciseName = routineExercise.exerciseName,
                exerciseType = type.value,
                position = routineExercise.position,
                sourceRoutineExerciseId = routineExercise.id,
                supersetGroupId = routineExercise.supersetGroupId,
                sets = routineExercise.sets.sortedBy { it.position }.map { set ->
                    NewSet(
                        id = newId(),
                        setType = set.setType,
                        position = set.position,
                        weight = set.targetWeight,
                        reps = set.targetReps,
                        durationSeconds = set.targetDurationSeconds,
                        distanceMeters = set.targetDistanceMeters,
                        sourceRoutineSetId = set.id,
                    )
                },
            )
        }
        val record = startWorkout(
            workoutId = workoutId,
            startedAtMs = startedAtMs,
            writer = Writer.WATCH,
            name = name ?: routine.name,
            routineId = routineId,
            routineStructureVersion = 1,
            bodyweightKg = references.currentProfile()?.bodyweightKg,
            exercises = exercises,
        )
        return current.copy(
            open = current.open + (workoutId to record),
            uiOverlay = current.uiOverlay + (workoutId to WorkoutUiOverlay(initialRecords = initialRecords)),
            inUseId = workoutId,
        )
    }

    /** Keeps this the current workout, also when the phone starts a newer one. Nothing to sync: only the watch uses it. */
    suspend fun markInUse(workoutId: String) {
        store.updateData { if (it.open[workoutId]?.isActive == true) it.copy(inUseId = workoutId) else it }
    }

    suspend fun updateSetValues(setId: String, weight: Double?, reps: Int?) {
        editSet(setId) { record, nowMs ->
            record.updateSetValues(nowMs, Writer.WATCH, setId, SetValuesPatch(weight = Patch.To(weight), reps = Patch.To(reps)))
        }
    }

    suspend fun updateSetDuration(setId: String, durationSeconds: Int?) {
        editSet(setId) { record, nowMs ->
            record.updateSetValues(nowMs, Writer.WATCH, setId, SetValuesPatch(durationSeconds = Patch.To(durationSeconds)))
        }
    }

    suspend fun updateSetDistance(setId: String, distanceMeters: Double?) {
        editSet(setId) { record, nowMs ->
            record.updateSetValues(nowMs, Writer.WATCH, setId, SetValuesPatch(distanceMeters = Patch.To(distanceMeters)))
        }
    }

    suspend fun cycleSetType(setId: String) {
        editSet(setId) { record, nowMs ->
            val set = record.liveSet(setId)
            record.setSetType(nowMs, Writer.WATCH, setId, nextSetType(set.setType.value))
        }
    }

    /** Returns the record types this completion newly beat (against the phone's baseline), once each per exercise. */
    suspend fun markSetCompleted(setId: String, completed: Boolean): List<RecordType> {
        var newlyAlerted = emptyList<RecordType>()
        update { current ->
            val record = current.requireActive("Set not found: $setId") { it.hasLiveSet(setId) }
            val edited = record.setSetCompleted(now().toEpochMilli(), Writer.WATCH, setId, completed)
            var overlay = current.uiOverlay[record.workoutId] ?: WorkoutUiOverlay()
            if (completed) {
                val exercise = edited.materialize().exercises.first { e -> e.sets.any { it.id == setId } }
                val type = ExerciseType.fromValue(exercise.exerciseType) ?: ExerciseType.WEIGHT_REPS
                val candidates = computeRecords(
                    exercise.sets.filter { it.completed }.map { SetPerformance(it.weight, it.reps, type, it.setType) },
                )
                val alreadyAlerted = overlay.alertedRecordTypes[exercise.id].orEmpty()
                val baseline = overlay.initialRecords[exercise.id].orEmpty()
                newlyAlerted = candidates.filter { (recordType, value) ->
                    baseline[recordType.value]?.let { value > it } == true && recordType.value !in alreadyAlerted
                }.keys.toList()
                overlay = overlay.copy(
                    alertedRecordTypes = overlay.alertedRecordTypes + (exercise.id to (alreadyAlerted + newlyAlerted.map { it.value })),
                )
            }
            current.copy(open = current.open + (record.workoutId to edited), uiOverlay = current.uiOverlay + (record.workoutId to overlay))
        }
        return newlyAlerted
    }

    suspend fun addSet(workoutExerciseId: String): ActiveLoggedSet {
        val setId = newId()
        var edited: WorkoutRecord? = null
        editExercise(workoutExerciseId) { record, nowMs ->
            record.addSet(nowMs, Writer.WATCH, workoutExerciseId, NewSet(id = setId)).also { edited = it }
        }
        val exercises = requireNotNull(edited).materialize().toActiveWorkout(null).exercises
        return exercises.first { it.id == workoutExerciseId }.sets.first { it.id == setId }
    }

    suspend fun removeSet(setId: String) {
        editSet(setId) { record, nowMs -> record.deleteSet(nowMs, Writer.WATCH, setId) }
    }

    suspend fun deleteExercise(workoutExerciseId: String) {
        update { current ->
            val record = current.requireActive("Exercise not found: $workoutExerciseId") { it.hasLiveExercise(workoutExerciseId) }
            val edited = record.deleteExercise(now().toEpochMilli(), Writer.WATCH, workoutExerciseId)
            val overlay = current.uiOverlay[record.workoutId]?.let {
                it.copy(
                    initialRecords = it.initialRecords - workoutExerciseId,
                    alertedRecordTypes = it.alertedRecordTypes - workoutExerciseId,
                )
            }
            current.copy(
                open = current.open + (record.workoutId to edited),
                uiOverlay = if (overlay == null) current.uiOverlay else current.uiOverlay + (record.workoutId to overlay),
            )
        }
    }

    suspend fun discardWorkout(workoutId: String) {
        update { current ->
            val record = requireNotNull(current.open[workoutId]?.takeIf { it.isActive }) { "Active workout not found: $workoutId" }
            current.copy(
                open = current.open + (workoutId to record.discard(now().toEpochMilli(), Writer.WATCH)),
                uiOverlay = current.uiOverlay - workoutId,
            )
        }
    }

    /** Finishes the workout. One that is finished but not yet acknowledged is left alone; an unknown id throws. */
    suspend fun finishWorkout(workoutId: String) {
        update { current ->
            val record = requireNotNull(current.open[workoutId]) { "Workout not found: $workoutId" }
            if (!record.isActive) return@update current
            current.copy(
                open = current.open + (workoutId to record.finish(now().toEpochMilli(), Writer.WATCH)),
                uiOverlay = current.uiOverlay - workoutId,
            )
        }
    }

    suspend fun currentActiveWorkout(): ActiveWorkout? = state.first().activeWorkout

    private suspend fun editSet(setId: String, change: (WorkoutRecord, Long) -> WorkoutRecord) =
        editOwner("Set not found: $setId", { it.hasLiveSet(setId) }, change)

    private suspend fun editExercise(workoutExerciseId: String, change: (WorkoutRecord, Long) -> WorkoutRecord) =
        editOwner("Exercise not found: $workoutExerciseId", { it.hasLiveExercise(workoutExerciseId) }, change)

    /** Edits the active workout that has the set or exercise, which need not be the current one. */
    private suspend fun editOwner(
        notFound: String,
        owns: (WorkoutRecord) -> Boolean,
        change: (WorkoutRecord, Long) -> WorkoutRecord,
    ) {
        update { current ->
            val record = current.requireActive(notFound, owns)
            current.copy(open = current.open + (record.workoutId to change(record, now().toEpochMilli())))
        }
    }

    private suspend fun update(transform: suspend (WorkoutState) -> WorkoutState) {
        store.updateData { transform(it) }
        onChanged()
    }

    private fun WorkoutState.requireActive(notFound: String, owns: (WorkoutRecord) -> Boolean): WorkoutRecord =
        requireNotNull(open.values.firstOrNull { it.isActive && owns(it) }) { notFound }
}

private fun WorkoutRecord.liveSet(setId: String): SetEntry.Live =
    exercises.flatMap { (it as? ExerciseEntry.Live)?.sets.orEmpty() }
        .firstOrNull { it.id == setId } as? SetEntry.Live
        ?: throw IllegalArgumentException("Set not found: $setId")

private fun Throwable.rethrowIfCancellation() {
    if (this is CancellationException) throw this
}
