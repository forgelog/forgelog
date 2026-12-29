package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.domain.ComputedRecord
import dev.bishnoi.forgelog.core.domain.ComputedRecordEvent
import dev.bishnoi.forgelog.core.domain.ExerciseOccurrence
import dev.bishnoi.forgelog.core.domain.RecordSet
import dev.bishnoi.forgelog.core.domain.RecordStateOptions
import dev.bishnoi.forgelog.core.domain.computeRecordState
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.util.toIsoString

private class RecordSourceRow(
    val workoutExerciseId: String,
    val workoutId: String,
    val exerciseId: String,
    val exerciseType: String,
    val workoutStartedAt: String,
    val workoutBodyweightKg: Double?,
    val workoutExercisePosition: Int,
    val setId: String,
    val setPosition: Int,
    val setType: String,
    val weight: Double?,
    val reps: Int?,
    val durationSeconds: Int?,
    val distanceMeters: Double?,
    val completedAt: String?,
)

object PersonalRecordState {
    /**
     * Recomputes the current record cache and the historical PR events for one exercise from
     * completed sets. Must run inside the caller's transaction when composed with set/workout
     * mutations. Returns the rows it wrote.
     */
    suspend fun replaceRecordStateForExerciseInDb(db: DatabaseExecutor, exerciseId: String): ReplacedRecordState {
        val fallback = toIsoString(db.nowMs())
        val rows = db.all(
            """SELECT
                 we.id AS workout_exercise_id,
                 we.workout_id,
                 we.exercise_id,
                 we.exercise_type,
                 w.started_at AS workout_started_at,
                 w.bodyweight_kg AS workout_bodyweight_kg,
                 we.position AS workout_exercise_position,
                 ls.id AS set_id,
                 ls.position AS set_position,
                 ls.set_type,
                 ls.weight,
                 ls.reps,
                 ls.duration_seconds,
                 ls.distance_meters,
                 ls.completed_at
               FROM logged_sets ls
               JOIN workout_exercises we ON we.id = ls.workout_exercise_id
               JOIN workouts w ON w.id = we.workout_id
              WHERE we.exercise_id = ? AND ls.completed = 1
              ORDER BY w.started_at, we.position, we.id, ls.position""",
            exerciseId,
        ) { r ->
            RecordSourceRow(
                workoutExerciseId = r.text(0),
                workoutId = r.text(1),
                exerciseId = r.text(2),
                exerciseType = r.text(3),
                workoutStartedAt = r.text(4),
                workoutBodyweightKg = r.doubleOrNull(5),
                workoutExercisePosition = r.int(6),
                setId = r.text(7),
                setPosition = r.int(8),
                setType = r.text(9),
                weight = r.doubleOrNull(10),
                reps = r.intOrNull(11),
                durationSeconds = r.intOrNull(12),
                distanceMeters = r.doubleOrNull(13),
                completedAt = r.textOrNull(14),
            )
        }
        val bodyweight = db.first("SELECT bodyweight_kg FROM profile WHERE id = 0") { it.doubleOrNull(0) }

        val state = computeRecordState(
            groupRows(rows),
            RecordStateOptions(bodyweightKg = bodyweight, fallbackAchievedAt = fallback),
        )

        val existingIds = HashMap<RecordType, String>()
        db.all("SELECT id, record_type FROM personal_records WHERE exercise_id = ?", exerciseId) {
            existingIds[recordTypeOf(it.text(1))] = it.text(0)
        }

        db.run("DELETE FROM personal_records WHERE exercise_id = ?", exerciseId)
        db.run("DELETE FROM personal_record_events WHERE exercise_id = ?", exerciseId)

        val currentRecords = ArrayList<PersonalRecord>()
        for (record in state.currentRecords) {
            currentRecords.add(insertCurrentRecord(db, exerciseId, record, existingIds))
        }

        val events = ArrayList<PersonalRecordEvent>()
        val createdAt = toIsoString(db.nowMs())
        for (event in state.events) {
            events.add(insertEvent(db, event, createdAt))
        }

        return ReplacedRecordState(currentRecords, events)
    }

    suspend fun backfillPersonalRecordState(db: DatabaseExecutor) {
        val exerciseIds = db.all(
            """SELECT DISTINCT we.exercise_id
                 FROM workout_exercises we
                 JOIN logged_sets ls ON ls.workout_exercise_id = we.id
                WHERE ls.completed = 1""",
        ) { it.text(0) }

        for (exerciseId in exerciseIds) {
            replaceRecordStateForExerciseInDb(db, exerciseId)
        }
    }

    private fun groupRows(rows: List<RecordSourceRow>): List<ExerciseOccurrence> {
        val occurrences = LinkedHashMap<String, ExerciseOccurrence>()
        val setsByOccurrence = HashMap<String, MutableList<RecordSet>>()
        for (row in rows) {
            if (!occurrences.containsKey(row.workoutExerciseId)) {
                val sets = ArrayList<RecordSet>()
                setsByOccurrence[row.workoutExerciseId] = sets
                occurrences[row.workoutExerciseId] = ExerciseOccurrence(
                    id = row.workoutExerciseId,
                    workoutId = row.workoutId,
                    exerciseId = row.exerciseId,
                    exerciseType = requireExerciseType(row.exerciseType),
                    startedAt = row.workoutStartedAt,
                    position = row.workoutExercisePosition,
                    bodyweightKg = row.workoutBodyweightKg,
                    sets = sets,
                )
            }
            setsByOccurrence.getValue(row.workoutExerciseId).add(
                RecordSet(
                    id = row.setId,
                    position = row.setPosition,
                    setType = setTypeOf(row.setType),
                    weight = row.weight,
                    reps = row.reps,
                    durationSeconds = row.durationSeconds,
                    distanceMeters = row.distanceMeters,
                    completedAt = row.completedAt,
                ),
            )
        }
        return occurrences.values.toList()
    }

    private suspend fun insertCurrentRecord(
        db: DatabaseExecutor,
        exerciseId: String,
        record: ComputedRecord,
        existingIds: Map<RecordType, String>,
    ): PersonalRecord {
        val recordId = existingIds[record.type] ?: db.newId()
        db.run(
            """INSERT INTO personal_records (id, exercise_id, record_type, value, logged_set_id, achieved_at)
               VALUES (?, ?, ?, ?, ?, ?)""",
            recordId,
            exerciseId,
            record.type.wire,
            record.value,
            record.loggedSetId,
            record.achievedAt,
        )
        return PersonalRecord(
            id = recordId,
            exerciseId = exerciseId,
            recordType = record.type,
            value = record.value,
            loggedSetId = record.loggedSetId,
            achievedAt = record.achievedAt,
        )
    }

    private suspend fun insertEvent(db: DatabaseExecutor, event: ComputedRecordEvent, createdAt: String): PersonalRecordEvent {
        val eventId = "record_event:${event.workoutExerciseId}:${event.type.wire}:${event.scope.wire}"
        db.run(
            """INSERT INTO personal_record_events
                 (id, exercise_id, workout_id, workout_exercise_id, logged_set_id, record_type, scope, value, achieved_at, formula_version, created_at)
               VALUES
                 (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            eventId,
            event.exerciseId,
            event.workoutId,
            event.workoutExerciseId,
            event.loggedSetId,
            event.type.wire,
            event.scope.wire,
            event.value,
            event.achievedAt,
            event.formulaVersion,
            createdAt,
        )
        return PersonalRecordEvent(
            id = eventId,
            exerciseId = event.exerciseId,
            workoutId = event.workoutId,
            workoutExerciseId = event.workoutExerciseId,
            loggedSetId = event.loggedSetId,
            recordType = event.type,
            scope = event.scope,
            value = event.value,
            achievedAt = event.achievedAt,
            formulaVersion = event.formulaVersion,
            createdAt = createdAt,
        )
    }
}
