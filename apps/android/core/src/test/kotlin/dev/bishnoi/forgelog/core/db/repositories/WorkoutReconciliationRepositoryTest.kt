package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.ExerciseFilters
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.domain.materializeActiveWorkout
import dev.bishnoi.forgelog.core.model.ActiveWorkoutBody
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.EntryVersion
import dev.bishnoi.forgelog.core.model.LoggedSetBody
import dev.bishnoi.forgelog.core.model.VersionedValue
import dev.bishnoi.forgelog.core.model.WorkoutBody
import dev.bishnoi.forgelog.core.model.WorkoutExerciseBody
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutReceipt
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port of db/repositories/__tests__/workoutReconciliation.test.ts. */
class WorkoutReconciliationRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val db get() = rule.db

    private fun mailbox(candidate: WorkoutReplica?): JsonElement =
        WorkoutSyncJson.encodeToJsonElement(WorkoutMailbox.serializer(), WorkoutMailbox(1, candidate, null))

    private suspend fun apply(candidate: WorkoutReplica?, nowMs: Long) =
        WorkoutReconciliation.applyWatchWorkoutMailbox(db, mailbox(candidate), nowMs)

    private suspend fun single() = WorkoutReplicas.listAuthoredWorkoutReplicas(db).single()
    private suspend fun desired() = WorkoutReplicas.getDesiredPhoneMailbox(db)
    private suspend fun count(sql: String, vararg args: Any?) = db.first(sql, *args) { it.int(0) }

    private fun activeBody(replica: WorkoutReplica) = assertIs<WorkoutReplicaState.Active>(replica.state).workout

    private fun finishedWatchWorkout(id: String, startedAtMs: Long, endedAtMs: Long, name: String) = WorkoutReplica(
        workoutId = id,
        startedAtMs = startedAtMs,
        changedAtMs = maxOf(startedAtMs, endedAtMs),
        state = WorkoutReplicaState.Finished(
            endedAtMs,
            WorkoutBody(null, null, name, null, null, emptyList()),
        ),
    )

    private suspend fun rejected() =
        db.all("SELECT workout_id, reason FROM rejected_watch_workouts ORDER BY workout_id") { it.text(0) to it.text(1) }

    private fun withWatchNote(body: ActiveWorkoutBody, note: String, at: Long) = body.copy(
        fields = body.fields.copy(notes = VersionedValue(EntryVersion(at, WorkoutWriter.WATCH), note)),
    )

    @Test
    fun `independent active edits join and create one local transport candidate`() = runBlocking {
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "Base", nowMs = 1000)
        val base = single().replica
        WorkoutReplicas.updateActiveWorkoutName(db, workout.id, "Phone name", 1001)
        val watch = base.copy(changedAtMs = 1002, state = WorkoutReplicaState.Active(withWatchNote(activeBody(base), "Watch note", 1002)))

        apply(watch, 1003)

        val detail = assertNotNull(WorkoutReplicas.getWorkoutDetailFromReplica(db, workout.id))
        assertEquals("Phone name", detail.name)
        assertEquals("Watch note", detail.notes)
        val candidate = assertNotNull(desired().candidate)
        assertEquals(workout.id, candidate.workoutId)
        assertEquals(1003L, candidate.changedAtMs)
        assertIs<WorkoutReplicaState.Active>(candidate.state)
        Unit
    }

    @Test
    fun `joining a late older workout preserves a newer workout transport intent`() = runBlocking {
        val workoutA = WorkoutReplicas.startActiveWorkoutReplica(db, name = "A", nowMs = 1000)
        val baseA = single().replica
        WorkoutReplicas.updateActiveWorkoutName(db, workoutA.id, "Phone A", 1001)
        val workoutB = baseA.copy(workoutId = "workout-b", startedAtMs = 2000, changedAtMs = 2000)
        WorkoutReplicas.saveAuthoredWorkoutReplica(db, AuthoredWorkoutReplica(WorkoutWriter.WATCH, workoutB))
        WorkoutReplicas.updateActiveWorkoutName(db, workoutB.workoutId, "Phone B", 2001)
        val watchA = baseA.copy(changedAtMs = 1002, state = WorkoutReplicaState.Active(withWatchNote(activeBody(baseA), "Late watch note", 1002)))

        apply(watchA, 2002)

        assertEquals(workoutB.workoutId, desired().candidate?.workoutId)
        val detail = assertNotNull(WorkoutReplicas.getWorkoutDetailFromReplica(db, workoutA.id))
        assertEquals("Phone A", detail.name)
        assertEquals("Late watch note", detail.notes)
    }

    @Test
    fun `watch finish is durable before its exact receipt is exposed and replay is idempotent`() = runBlocking {
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "Watch finish", nowMs = 1000)
        val active = single().replica
        val finished = active.copy(
            changedAtMs = 1100,
            state = WorkoutReplicaState.Finished(1100, materializeActiveWorkout(activeBody(active))),
        )

        apply(finished, 1200)
        db.exec(
            """
            CREATE TABLE workout_projection_writes (workout_id TEXT NOT NULL);
            CREATE TRIGGER count_workout_projection_updates
            AFTER UPDATE ON workouts
            BEGIN
              INSERT INTO workout_projection_writes (workout_id) VALUES (NEW.id);
            END;
            """,
        )
        apply(finished, 1201)

        assertEquals(1, count("SELECT COUNT(*) FROM workouts"))
        assertEquals(0, count("SELECT COUNT(*) FROM workout_projection_writes WHERE workout_id = ?", workout.id))
        assertEquals(WorkoutReceipt(workout.id, 1000, 1100), desired().watchReceipt)

        apply(null, 1202)
        assertNull(desired().watchReceipt)
    }

    @Test
    fun `watch finish projects without pre-existing exercise reference data`() = runBlocking {
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "Reference-free", nowMs = 1000)
        val active = single().replica
        val body = WorkoutBody(
            routineId = null,
            routineStructureVersion = null,
            name = "Reference-free",
            notes = null,
            bodyweightKg = null,
            exercises = listOf(
                WorkoutExerciseBody("watch-exercise", "missing-exercise", "Offline Exercise", null, null, "weight_reps", null, emptyList()),
            ),
        )
        val finished = WorkoutReplica(workout.id, active.startedAtMs, 1100, WorkoutReplicaState.Finished(1100, body))

        apply(finished, 1200)

        val detail = assertNotNull(WorkoutReplicas.getWorkoutDetailFromReplica(db, workout.id))
        val exercise = detail.exercises.single().exercise
        assertEquals("missing-exercise", exercise.id)
        assertEquals("Offline Exercise", exercise.name)
        assertFalse(Exercises.listExercises(db, ExerciseFilters()).map { it.id }.contains("missing-exercise"))
        assertEquals(workout.id, desired().watchReceipt?.workoutId)
    }

    @Test
    fun `a malformed candidate is ignored without modifying committed state`() = runBlocking {
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, nowMs = 1000)
        val before = WorkoutReplicas.listAuthoredWorkoutReplicas(db)

        val malformed = JsonObject(
            mapOf(
                "protocol_version" to JsonPrimitive(1),
                "candidate" to JsonObject(mapOf("invalid" to JsonPrimitive(true))),
                "watch_receipt" to JsonNull,
            ),
        )
        assertFalse(WorkoutReconciliation.applyWatchWorkoutMailbox(db, malformed, 1001))

        assertEquals(before, WorkoutReplicas.listAuthoredWorkoutReplicas(db))
        assertEquals(workout.id, desired().candidate?.workoutId)
    }

    @Test
    fun `a losing watch finish is receipted after the winning phone finish is durable while B stays active`() = runBlocking {
        val workoutA = WorkoutReplicas.startActiveWorkoutReplica(db, name = "A", nowMs = 1000)
        val activeA = single().replica
        val watchFinish = activeA.copy(
            changedAtMs = 1100,
            state = WorkoutReplicaState.Finished(1100, materializeActiveWorkout(activeBody(activeA)).copy(name = "Watch final")),
        )
        WorkoutReplicas.finishActiveWorkout(db, workoutA.id, 1200)
        val workoutB = WorkoutReplicas.startActiveWorkoutReplica(db, name = "B", nowMs = 1300)

        apply(watchFinish, 1400)

        val active = assertNotNull(WorkoutReplicas.getActiveWorkoutFromReplica(db))
        assertEquals(workoutB.id to "B", active.id to active.name)
        val detail = assertNotNull(WorkoutReplicas.getWorkoutDetailFromReplica(db, workoutA.id))
        assertEquals(workoutA.id to "A", detail.id to detail.name)
        assertEquals(WorkoutReceipt(workoutA.id, 1000, 1100), desired().watchReceipt)
    }

    @Test
    fun `a later winning finish replaces the normalized history tree as one snapshot`() = runBlocking {
        val exercise = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "Base", nowMs = 1000)
        val active = single().replica
        val set = LoggedSetBody("first-set", null, "normal", 60.0, 8, null, null, null, true, 1050)
        val firstBody = WorkoutBody(
            null, null, "First finish", null, null,
            listOf(WorkoutExerciseBody("finished-exercise", exercise.id, exercise.name, null, null, "weight_reps", null, listOf(set))),
        )
        val secondBody = firstBody.copy(
            name = "Second finish",
            exercises = listOf(firstBody.exercises[0].copy(sets = listOf(set.copy(id = "second-set", weight = 80.0, reps = 5, completedAtMs = 1150)))),
        )
        val first = WorkoutReplica(workout.id, active.startedAtMs, 1100, WorkoutReplicaState.Finished(1100, firstBody))
        val second = first.copy(changedAtMs = 1200, state = WorkoutReplicaState.Finished(1200, secondBody))

        apply(first, 1300)
        apply(second, 1400)

        val detail = assertNotNull(WorkoutReplicas.getWorkoutDetailFromReplica(db, workout.id))
        assertEquals("Second finish", detail.name)
        val s = detail.exercises.single().sets.single()
        assertEquals(Triple("second-set", 80.0, 5), Triple(s.id, s.weight, s.reps))
        val ids = db.all(
            """SELECT ls.id FROM logged_sets ls
               JOIN workout_exercises we ON we.id = ls.workout_exercise_id
               WHERE we.workout_id = ?""",
            workout.id,
        ) { it.text(0) }
        assertEquals(listOf("second-set"), ids)
    }

    @Test
    fun `an invalid finished watch workout is kept and acknowledged so later ones still sync`() = runBlocking {
        val phoneWorkout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "Phone", nowMs = 1000)
        val invalid = finishedWatchWorkout("watch-bad", 2000, 1500, "Ends before it starts")

        assertTrue(apply(invalid, 3000))

        assertEquals(listOf("watch-bad" to "invalid"), rejected())
        val desired = desired()
        assertEquals(phoneWorkout.id, desired.candidate?.workoutId)
        assertEquals(WorkoutReceipt("watch-bad", 2000, 2000), desired.watchReceipt)
        assertEquals(listOf(phoneWorkout.id), WorkoutReplicas.listAuthoredWorkoutReplicas(db).map { it.replica.workoutId })

        val next = finishedWatchWorkout("watch-good", 500, 900, "Next watch workout")
        assertTrue(apply(next, 3001))
        assertEquals("watch-good", desired().watchReceipt?.workoutId)
        assertEquals("Next watch workout", WorkoutReplicas.getWorkoutDetailFromReplica(db, "watch-good")?.name)
    }

    @Test
    fun `a finished watch workout that fails to write is rolled back, kept and acknowledged`() = runBlocking {
        db.exec(
            """
            CREATE TRIGGER reject_watch_projection BEFORE INSERT ON workouts
            WHEN NEW.id = 'watch-unwritable'
            BEGIN
              SELECT RAISE(ABORT, 'simulated projection failure');
            END;
            """,
        )
        val finished = finishedWatchWorkout("watch-unwritable", 1000, 1100, "Unwritable")

        assertTrue(apply(finished, 1200))

        assertEquals(listOf("watch-unwritable" to "unwritable"), rejected())
        assertEquals(emptyList(), WorkoutReplicas.listAuthoredWorkoutReplicas(db))
        assertEquals(WorkoutReceipt("watch-unwritable", 1000, 1100), desired().watchReceipt)
    }

    private suspend fun rejectWritesOf(workoutId: String) = db.exec(
        """
        CREATE TRIGGER reject_watch_projection BEFORE INSERT ON workouts
        WHEN NEW.id = '$workoutId'
        BEGIN
          SELECT RAISE(ABORT, 'simulated projection failure');
        END;
        """,
    )

    @Test
    fun `a set-aside watch workout reaches history once it can be written`() = runBlocking {
        rejectWritesOf("watch-late")
        apply(finishedWatchWorkout("watch-late", 1000, 1100, "Late"), 1200)

        assertEquals(0, WorkoutReconciliation.retryRejectedWatchWorkouts(db, 1300))
        assertEquals(listOf("watch-late" to "unwritable"), rejected())

        db.exec("DROP TRIGGER reject_watch_projection")
        assertEquals(1, WorkoutReconciliation.retryRejectedWatchWorkouts(db, 1400))
        assertEquals(emptyList(), rejected())
        assertEquals("Late", WorkoutReplicas.getWorkoutDetailFromReplica(db, "watch-late")?.name)
        assertEquals(1, count("SELECT COUNT(*) FROM workouts WHERE id = 'watch-late'"))
    }

    @Test
    fun `recovering a set-aside finish ends the copy still active on the phone`() = runBlocking {
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "Both", nowMs = 1000)
        WorkoutReplicas.recomputeActiveRecordOverlay(db, workout.id)
        val active = single().replica
        rejectWritesOf(workout.id)
        val finished = active.copy(
            changedAtMs = 1100,
            state = WorkoutReplicaState.Finished(1100, materializeActiveWorkout(activeBody(active))),
        )
        apply(finished, 1200)
        assertIs<WorkoutReplicaState.Active>(single().replica.state)
        assertEquals(1, count("SELECT COUNT(*) FROM active_workout_overlay"))

        db.exec("DROP TRIGGER reject_watch_projection")
        WorkoutReconciliation.retryRejectedWatchWorkouts(db, 1300)

        assertIs<WorkoutReplicaState.Finished>(single().replica.state)
        assertEquals(0, count("SELECT COUNT(*) FROM active_workout_overlay"))
        assertNull(desired().candidate)
    }

    @Test
    fun `only failures of the storage itself count as temporary`() {
        fun temporary(message: String) = WorkoutReconciliation.isTemporaryStorageFailure(IllegalStateException(message))

        assertTrue(temporary("Error code: 5, message: database is locked"))
        assertTrue(temporary("Error code: 13, message: database or disk is full"))
        assertTrue(temporary("Error code: 778, message: disk I/O error")) // SQLITE_IOERR_WRITE
        assertFalse(temporary("Error code: 19, message: constraint failed"))
        assertFalse(temporary("Error code: 1811, message: trigger")) // SQLITE_CONSTRAINT_TRIGGER
        assertFalse(temporary("Unknown exercise type"))
    }

    @Test
    fun `completing a record set on the watch updates the phone's record events`() = runBlocking {
        val exerciseId = Exercises.listExercises(db, ExerciseFilters()).first { it.exerciseType == "weight_reps" }.id
        suspend fun startWithSet(weight: Double, at: Long): Pair<String, String> {
            val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "W$at", nowMs = at)
            val exercise = WorkoutReplicas.addExerciseToActiveReplica(db, workout.id, exerciseId, at + 1)
            val set = WorkoutReplicas.addSetToActiveReplica(db, exercise.id, nowMs = at + 2)
            WorkoutReplicas.updateActiveSetValues(db, set.id, LoggedSetValueUpdate(weight = Opt.Of(weight), reps = Opt.Of(5)), at + 3)
            return workout.id to set.id
        }
        val (baselineId, baselineSet) = startWithSet(100.0, 1000)
        WorkoutReplicas.setActiveSetCompletion(db, baselineSet, true, 1010)
        WorkoutReplicas.finishActiveWorkout(db, baselineId, 1020)
        val (workoutId, setId) = startWithSet(110.0, 2000)
        val phone = WorkoutReplicas.listAuthoredWorkoutReplicas(db).first { it.replica.workoutId == workoutId }.replica
        val stamp = EntryVersion(2100, WorkoutWriter.WATCH)
        val body = activeBody(phone)
        val onWatch = body.copy(
            exercises = body.exercises.map { exercise ->
                exercise.copy(
                    sets = exercise.sets.map {
                        it.copy(version = stamp, value = it.value!!.copy(completed = true, completedAtMs = 2100))
                    },
                )
            },
        )

        assertTrue(apply(phone.copy(changedAtMs = 2100, state = WorkoutReplicaState.Active(onWatch)), 2200))

        val events = WorkoutReplicas.getActiveWorkoutRecordEvents(db, workoutId)
        assertTrue(events.isNotEmpty())
        assertEquals(setOf<String?>(setId), events.map { it.loggedSetId }.toSet())
    }
}
