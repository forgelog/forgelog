package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.DataStore
import dev.bishnoi.forgelog.sync.ProfilePayload
import dev.bishnoi.forgelog.sync.RoutineList
import dev.bishnoi.forgelog.sync.RoutinePayload
import dev.bishnoi.forgelog.wear.logic.ExerciseType
import dev.bishnoi.forgelog.wear.logic.SET_TYPES
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class ReferenceRepository(
    private val store: DataStore<ReferenceState>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    val state: Flow<ReferenceState> = store.data

    /** Listed routines the watch has, in list order. */
    val routines: Flow<List<RoutinePayload>> = state.map { it.listedRoutines() }

    /** Stores the list and prunes routines it no longer names. An older list than the stored one is ignored. */
    suspend fun applyList(list: RoutineList) {
        store.updateData { current ->
            if (current.list != null && list.publishedAtMs < current.list.publishedAtMs) return@updateData current
            val listed = list.routines.mapTo(HashSet()) { it.id }
            current.copy(list = list, routines = current.routines.filterKeys { it in listed }, receivedAtMs = nowMs())
        }
    }

    /** Throws IllegalArgumentException for a routine the watch cannot run, leaving the state alone. */
    suspend fun applyRoutine(routine: RoutinePayload) {
        routine.requireRunnable()
        store.updateData { it.copy(routines = it.routines + (routine.id to routine), receivedAtMs = nowMs()) }
    }

    suspend fun removeRoutine(id: String) {
        store.updateData { it.copy(routines = it.routines - id) }
    }

    suspend fun applyProfile(profile: ProfilePayload) {
        store.updateData { it.copy(profile = profile, receivedAtMs = nowMs()) }
    }

    suspend fun currentRoutine(id: String): RoutinePayload? = state.first().routines[id]

    suspend fun currentProfile(): ProfilePayload? = state.first().profile

    internal suspend fun workoutReference(routineId: String): WorkoutReference? {
        val routine = state.first().routines[routineId] ?: return null
        val records = routine.records.groupBy { it.exerciseId }
            .mapValues { (_, list) -> list.associate { it.recordType to it.value } }
        return WorkoutReference(routine, records)
    }
}

internal data class WorkoutReference(
    val routine: RoutinePayload,
    val recordsByExercise: Map<String, Map<String, Double>>,
)

internal fun ReferenceState.listedRoutines(): List<RoutinePayload> =
    list?.routines.orEmpty().mapNotNull { routines[it.id] }

private fun RoutinePayload.requireRunnable() {
    for (exercise in exercises) {
        require(ExerciseType.fromValue(exercise.exerciseType) != null) { "Invalid exercise type: ${exercise.exerciseType}" }
        for (set in exercise.sets) require(set.setType in SET_TYPES) { "Invalid set type: ${set.setType}" }
    }
}
