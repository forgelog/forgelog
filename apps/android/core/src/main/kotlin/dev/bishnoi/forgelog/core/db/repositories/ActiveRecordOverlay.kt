package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.recordEventsFromJson
import dev.bishnoi.forgelog.core.db.recordEventsToJson
import dev.bishnoi.forgelog.core.db.setTypeOf
import dev.bishnoi.forgelog.core.domain.ExerciseOccurrence
import dev.bishnoi.forgelog.core.domain.RecordSet
import dev.bishnoi.forgelog.core.domain.computeRecordState
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.RecordScope
import dev.bishnoi.forgelog.core.util.toIsoString
import dev.bishnoi.forgelog.sync.MaterializedExercise
import dev.bishnoi.forgelog.sync.MaterializedWorkout
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.materialize
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

data class RecordOverlayResult(
    val improvedRecords: List<PersonalRecord>,
    val recordEvents: List<PersonalRecordEvent>,
)

/** Personal records an active workout is on course for, kept apart from history until it finishes. */
object ActiveRecordOverlay {
    private val alertedSerializer = MapSerializer(String.serializer(), ListSerializer(String.serializer()))

    /**
     * Rebuilds the overlay of [record] against the finished-history baseline. Returns the records
     * improved by [newlyCompletedSetId] that were not alerted before.
     */
    suspend fun recompute(db: DatabaseExecutor, record: WorkoutRecord, newlyCompletedSetId: String? = null): RecordOverlayResult {
        val workout = record.materialize()
        val workoutId = workout.workoutId
        val stored = db.first(
            "SELECT alerted_types_json FROM active_workout_overlay WHERE workout_id = ?",
            workoutId,
        ) { it.text(0) }
        val alerted = LinkedHashMap<String, List<String>>(stored?.let { Json.decodeFromString(alertedSerializer, it) } ?: emptyMap())
        val currentEvents = ArrayList<PersonalRecordEvent>()
        val improvedByType = LinkedHashMap<String, PersonalRecord>()

        for ((position, exercise) in workout.exercises.withIndex()) {
            val occurrence = occurrence(workout, exercise, position) ?: continue
            val baseline = PersonalRecords.getRecordsForExercise(db, exercise.exerciseId).associateBy { it.recordType }
            for (candidate in computeRecordState(listOf(occurrence)).currentRecords) {
                val previous = baseline[candidate.type]
                if (previous == null || candidate.value <= previous.value) continue
                currentEvents.add(
                    PersonalRecordEvent(
                        id = "active_record_event:${exercise.id}:${candidate.type.wire}",
                        exerciseId = exercise.exerciseId,
                        workoutId = workoutId,
                        workoutExerciseId = exercise.id,
                        loggedSetId = candidate.loggedSetId,
                        recordType = candidate.type,
                        scope = RecordScope.SET,
                        value = candidate.value,
                        achievedAt = candidate.achievedAt,
                        formulaVersion = candidate.formulaVersion,
                        createdAt = candidate.achievedAt,
                    ),
                )
                improvedByType["${exercise.id}:${candidate.type.wire}"] = PersonalRecord(
                    id = "active_record:${exercise.exerciseId}:${candidate.type.wire}",
                    exerciseId = exercise.exerciseId,
                    recordType = candidate.type,
                    value = candidate.value,
                    loggedSetId = candidate.loggedSetId,
                    achievedAt = candidate.achievedAt,
                )
            }
        }

        val newEvents = if (newlyCompletedSetId != null) {
            currentEvents.filter { event ->
                event.loggedSetId == newlyCompletedSetId && event.recordType.wire !in (alerted[event.workoutExerciseId] ?: emptyList())
            }
        } else {
            emptyList()
        }
        for (event in newEvents) {
            alerted[event.workoutExerciseId] = ((alerted[event.workoutExerciseId] ?: emptyList()) + event.recordType.wire).distinct()
        }
        db.run(
            """INSERT INTO active_workout_overlay
                 (workout_id, alerted_types_json, record_events_json)
               VALUES (?, ?, ?)
               ON CONFLICT(workout_id) DO UPDATE SET
                 alerted_types_json = excluded.alerted_types_json,
                 record_events_json = excluded.record_events_json""",
            workoutId,
            Json.encodeToString(alertedSerializer, alerted),
            recordEventsToJson(currentEvents),
        )
        return RecordOverlayResult(
            improvedRecords = newEvents.mapNotNull { improvedByType["${it.workoutExerciseId}:${it.recordType.wire}"] },
            recordEvents = newEvents,
        )
    }

    // An exercise this version cannot interpret (a newer type) simply earns no overlay records.
    private fun occurrence(workout: MaterializedWorkout, exercise: MaterializedExercise, position: Int): ExerciseOccurrence? {
        val completed = exercise.sets.filter { it.completed }
        if (completed.isEmpty()) return null
        return try {
            ExerciseOccurrence(
                id = exercise.id,
                workoutId = workout.workoutId,
                exerciseId = exercise.exerciseId,
                exerciseType = requireExerciseType(exercise.exerciseType),
                startedAt = toIsoString(workout.startedAtMs),
                position = position,
                bodyweightKg = workout.bodyweightKg,
                sets = completed.mapIndexed { setPosition, set ->
                    RecordSet(
                        id = set.id,
                        position = setPosition,
                        setType = setTypeOf(set.setType),
                        weight = set.weight,
                        reps = set.reps,
                        durationSeconds = set.durationSeconds,
                        distanceMeters = set.distanceMeters,
                        completedAt = toIsoString(set.completedAtMs ?: workout.startedAtMs),
                    )
                },
            )
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    }

    suspend fun events(db: DatabaseExecutor, workoutId: String): List<PersonalRecordEvent> {
        val json = db.first("SELECT record_events_json FROM active_workout_overlay WHERE workout_id = ?", workoutId) { it.text(0) }
        return if (json != null) recordEventsFromJson(json) else emptyList()
    }

    suspend fun clear(db: DatabaseExecutor, workoutId: String) {
        db.run("DELETE FROM active_workout_overlay WHERE workout_id = ?", workoutId)
    }
}
