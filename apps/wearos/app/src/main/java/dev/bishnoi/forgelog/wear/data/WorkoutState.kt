package dev.bishnoi.forgelog.wear.data

import dev.bishnoi.forgelog.sync.ExerciseEntry
import dev.bishnoi.forgelog.sync.MaterializedWorkout
import dev.bishnoi.forgelog.sync.SetEntry
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.materialize
import java.time.Instant
import kotlinx.serialization.Serializable

const val WORKOUT_STATE_FORMAT_VERSION = 1

/** A workout the watch finished with, acknowledged and dropped; only its id is kept so a late copy cannot reopen it. */
@Serializable
data class ClosedWorkout(val id: String, val closedAtMs: Long)

/** Watch-only extras for one workout, keyed by workout exercise id. */
@Serializable
data class WorkoutUiOverlay(
    val initialRecords: Map<String, Map<String, Double>> = emptyMap(),
    val alertedRecordTypes: Map<String, Set<String>> = emptyMap(),
)

/** Everything the watch keeps about workouts. The file form is in [WorkoutStateFile]. */
data class WorkoutState(
    /** Active workouts, and closed ones the phone has not acknowledged yet, by workout id. */
    val open: Map<String, WorkoutRecord> = emptyMap(),
    /** Own revision the phone has saved, per open workout. */
    val acknowledged: Map<String, Long> = emptyMap(),
    /** Highest phone revision saved, per workout; outlives the record until the phone's item is gone. */
    val savedPeerRevisions: Map<String, Long> = emptyMap(),
    val closed: List<ClosedWorkout> = emptyList(),
    val uiOverlay: Map<String, WorkoutUiOverlay> = emptyMap(),
    /** The workout last started or opened on the watch. A newer one from the phone does not replace it. */
    val inUseId: String? = null,
) {
    /** The workout in use, or else the most recently started active one. */
    val currentRecord: WorkoutRecord?
        get() = open[inUseId]?.takeIf { it.isActive } ?: open.values.filter { it.isActive }.maxWithOrNull(compareBy({ it.startedAtMs }, { it.workoutId }))

    val activeWorkout: ActiveWorkout?
        get() = currentRecord?.let(::toActiveWorkout)

    /** This workout while it is active, whether or not it is the current one. */
    fun activeWorkout(workoutId: String): ActiveWorkout? = open[workoutId]?.takeIf { it.isActive }?.let(::toActiveWorkout)

    /** The active workout that has this exercise. */
    fun activeWorkoutWithExercise(workoutExerciseId: String): ActiveWorkout? =
        open.values.firstOrNull { it.isActive && it.hasLiveExercise(workoutExerciseId) }?.let(::toActiveWorkout)

    private fun toActiveWorkout(record: WorkoutRecord): ActiveWorkout =
        record.materialize().toActiveWorkout(uiOverlay[record.workoutId])
}

internal fun WorkoutRecord.hasLiveExercise(id: String): Boolean = exercises.any { it is ExerciseEntry.Live && it.id == id }

internal fun WorkoutRecord.hasLiveSet(id: String): Boolean = exercises.any { exercise ->
    exercise is ExerciseEntry.Live && exercise.sets.any { it is SetEntry.Live && it.id == id }
}

data class ActiveWorkout(
    val id: String,
    val routineId: String?,
    val name: String,
    val startedAt: String,
    val exercises: List<ActiveWorkoutExercise>,
)

data class ActiveWorkoutExercise(
    val id: String,
    val exerciseId: String,
    val exerciseName: String,
    val position: Int,
    val supersetGroupId: String? = null,
    val exerciseType: String,
    val initialRecords: Map<String, Double> = emptyMap(),
    val alertedRecordTypes: Set<String> = emptySet(),
    val sets: List<ActiveLoggedSet> = emptyList(),
)

data class ActiveLoggedSet(
    val id: String,
    val position: Int,
    val setType: String,
    val weight: Double? = null,
    val reps: Int? = null,
    val durationSeconds: Int? = null,
    val distanceMeters: Double? = null,
    val rpe: Double? = null,
    val completed: Boolean = false,
    val completedAt: String? = null,
)

internal fun MaterializedWorkout.toActiveWorkout(overlay: WorkoutUiOverlay?) = ActiveWorkout(
    id = workoutId,
    routineId = routineId,
    name = name,
    startedAt = Instant.ofEpochMilli(startedAtMs).toString(),
    exercises = exercises.map { exercise ->
        ActiveWorkoutExercise(
            id = exercise.id,
            exerciseId = exercise.exerciseId,
            exerciseName = exercise.exerciseName,
            position = exercise.position,
            supersetGroupId = exercise.supersetGroupId,
            exerciseType = exercise.exerciseType,
            initialRecords = overlay?.initialRecords?.get(exercise.id).orEmpty(),
            alertedRecordTypes = overlay?.alertedRecordTypes?.get(exercise.id).orEmpty(),
            sets = exercise.sets.map { set ->
                ActiveLoggedSet(
                    id = set.id,
                    position = set.position,
                    setType = set.setType,
                    weight = set.weight,
                    reps = set.reps,
                    durationSeconds = set.durationSeconds,
                    distanceMeters = set.distanceMeters,
                    rpe = set.rpe,
                    completed = set.completed,
                    completedAt = set.completedAtMs?.let { Instant.ofEpochMilli(it).toString() },
                )
            },
        )
    },
)
