package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.db.repositories.WorkoutReplicas
import dev.bishnoi.forgelog.core.domain.compareCanonicalStrings
import dev.bishnoi.forgelog.core.model.ActiveLoggedSet
import dev.bishnoi.forgelog.core.model.ActiveWorkoutBody
import dev.bishnoi.forgelog.core.model.ActiveWorkoutExercise
import dev.bishnoi.forgelog.core.model.ActiveWorkoutFields
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.EntryVersion
import dev.bishnoi.forgelog.core.model.LoggedSetFields
import dev.bishnoi.forgelog.core.model.VersionedValue
import dev.bishnoi.forgelog.core.model.WorkoutExerciseFields
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import dev.bishnoi.forgelog.core.util.parseIsoMillis

private class LegacyWorkoutRow(
    val id: String,
    val routineId: String?,
    val routineStructureVersion: Long?,
    val name: String,
    val startedAt: String,
    val notes: String?,
    val bodyweightKg: Double?,
)

private class LegacyExerciseRow(
    val id: String,
    val exerciseId: String,
    val exerciseName: String,
    val position: Int,
    val sourceRoutineExerciseId: String?,
    val supersetGroupId: String?,
    val exerciseType: String,
    val notes: String?,
)

private class LegacySetRow(
    val id: String,
    val workoutExerciseId: String,
    val position: Int,
    val sourceRoutineSetId: String?,
    val setType: String,
    val weight: Double?,
    val reps: Int?,
    val durationSeconds: Int?,
    val distanceMeters: Double?,
    val rpe: Double?,
    val completed: Long,
    val completedAt: String?,
)

object LegacyActiveWorkout {
    private fun parseMs(iso: String?): Long? {
        if (iso == null) return null
        val ms = parseIsoMillis(iso)
        return if (ms != null && ms >= 0) ms else null
    }

    /**
     * Converts the newest pre-mailbox in-progress workout (a `workouts` row with `ended_at IS NULL`)
     * into the phone's active replica so the mailbox cutover keeps it. Row ids are preserved. Must
     * run inside the migration transaction, after the replica tables exist and before the legacy
     * rows are deleted. Returns the converted workout id, or null when there was nothing to keep.
     */
    suspend fun convertLegacyActiveWorkoutInDb(db: DatabaseExecutor, nowMs: Long = db.nowMs()): String? {
        val workout = db.first(
            """SELECT id, routine_id, routine_structure_version, name, started_at, notes, bodyweight_kg
                 FROM workouts
                WHERE ended_at IS NULL
                ORDER BY started_at DESC, id DESC
                LIMIT 1""",
        ) {
            LegacyWorkoutRow(
                id = it.text(0),
                routineId = it.textOrNull(1),
                routineStructureVersion = it.longOrNull(2),
                name = it.text(3),
                startedAt = it.text(4),
                notes = it.textOrNull(5),
                bodyweightKg = it.doubleOrNull(6),
            )
        } ?: return null

        val startedAtMs = parseMs(workout.startedAt) ?: nowMs
        val changedAtMs = maxOf(nowMs, startedAtMs)
        val stamp = EntryVersion(changedAtMs, WorkoutWriter.PHONE)

        val exerciseRows = db.all(
            """SELECT we.id, we.exercise_id, e.name AS exercise_name, we.position,
                      we.source_routine_exercise_id, we.superset_group_id, we.exercise_type, we.notes
                 FROM workout_exercises we
                 JOIN exercises e ON e.id = we.exercise_id
                WHERE we.workout_id = ?""",
            workout.id,
        ) {
            LegacyExerciseRow(
                id = it.text(0),
                exerciseId = it.text(1),
                exerciseName = it.text(2),
                position = it.int(3),
                sourceRoutineExerciseId = it.textOrNull(4),
                supersetGroupId = it.textOrNull(5),
                exerciseType = it.text(6),
                notes = it.textOrNull(7),
            )
        }
        val setsByExercise = HashMap<String, MutableList<LegacySetRow>>()
        for (set in db.all(
            """SELECT ls.id, ls.workout_exercise_id, ls.position, ls.source_routine_set_id, ls.set_type,
                      ls.weight, ls.reps, ls.duration_seconds, ls.distance_meters, ls.rpe,
                      ls.completed, ls.completed_at
                 FROM logged_sets ls
                 JOIN workout_exercises we ON we.id = ls.workout_exercise_id
                WHERE we.workout_id = ?""",
            workout.id,
        ) {
            LegacySetRow(
                id = it.text(0),
                workoutExerciseId = it.text(1),
                position = it.int(2),
                sourceRoutineSetId = it.textOrNull(3),
                setType = it.text(4),
                weight = it.doubleOrNull(5),
                reps = it.intOrNull(6),
                durationSeconds = it.intOrNull(7),
                distanceMeters = it.doubleOrNull(8),
                rpe = it.doubleOrNull(9),
                completed = it.long(10),
                completedAt = it.textOrNull(11),
            )
        }) {
            setsByExercise.getOrPut(set.workoutExerciseId) { ArrayList() }.add(set)
        }

        val exercises = exerciseRows
            .map { exercise ->
                ActiveWorkoutExercise(
                    id = exercise.id,
                    version = stamp,
                    deleted = false,
                    position = exercise.position,
                    value = WorkoutExerciseFields(
                        exerciseId = exercise.exerciseId,
                        exerciseName = exercise.exerciseName,
                        sourceRoutineExerciseId = exercise.sourceRoutineExerciseId,
                        supersetGroupId = exercise.supersetGroupId,
                        exerciseType = exercise.exerciseType,
                        notes = exercise.notes,
                    ),
                    sets = (setsByExercise[exercise.id] ?: emptyList<LegacySetRow>())
                        .map { set ->
                            ActiveLoggedSet(
                                id = set.id,
                                version = stamp,
                                deleted = false,
                                position = set.position,
                                value = LoggedSetFields(
                                    sourceRoutineSetId = set.sourceRoutineSetId,
                                    setType = set.setType,
                                    weight = set.weight,
                                    reps = set.reps,
                                    durationSeconds = set.durationSeconds,
                                    distanceMeters = set.distanceMeters,
                                    rpe = set.rpe,
                                    completed = set.completed == 1L,
                                    // The watch rejects a completion time on a set that is not completed.
                                    completedAtMs = if (set.completed == 1L) parseMs(set.completedAt) else null,
                                ),
                            )
                        }
                        .sortedWith { a, b -> compareCanonicalStrings(a.id, b.id) },
                )
            }
            .sortedWith { a, b -> compareCanonicalStrings(a.id, b.id) }

        val replica = WorkoutReplica(
            workoutId = workout.id,
            startedAtMs = startedAtMs,
            changedAtMs = changedAtMs,
            state = WorkoutReplicaState.Active(
                ActiveWorkoutBody(
                    fields = ActiveWorkoutFields(
                        routineId = VersionedValue(stamp, workout.routineId),
                        routineStructureVersion = VersionedValue(stamp, workout.routineStructureVersion),
                        name = VersionedValue(stamp, workout.name),
                        notes = VersionedValue(stamp, workout.notes),
                        bodyweightKg = VersionedValue(stamp, workout.bodyweightKg),
                    ),
                    exercises = exercises,
                ),
            ),
        )
        WorkoutReplicas.saveAuthoredWorkoutReplica(db, AuthoredWorkoutReplica(WorkoutWriter.PHONE, replica))
        WorkoutReplicas.setPhoneTransportIntent(db, replica)
        return workout.id
    }
}
