package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.sync.Lifecycle
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.materialize

/** Brings what is derived from a saved record up to date: history for a finished one, no overlay once closed. */
internal object WorkoutProjection {
    suspend fun apply(db: DatabaseExecutor, record: WorkoutRecord) {
        when (record.lifecycle.value) {
            Lifecycle.Active -> ActiveRecordOverlay.recompute(db, record)
            is Lifecycle.Finished -> {
                FinishedWorkoutTree.write(db, record.materialize())
                ActiveRecordOverlay.clear(db, record.workoutId)
            }
            Lifecycle.Discarded -> ActiveRecordOverlay.clear(db, record.workoutId)
        }
    }
}
