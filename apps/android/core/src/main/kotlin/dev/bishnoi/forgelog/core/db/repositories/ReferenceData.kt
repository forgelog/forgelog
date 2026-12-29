package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.sync.ProfilePayload
import dev.bishnoi.forgelog.sync.RoutineExercise
import dev.bishnoi.forgelog.sync.RoutinePayload
import dev.bishnoi.forgelog.sync.RoutineRecord
import dev.bishnoi.forgelog.sync.RoutineSet

/** What the watch needs besides workouts: the routines (with the records of their exercises) and the profile. */
class ReferenceSnapshot(val routines: List<RoutinePayload>, val profile: ProfilePayload)

object ReferenceData {
    suspend fun load(db: DatabaseExecutor): ReferenceSnapshot {
        val routines = Routines.listRoutines(db).mapNotNull { Routines.getRoutineDetail(db, it.id) }.map { routine ->
            RoutinePayload(
                id = routine.id,
                name = routine.name,
                exercises = routine.exercises.map { exercise ->
                    RoutineExercise(
                        id = exercise.id,
                        exerciseId = exercise.exerciseId,
                        exerciseName = exercise.exercise.name,
                        exerciseType = exercise.exerciseType,
                        position = exercise.position,
                        supersetGroupId = exercise.supersetGroupId,
                        notes = exercise.notes,
                        sets = exercise.sets.map { set ->
                            RoutineSet(
                                id = set.id,
                                position = set.position,
                                setType = set.setType.wire,
                                targetWeight = set.targetWeight,
                                targetReps = set.targetReps,
                                targetDurationSeconds = set.targetDurationSeconds,
                                targetDistanceMeters = set.targetDistanceMeters,
                            )
                        },
                    )
                },
                records = routine.exercises.map { it.exerciseId }.distinct().flatMap { exerciseId ->
                    PersonalRecords.getRecordsForExercise(db, exerciseId).map { RoutineRecord(it.exerciseId, it.recordType.wire, it.value) }
                },
            )
        }
        val profile = Profiles.getProfile(db)
        return ReferenceSnapshot(
            routines,
            ProfilePayload(profile.name, profile.sex?.wire, profile.birthDate, profile.heightCm, profile.bodyweightKg),
        )
    }
}
