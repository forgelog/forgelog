package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import dev.bishnoi.forgelog.core.support.StoreRule
import dev.bishnoi.forgelog.core.util.toIsoString
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Port of db/repositories/__tests__/workoutReplicas.test.ts. */
class WorkoutReplicasRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val db get() = rule.db

    private suspend fun count(table: String) = db.first("SELECT COUNT(*) FROM $table") { it.int(0) }
    private suspend fun stateKind(id: String) = db.first("SELECT state_kind FROM workout_replica_state WHERE workout_id = ?", id) { it.text(0) }

    @Test
    fun `active workout lives only in canonical replica storage and survives reads`() = runBlocking {
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "Replica workout", nowMs = 1000)

        val active = assertNotNull(WorkoutReplicas.getActiveWorkoutFromReplica(db))
        assertEquals(workout.id, active.id)
        assertEquals("Replica workout", active.name)
        assertEquals(toIsoString(1000), active.startedAt)
        assertEquals(0, count("workouts"))

        val json = db.first("SELECT desired_mailbox_json FROM workout_mailbox_state WHERE id = 0") { it.text(0) }!!
        val mailbox = WorkoutSyncJson.decodeFromString(WorkoutMailbox.serializer(), json)
        assertEquals(1, mailbox.protocolVersion)
        assertEquals(workout.id, mailbox.candidate?.workoutId)
        assertIs<WorkoutReplicaState.Active>(mailbox.candidate?.state)
        assertNull(mailbox.watchReceipt)
        // Raw JSON shape: the discriminator is `kind`.
        assertEquals("active", kotlinx.serialization.json.Json.parseToJsonElement(json).jsonObject["candidate"]!!.jsonObject["state"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
    }

    @Test
    fun `active exercise and set mutations persist as versioned replica entries`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, nowMs = 1000)
        val exercise = WorkoutReplicas.addExerciseToActiveReplica(db, workout.id, bench.id, 1001)
        val set = WorkoutReplicas.addSetToActiveReplica(db, exercise.id, SetType.NORMAL, 1002)

        WorkoutReplicas.updateActiveSetValues(db, set.id, LoggedSetValueUpdate(weight = Opt.Of(100.0), reps = Opt.Of(5)), 1003)
        WorkoutReplicas.setActiveSetCompletion(db, set.id, true, 1004)

        val detail = assertNotNull(WorkoutReplicas.getWorkoutDetailFromReplica(db, workout.id))
        assertEquals(workout.id, detail.id)
        val e = detail.exercises.single()
        assertEquals(exercise.id, e.id)
        assertEquals(bench.id, e.exerciseId)
        assertEquals(bench.name, e.exercise.name)
        val s = e.sets.single()
        assertEquals(listOf(set.id, 100.0, 5, true), listOf(s.id, s.weight, s.reps, s.completed))
        assertEquals(toIsoString(1004), s.completedAt)
    }

    @Test
    fun `moving exercises assigns dense positions when merged positions collide`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val squat = rule.seededExercise("Barbell Full Squat")
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, nowMs = 1000)
        val first = WorkoutReplicas.addExerciseToActiveReplica(db, workout.id, bench.id, 1001)
        WorkoutReplicas.addExerciseToActiveReplica(db, workout.id, squat.id, 1002)
        val authored = WorkoutReplicas.listAuthoredWorkoutReplicas(db)[0]
        val state = assertIs<WorkoutReplicaState.Active>(authored.replica.state)
        WorkoutReplicas.saveAuthoredWorkoutReplica(
            db,
            authored.copy(
                replica = authored.replica.copy(
                    state = WorkoutReplicaState.Active(
                        state.workout.copy(
                            exercises = state.workout.exercises.map { it.copy(id = if (it.id == first.id) "Z" else "a", position = 0) },
                        ),
                    ),
                ),
            ),
        )

        WorkoutReplicas.moveActiveExercise(db, "Z", 1, 1003)

        val detail = assertNotNull(WorkoutReplicas.getWorkoutDetailFromReplica(db, workout.id))
        assertEquals(listOf("a", "Z"), detail.exercises.map { it.id })
    }

    @Test
    fun `finishing atomically projects one immutable snapshot into normalized history`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, name = "Finish me", nowMs = 1000)
        val exercise = WorkoutReplicas.addExerciseToActiveReplica(db, workout.id, bench.id, 1001)
        val set = WorkoutReplicas.addSetToActiveReplica(db, exercise.id, SetType.NORMAL, 1002)
        WorkoutReplicas.updateActiveSetValues(db, set.id, LoggedSetValueUpdate(weight = Opt.Of(100.0), reps = Opt.Of(5)), 1003)
        WorkoutReplicas.setActiveSetCompletion(db, set.id, true, 1004)

        WorkoutReplicas.finishActiveWorkout(db, workout.id, 2000)

        assertNull(WorkoutReplicas.getActiveWorkoutFromReplica(db))
        val row = db.first("SELECT id, name, ended_at FROM workouts WHERE id = ?", workout.id) { Triple(it.text(0), it.text(1), it.text(2)) }
        assertEquals(Triple(workout.id, "Finish me", toIsoString(2000)), row)
        assertEquals("finished", stateKind(workout.id))
    }

    @Test
    fun `finishing remains durable after the source routine is deleted`() = runBlocking {
        db.run("INSERT INTO routines (id, name) VALUES ('deleted-routine', 'Deleted Routine')")
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, routineId = "deleted-routine", nowMs = 1000)
        db.run("DELETE FROM routines WHERE id = 'deleted-routine'")

        WorkoutReplicas.finishActiveWorkout(db, workout.id, 2000)

        assertNull(db.first("SELECT routine_id FROM workouts WHERE id = ?", workout.id) { it.textOrNull(0) })
        assertEquals(1, count("workouts"))
    }

    @Test
    fun `terminal mutations reject an older hidden active generation`() = runBlocking {
        val workoutA = WorkoutReplicas.startActiveWorkoutReplica(db, name = "A", nowMs = 1000)
        val activeA = WorkoutReplicas.listAuthoredWorkoutReplicas(db)[0].replica
        WorkoutReplicas.saveAuthoredWorkoutReplica(
            db,
            AuthoredWorkoutReplica(WorkoutWriter.WATCH, activeA.copy(workoutId = "newer-b", startedAtMs = 2000, changedAtMs = 2000)),
        )

        assertEquals("Active workout not found", assertFailsWith<IllegalStateException> { WorkoutReplicas.finishActiveWorkout(db, workoutA.id, 2001) }.message)
        assertEquals("Active workout not found", assertFailsWith<IllegalStateException> { WorkoutReplicas.discardActiveWorkout(db, workoutA.id, 2001) }.message)
    }

    @Test
    fun `discarding leaves a terminal fence without creating history`() = runBlocking {
        val workout = WorkoutReplicas.startActiveWorkoutReplica(db, nowMs = 1000)

        WorkoutReplicas.discardActiveWorkout(db, workout.id, 1001)

        assertNull(WorkoutReplicas.getActiveWorkoutFromReplica(db))
        assertEquals(0, count("workouts"))
        assertEquals("discarded", stateKind(workout.id))
    }
}
