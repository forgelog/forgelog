package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.Lifecycle
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.decodeWorkout
import dev.bishnoi.forgelog.sync.encodeWorkout
import dev.bishnoi.forgelog.sync.revision

/** The `workout_records` table: every workout this phone has seen, as protocol 3 records. */
object WorkoutRecords {
    // These two conditions mirror the partial indexes in the schema; keep them identical.
    private const val OUTGOING = "state_kind = 'active' OR own_revision > acknowledged_revision"

    fun decodeStored(json: String): WorkoutRecord = when (val result = decodeWorkout(json)) {
        is DecodeResult.Ok -> result.value
        is DecodeResult.Rejected -> throw IllegalStateException("Stored workout record is unreadable: ${result.reason}")
    }

    suspend fun find(db: DatabaseExecutor, workoutId: String): WorkoutRecord? =
        db.first("SELECT record_json FROM workout_records WHERE workout_id = ?", workoutId) { decodeStored(it.text(0)) }

    /** Active workouts, most recently started first. */
    suspend fun active(db: DatabaseExecutor): List<WorkoutRecord> = db.all(
        """SELECT record_json FROM workout_records
            WHERE state_kind = 'active'
            ORDER BY started_at_ms DESC, workout_id DESC""",
    ) { decodeStored(it.text(0)) }

    /** The workout the app shows: the most recently started one that is still active. */
    suspend fun current(db: DatabaseExecutor): WorkoutRecord? = db.first(
        """SELECT record_json FROM workout_records
            WHERE state_kind = 'active'
            ORDER BY started_at_ms DESC, workout_id DESC
            LIMIT 1""",
    ) { decodeStored(it.text(0)) }

    /**
     * Inserts or replaces [record]. [peerRevision] is the watch revision just saved; the stored
     * value only ever grows. The acknowledged revision is left alone.
     */
    suspend fun save(db: DatabaseExecutor, record: WorkoutRecord, peerRevision: Long? = null) {
        db.run(
            """INSERT INTO workout_records
                 (workout_id, started_at_ms, state_kind, own_revision, peer_revision, record_json)
               VALUES (?, ?, ?, ?, ?, ?)
               ON CONFLICT(workout_id) DO UPDATE SET
                 started_at_ms = excluded.started_at_ms,
                 state_kind = excluded.state_kind,
                 own_revision = excluded.own_revision,
                 peer_revision = CASE
                   WHEN excluded.peer_revision IS NULL THEN peer_revision
                   ELSE MAX(COALESCE(peer_revision, -1), excluded.peer_revision)
                 END,
                 record_json = excluded.record_json""",
            record.workoutId,
            record.startedAtMs,
            kindOf(record),
            record.revision(Writer.PHONE) ?: -1L,
            peerRevision,
            encodeWorkout(record),
        )
    }

    fun kindOf(record: WorkoutRecord): String = when (record.lifecycle.value) {
        is Lifecycle.Active -> "active"
        is Lifecycle.Finished -> "finished"
        Lifecycle.Discarded -> "discarded"
    }

    /** Records that are active or have phone edits the watch has not saved. */
    suspend fun outgoing(db: DatabaseExecutor): List<String> =
        db.all("SELECT record_json FROM workout_records WHERE $OUTGOING ORDER BY started_at_ms") { it.text(0) }

    suspend fun acknowledged(db: DatabaseExecutor): Map<String, Long> =
        db.all("SELECT workout_id, acknowledged_revision FROM workout_records WHERE $OUTGOING") { it.text(0) to it.long(1) }.toMap()

    suspend fun markAcknowledged(db: DatabaseExecutor, workoutId: String, revision: Long) {
        db.run(
            "UPDATE workout_records SET acknowledged_revision = MAX(acknowledged_revision, ?) WHERE workout_id = ?",
            revision,
            workoutId,
        )
    }

    suspend fun savedPeerRevisions(db: DatabaseExecutor): Map<String, Long> = db.all(
        "SELECT workout_id, peer_revision FROM workout_records WHERE peer_revision IS NOT NULL",
    ) { it.text(0) to it.long(1) }.toMap()
}
