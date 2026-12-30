package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.ActiveWorkoutSummary
import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.nowMs
import dev.bishnoi.forgelog.core.db.setTypeOf
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.SourceRef
import dev.bishnoi.forgelog.core.model.Workout
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.model.WorkoutExercise
import dev.bishnoi.forgelog.core.model.WorkoutExerciseDetail
import dev.bishnoi.forgelog.core.util.toIsoString
import dev.bishnoi.forgelog.sync.ExerciseEntry
import dev.bishnoi.forgelog.sync.Lifecycle
import dev.bishnoi.forgelog.sync.MaterializedWorkout
import dev.bishnoi.forgelog.sync.NewExercise
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.Patch
import dev.bishnoi.forgelog.sync.SetEntry
import dev.bishnoi.forgelog.sync.SetValuesPatch
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.addExercise
import dev.bishnoi.forgelog.sync.addSet
import dev.bishnoi.forgelog.sync.deleteExercise
import dev.bishnoi.forgelog.sync.deleteSet
import dev.bishnoi.forgelog.sync.discard
import dev.bishnoi.forgelog.sync.finish
import dev.bishnoi.forgelog.sync.materialize
import dev.bishnoi.forgelog.sync.moveExercise
import dev.bishnoi.forgelog.sync.rename
import dev.bishnoi.forgelog.sync.setSetCompleted
import dev.bishnoi.forgelog.sync.setSetType
import dev.bishnoi.forgelog.sync.startWorkout
import dev.bishnoi.forgelog.sync.updateSetValues

/**
 * Workouts in progress, edited as protocol 3 records. An edit addresses the active record that
 * owns the set, exercise or workout id it names, so a second active workout (one started on the
 * watch) never blocks the first.
 */
object ActiveWorkouts {
    private const val SET_NOT_FOUND = "Set not found"
    private const val EXERCISE_NOT_FOUND = "Workout exercise not found"
    private const val WORKOUT_NOT_FOUND = "Active workout not found"
    private val WRITER = Writer.PHONE

    private fun row(workout: MaterializedWorkout) = Workout(
        id = workout.workoutId,
        routineId = workout.routineId,
        name = workout.name,
        startedAt = toIsoString(workout.startedAtMs),
        endedAt = null,
        notes = workout.notes,
        bodyweightKg = workout.bodyweightKg,
        routineStructureVersion = workout.routineStructureVersion?.toInt(),
    )

    suspend fun getActive(db: DatabaseExecutor): Workout? = WorkoutRecords.current(db)?.let { row(it.materialize()) }

    /** Every workout in progress, most recently started first. There can be two after one was started on each device. */
    suspend fun listActive(db: DatabaseExecutor): List<ActiveWorkoutSummary> = WorkoutRecords.active(db).map { record ->
        val workout = record.materialize()
        ActiveWorkoutSummary(
            id = workout.workoutId,
            name = workout.name,
            startedAtMs = workout.startedAtMs,
            // An active workout still has the stamp it was started with.
            startedOn = record.lifecycle.stamp.writer,
            completedSets = workout.exercises.sumOf { exercise -> exercise.sets.count { it.completed } },
        )
    }

    suspend fun getDetail(db: DatabaseExecutor, workoutId: String): WorkoutDetail? {
        val record = WorkoutRecords.find(db, workoutId) ?: return Workouts.getWorkoutDetail(db, workoutId)
        return when (record.lifecycle.value) {
            Lifecycle.Discarded -> null
            is Lifecycle.Finished -> Workouts.getWorkoutDetail(db, workoutId)
            Lifecycle.Active -> detail(db, record.materialize())
        }
    }

    private fun placeholderExercise(exerciseId: String, name: String, exerciseType: String) = Exercise(
        id = exerciseId,
        name = name,
        muscleGroup = "other",
        equipment = "",
        exerciseType = requireExerciseType(exerciseType).wire,
        isCustom = false,
        instructions = emptyList(),
        images = emptyList(),
        secondaryMuscles = emptyList(),
        createdAt = toIsoString(0),
    )

    private suspend fun detail(db: DatabaseExecutor, workout: MaterializedWorkout): WorkoutDetail {
        val catalog = Exercises.getExercisesById(db, workout.exercises.map { it.exerciseId })
        val exercises = workout.exercises.mapIndexed { exercisePosition, exercise ->
            WorkoutExerciseDetail(
                id = exercise.id,
                workoutId = workout.workoutId,
                exerciseId = exercise.exerciseId,
                position = exercisePosition,
                sourceRoutineExercise = SourceRef.of(exercise.sourceRoutineExerciseId),
                supersetGroupId = exercise.supersetGroupId,
                exerciseType = requireExerciseType(exercise.exerciseType).wire,
                notes = exercise.notes,
                exercise = catalog[exercise.exerciseId]
                    ?: placeholderExercise(exercise.exerciseId, exercise.exerciseName, exercise.exerciseType),
                sets = exercise.sets.mapIndexed { setPosition, set ->
                    LoggedSet(
                        id = set.id,
                        workoutExerciseId = exercise.id,
                        position = setPosition,
                        sourceRoutineSet = SourceRef.of(set.sourceRoutineSetId),
                        setType = setTypeOf(set.setType),
                        weight = set.weight,
                        reps = set.reps,
                        durationSeconds = set.durationSeconds,
                        distanceMeters = set.distanceMeters,
                        rpe = set.rpe,
                        completed = set.completed,
                        completedAt = set.completedAtMs?.let(::toIsoString),
                    )
                },
            )
        }
        val row = row(workout)
        return WorkoutDetail(
            id = row.id,
            routineId = row.routineId,
            name = row.name,
            startedAt = row.startedAt,
            endedAt = row.endedAt,
            notes = row.notes,
            bodyweightKg = row.bodyweightKg,
            routineStructureVersion = row.routineStructureVersion,
            exercises = exercises,
        )
    }

    /** Starts a workout, or returns the one already in progress. */
    suspend fun start(db: DatabaseExecutor, routineId: String? = null, name: String? = null, nowMs: Long? = null): Workout {
        getActive(db)?.let { return it }
        val routine = if (!routineId.isNullOrEmpty()) Routines.getRoutineDetail(db, routineId) else null
        val record = startWorkout(
            workoutId = db.newId(),
            startedAtMs = nowMs ?: db.nowMs(),
            writer = WRITER,
            name = name ?: routine?.name ?: "Workout",
            routineId = routineId,
            routineStructureVersion = if (routine != null) 1L else null,
            bodyweightKg = Profiles.getProfile(db).bodyweightKg,
            exercises = routine?.exercises?.map { exercise ->
                NewExercise(
                    id = db.newId(),
                    exerciseId = exercise.exerciseId,
                    exerciseName = exercise.exercise.name,
                    exerciseType = exercise.exerciseType,
                    position = exercise.position,
                    sourceRoutineExerciseId = exercise.id,
                    supersetGroupId = exercise.supersetGroupId,
                    notes = exercise.notes,
                    sets = exercise.sets.map { set ->
                        NewSet(
                            id = db.newId(),
                            setType = set.setType.wire,
                            position = set.position,
                            weight = set.targetWeight,
                            reps = set.targetReps,
                            durationSeconds = set.targetDurationSeconds,
                            distanceMeters = set.targetDistanceMeters,
                            sourceRoutineSetId = set.id,
                        )
                    },
                )
            }.orEmpty(),
        )
        WorkoutRecords.save(db, record)
        return row(record.materialize())
    }

    private suspend fun activeById(db: DatabaseExecutor, workoutId: String): WorkoutRecord =
        WorkoutRecords.find(db, workoutId)?.takeIf { it.isActive } ?: throw IllegalStateException(WORKOUT_NOT_FOUND)

    private fun WorkoutRecord.hasLiveExercise(id: String) = exercises.any { it is ExerciseEntry.Live && it.id == id }

    private fun WorkoutRecord.hasLiveSet(id: String) = exercises.any { e ->
        e is ExerciseEntry.Live && e.sets.any { it is SetEntry.Live && it.id == id }
    }

    /** The active workout that has this live set or exercise, or null (for example a stale callback). */
    suspend fun workoutOfSet(db: DatabaseExecutor, setId: String): String? =
        WorkoutRecords.active(db).firstOrNull { it.hasLiveSet(setId) }?.workoutId

    suspend fun workoutOfExercise(db: DatabaseExecutor, workoutExerciseId: String): String? =
        WorkoutRecords.active(db).firstOrNull { it.hasLiveExercise(workoutExerciseId) }?.workoutId

    /** Applies [change] to the active record for which [owns] is true and saves it. Returns that workout's id. */
    private suspend fun editOwner(
        db: DatabaseExecutor,
        notFound: String,
        owns: (WorkoutRecord) -> Boolean,
        change: (WorkoutRecord) -> WorkoutRecord,
    ): String {
        val record = WorkoutRecords.active(db).firstOrNull(owns) ?: throw IllegalArgumentException(notFound)
        val updated = change(record)
        if (updated != record) WorkoutRecords.save(db, updated)
        return record.workoutId
    }

    suspend fun addExercise(db: DatabaseExecutor, workoutId: String, exerciseId: String, nowMs: Long? = null): WorkoutExercise {
        val exercise = Exercises.getExercise(db, exerciseId) ?: throw IllegalArgumentException("Exercise not found")
        val record = activeById(db, workoutId)
        val entryId = db.newId()
        val updated = record.addExercise(
            nowMs ?: db.nowMs(),
            WRITER,
            NewExercise(id = entryId, exerciseId = exercise.id, exerciseName = exercise.name, exerciseType = exercise.exerciseType),
        )
        WorkoutRecords.save(db, updated)
        val added = updated.exercises.first { it.id == entryId } as ExerciseEntry.Live
        return WorkoutExercise(
            id = entryId,
            workoutId = workoutId,
            exerciseId = exercise.id,
            position = added.position.value,
            sourceRoutineExercise = SourceRef.None,
            supersetGroupId = null,
            exerciseType = exercise.exerciseType,
            notes = null,
        )
    }

    suspend fun addSet(db: DatabaseExecutor, workoutExerciseId: String, setType: SetType = SetType.NORMAL, nowMs: Long? = null): LoggedSet {
        val setId = db.newId()
        val now = nowMs ?: db.nowMs()
        var position = 0
        editOwner(db, EXERCISE_NOT_FOUND, { it.hasLiveExercise(workoutExerciseId) }) { record ->
            record.addSet(now, WRITER, workoutExerciseId, NewSet(id = setId, setType = setType.wire)).also { updated ->
                val exercise = updated.exercises.first { it.id == workoutExerciseId } as ExerciseEntry.Live
                position = (exercise.sets.first { it.id == setId } as SetEntry.Live).position.value
            }
        }
        return LoggedSet(
            id = setId,
            workoutExerciseId = workoutExerciseId,
            position = position,
            sourceRoutineSet = SourceRef.None,
            setType = setType,
            weight = null,
            reps = null,
            durationSeconds = null,
            distanceMeters = null,
            rpe = null,
            completed = false,
            completedAt = null,
        )
    }

    private fun <T> Opt<T>.patch(): Patch<T> = if (this is Opt.Of) Patch.To(value) else Patch.Keep

    // The set and exercise edits return the id of the workout they changed.

    suspend fun updateSetValues(db: DatabaseExecutor, setId: String, fields: LoggedSetValueUpdate, nowMs: Long? = null): String {
        val now = nowMs ?: db.nowMs()
        return editOwner(db, SET_NOT_FOUND, { it.hasLiveSet(setId) }) { record ->
            val withValues = record.updateSetValues(
                now,
                WRITER,
                setId,
                SetValuesPatch(
                    weight = fields.weight.patch(),
                    reps = fields.reps.patch(),
                    durationSeconds = fields.durationSeconds.patch(),
                    distanceMeters = fields.distanceMeters.patch(),
                    rpe = fields.rpe.patch(),
                ),
            )
            val type = fields.setType
            if (type is Opt.Of) withValues.setSetType(now, WRITER, setId, type.value.wire) else withValues
        }
    }

    suspend fun setSetCompletion(db: DatabaseExecutor, setId: String, completed: Boolean, nowMs: Long? = null): String {
        val now = nowMs ?: db.nowMs()
        return editOwner(db, SET_NOT_FOUND, { it.hasLiveSet(setId) }) { it.setSetCompleted(now, WRITER, setId, completed) }
    }

    suspend fun deleteSet(db: DatabaseExecutor, setId: String, nowMs: Long? = null): String {
        val now = nowMs ?: db.nowMs()
        return editOwner(db, SET_NOT_FOUND, { it.hasLiveSet(setId) }) { it.deleteSet(now, WRITER, setId) }
    }

    suspend fun deleteExercise(db: DatabaseExecutor, workoutExerciseId: String, nowMs: Long? = null): String {
        val now = nowMs ?: db.nowMs()
        return editOwner(db, EXERCISE_NOT_FOUND, { it.hasLiveExercise(workoutExerciseId) }) {
            it.deleteExercise(now, WRITER, workoutExerciseId)
        }
    }

    suspend fun moveExercise(db: DatabaseExecutor, workoutExerciseId: String, delta: Int, nowMs: Long? = null) {
        val now = nowMs ?: db.nowMs()
        editOwner(db, EXERCISE_NOT_FOUND, { it.hasLiveExercise(workoutExerciseId) }) {
            it.moveExercise(now, WRITER, workoutExerciseId, delta)
        }
    }

    suspend fun updateName(db: DatabaseExecutor, workoutId: String, name: String, nowMs: Long? = null) {
        val record = activeById(db, workoutId)
        val updated = record.rename(nowMs ?: db.nowMs(), WRITER, name)
        if (updated != record) WorkoutRecords.save(db, updated)
    }

    /** Finishes the workout and writes it to history in the same step. */
    suspend fun finish(db: DatabaseExecutor, workoutId: String, nowMs: Long? = null): WorkoutRecord {
        val finished = activeById(db, workoutId).finish(nowMs ?: db.nowMs(), WRITER)
        WorkoutRecords.save(db, finished)
        WorkoutProjection.apply(db, finished)
        return finished
    }

    suspend fun discard(db: DatabaseExecutor, workoutId: String, nowMs: Long? = null): WorkoutRecord {
        val discarded = activeById(db, workoutId).discard(nowMs ?: db.nowMs(), WRITER)
        WorkoutRecords.save(db, discarded)
        WorkoutProjection.apply(db, discarded)
        return discarded
    }

    suspend fun recomputeRecordOverlay(db: DatabaseExecutor, workoutId: String, newlyCompletedSetId: String? = null): RecordOverlayResult =
        ActiveRecordOverlay.recompute(db, activeById(db, workoutId), newlyCompletedSetId)
}
