package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.ExerciseRecordRow
import dev.bishnoi.forgelog.core.db.PERSONAL_RECORD_COLUMNS
import dev.bishnoi.forgelog.core.db.PERSONAL_RECORD_EVENT_COLUMNS
import dev.bishnoi.forgelog.core.db.PersonalRecordState
import dev.bishnoi.forgelog.core.db.ReplacedRecordState
import dev.bishnoi.forgelog.core.db.personalRecord
import dev.bishnoi.forgelog.core.db.personalRecordEvent
import dev.bishnoi.forgelog.core.db.recordTypeOf
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.RecordType

object PersonalRecords {
    suspend fun getRecordsForExercise(db: DatabaseExecutor, exerciseId: String): List<PersonalRecord> = db.all(
        "SELECT $PERSONAL_RECORD_COLUMNS FROM personal_records WHERE exercise_id = ? ORDER BY record_type",
        exerciseId,
    ) { it.personalRecord() }

    suspend fun getRecordEventsForExercise(db: DatabaseExecutor, exerciseId: String): List<PersonalRecordEvent> = db.all(
        """SELECT $PERSONAL_RECORD_EVENT_COLUMNS FROM personal_record_events
            WHERE exercise_id = ?
            ORDER BY achieved_at, record_type""",
        exerciseId,
    ) { it.personalRecordEvent() }

    suspend fun getRecordEventsForWorkout(db: DatabaseExecutor, workoutId: String): List<PersonalRecordEvent> = db.all(
        """SELECT $PERSONAL_RECORD_EVENT_COLUMNS FROM personal_record_events
            WHERE workout_id = ?
            ORDER BY achieved_at, record_type""",
        workoutId,
    ) { it.personalRecordEvent() }

    suspend fun getRecordEventTypesForOccurrence(db: DatabaseExecutor, workoutExerciseId: String): Set<RecordType> =
        db.all(
            """SELECT record_type
                 FROM personal_record_events
                WHERE workout_exercise_id = ?""",
            workoutExerciseId,
        ) { recordTypeOf(it.text(0)) }.toSet()

    suspend fun listAllRecords(db: DatabaseExecutor): List<ExerciseRecordRow> = db.all(
        """SELECT pr.id, pr.exercise_id, pr.record_type, pr.value, pr.logged_set_id, pr.achieved_at, e.name AS exercise_name
             FROM personal_records pr
             JOIN exercises e ON e.id = pr.exercise_id
            ORDER BY e.name COLLATE NOCASE, pr.record_type""",
    ) { ExerciseRecordRow(record = it.personalRecord(), exerciseName = it.text(6)) }

    suspend fun replaceRecordStateForExercise(db: DatabaseExecutor, exerciseId: String): ReplacedRecordState =
        PersonalRecordState.replaceRecordStateForExerciseInDb(db, exerciseId)

    suspend fun replaceRecordsForExercise(db: DatabaseExecutor, exerciseId: String): List<PersonalRecord> =
        replaceRecordStateForExercise(db, exerciseId).currentRecords

    suspend fun clearSetReference(db: DatabaseExecutor, loggedSetId: String) {
        db.run("UPDATE personal_records SET logged_set_id = NULL WHERE logged_set_id = ?", loggedSetId)
    }

    suspend fun clearSetReferencesForWorkoutExercise(db: DatabaseExecutor, workoutExerciseId: String) {
        db.run(
            """UPDATE personal_records SET logged_set_id = NULL
               WHERE logged_set_id IN (
                 SELECT id FROM logged_sets WHERE workout_exercise_id = ?
               )""",
            workoutExerciseId,
        )
    }

    suspend fun clearSetReferencesForWorkout(db: DatabaseExecutor, workoutId: String) {
        db.run(
            """UPDATE personal_records SET logged_set_id = NULL
               WHERE logged_set_id IN (
                 SELECT ls.id FROM logged_sets ls
                 JOIN workout_exercises we ON we.id = ls.workout_exercise_id
                 WHERE we.workout_id = ?
               )""",
            workoutId,
        )
    }
}
