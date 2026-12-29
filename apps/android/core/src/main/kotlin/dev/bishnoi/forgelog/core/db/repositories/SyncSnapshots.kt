package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.RoutineDetail

const val SYNC_PROTOCOL_VERSION: Int = 2

data class SyncProfile(
    val name: String,
    val sex: Sex?,
    val birthDate: String?,
    val heightCm: Double?,
    val bodyweightKg: Double?,
)

/**
 * Everything the watch needs to log a workout offline: routine templates (with exercise_type and
 * superset info and their sets), the exercises they reference, and the current PR baseline for
 * those exercises so the watch can detect a new PR without the phone being reachable.
 * Serialize with [dev.bishnoi.forgelog.core.sync.toJson].
 */
data class SyncSnapshot(
    val protocolVersion: Int,
    val routines: List<RoutineDetail>,
    val personalRecords: List<PersonalRecord>,
    val profile: SyncProfile,
)

object SyncSnapshots {
    suspend fun getSyncSnapshot(db: DatabaseExecutor): SyncSnapshot {
        val routines = Routines.listRoutines(db)
        val details = ArrayList<RoutineDetail>()
        val exerciseIds = LinkedHashSet<String>()

        for (routine in routines) {
            val detail = Routines.getRoutineDetail(db, routine.id) ?: continue
            details.add(detail)
            for (exercise in detail.exercises) exerciseIds.add(exercise.exerciseId)
        }

        val personalRecords = ArrayList<PersonalRecord>()
        for (exerciseId in exerciseIds) {
            personalRecords.addAll(PersonalRecords.getRecordsForExercise(db, exerciseId))
        }

        val profile = Profiles.getProfile(db)
        return SyncSnapshot(
            protocolVersion = SYNC_PROTOCOL_VERSION,
            routines = details,
            personalRecords = personalRecords,
            profile = SyncProfile(
                name = profile.name,
                sex = profile.sex,
                birthDate = profile.birthDate,
                heightCm = profile.heightCm,
                bodyweightKg = profile.bodyweightKg,
            ),
        )
    }
}
