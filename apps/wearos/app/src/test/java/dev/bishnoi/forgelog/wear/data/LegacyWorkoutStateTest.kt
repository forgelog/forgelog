package dev.bishnoi.forgelog.wear.data

import dev.bishnoi.forgelog.wear.sync.WorkoutReplicaState
import dev.bishnoi.forgelog.wear.sync.WorkoutWriter
import java.io.ByteArrayInputStream
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyWorkoutStateTest {
    private val legacyJson = """
        {
          "formatVersion": 1,
          "activeWorkout": {
            "id": "active-1",
            "routineId": "routine-1",
            "name": "Leg Day",
            "startedAt": "2026-07-20T10:00:00Z",
            "exercises": [
              {
                "id": "we-b",
                "exerciseId": "squat",
                "exerciseName": "Squat",
                "position": 0,
                "exerciseType": "weight_reps",
                "initialRecords": {"max_weight": 120.0},
                "alertedRecordTypes": ["max_reps"],
                "sets": [
                  {"id": "s-2", "position": 1, "setType": "normal", "weight": 100.0, "reps": 5},
                  {"id": "s-1", "position": 0, "setType": "warmup", "weight": 60.0, "reps": 10,
                   "completed": true, "completedAt": "2026-07-20T10:05:00Z"}
                ]
              }
            ]
          },
          "pendingUploads": [
            {
              "payload": {
                "protocol_version": 2,
                "id": "finished-1",
                "routine_id": null,
                "name": "Push Day",
                "started_at": "2026-07-19T09:00:00Z",
                "ended_at": "2026-07-19T10:00:00Z",
                "notes": "good",
                "exercises": [
                  {
                    "id": "fwe-1",
                    "exercise_id": "bench",
                    "position": 0,
                    "exercise_type": "weight_reps",
                    "sets": [
                      {"id": "fs-1", "workout_exercise_id": "fwe-1", "position": 0,
                       "set_type": "normal", "weight": 80.0, "reps": 8, "completed": true,
                       "completed_at": "2026-07-19T09:10:00Z"}
                    ]
                  }
                ]
              },
              "queuedAtEpochMillis": 1784455200000,
              "lastPublishAttemptAtEpochMillis": 1784455300000
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `format 1 state upgrades instead of resetting`() = runBlocking {
        val state = WorkoutStateSerializer.readFrom(ByteArrayInputStream(legacyJson.toByteArray()))

        assertEquals(WORKOUT_STATE_FORMAT_VERSION, state.formatVersion)

        val pending = state.pendingFinished.single()
        assertEquals("finished-1", pending.workoutId)
        val finished = pending.state as WorkoutReplicaState.Finished
        assertEquals(pending.changedAtMs, finished.endedAtMs)
        assertEquals("Push Day", finished.workout.name)
        assertEquals(listOf("fs-1"), finished.workout.exercises.single().sets.map { it.id })
        assertEquals("finished-1", state.desiredMailbox.candidate?.workoutId)

        val active = requireNotNull(state.activeWorkout)
        assertEquals("active-1", active.id)
        assertEquals("routine-1", active.routineId)
        val exercise = active.exercises.single()
        assertEquals(listOf("s-1", "s-2"), exercise.sets.map { it.id })
        assertTrue(exercise.sets.first().completed)
        assertEquals(mapOf("max_weight" to 120.0), exercise.initialRecords)
        assertEquals(setOf("max_reps"), exercise.alertedRecordTypes)
        assertEquals("active-1", state.transportIntent?.workoutId)
        assertTrue(state.resolvedReplicas.all { it.writer == WorkoutWriter.WATCH })
    }

    @Test
    fun `repeated upgrades of the same file produce identical stamps`() {
        val first = requireNotNull(upgradeLegacyWorkoutState(legacyJson))
        Thread.sleep(5)
        val second = requireNotNull(upgradeLegacyWorkoutState(legacyJson))

        assertEquals(first, second)
        // Stamp comes from the latest completed set, not the upgrade time.
        assertEquals(
            Instant.parse("2026-07-20T10:05:00Z").toEpochMilli(),
            first.transportIntent?.changedAtMs,
        )
    }

    @Test
    fun `active workout stays current when a queued finished workout started later`() {
        // Clock moved backward: the queued finish started after the active workout.
        val skewed = legacyJson.replace("2026-07-19T09:00:00Z", "2026-07-21T09:00:00Z")
            .replace("2026-07-19T10:00:00Z", "2026-07-21T10:00:00Z")
        val state = requireNotNull(upgradeLegacyWorkoutState(skewed))

        assertEquals("active-1", state.activeWorkout?.id)
        val finishedStart = state.pendingFinished.single().startedAtMs
        assertEquals(finishedStart + 1, state.transportIntent?.startedAtMs)
        assertEquals("finished-1", state.desiredMailbox.candidate?.workoutId)
        assertEquals(state, upgradeLegacyWorkoutState(skewed))
    }

    @Test
    fun `non legacy input is not upgraded`() {
        assertNull(upgradeLegacyWorkoutState("not-json"))
        assertNull(upgradeLegacyWorkoutState("{\"formatVersion\":99}"))
    }
}
