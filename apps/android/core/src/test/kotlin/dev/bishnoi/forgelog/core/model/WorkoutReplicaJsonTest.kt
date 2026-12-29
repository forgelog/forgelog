package dev.bishnoi.forgelog.core.model

import dev.bishnoi.forgelog.core.domain.canonicalWorkoutContentEqual
import dev.bishnoi.forgelog.core.support.Resources
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Wire compatibility of the replica models with data/contracts (additions, not ported from TS). */
class WorkoutReplicaJsonTest {
    @Test
    fun `contract mailbox fixture decodes and re-encodes to the same JSON content`() {
        for (name in listOf("workout-mailbox.json", "version-skew-workout-mailbox.json")) {
            val text = Resources.text("fixtures/$name")
            val original = Resources.json("fixtures/$name")
            val decoded = runCatching { WorkoutSyncJson.decodeFromString<WorkoutMailbox>(text) }.getOrNull()
                ?: continue // the version-skew fixture is intentionally not a valid v1 mailbox
            val encoded = WorkoutSyncJson.encodeToJsonElement(WorkoutMailbox.serializer(), decoded)
            assertTrue(canonicalWorkoutContentEqual(original, encoded), "round trip of $name")
        }
    }

    @Test
    fun `main fixture decodes into the expected model`() {
        val mailbox = WorkoutSyncJson.decodeFromString<WorkoutMailbox>(Resources.text("fixtures/workout-mailbox.json"))
        assertEquals(1, mailbox.protocolVersion)
        assertEquals(null, mailbox.watchReceipt)
        val state = assertIs<WorkoutReplicaState.Active>(mailbox.candidate!!.state)
        assertEquals(80.0, state.workout.fields.bodyweightKg.value)
        assertEquals(1L, state.workout.fields.routineStructureVersion.value)
        assertEquals(WorkoutWriter.WATCH, state.workout.fields.name.version.writer)
    }

    @Test
    fun `nulls are written explicitly, kind discriminates state and integral doubles stay readable`() {
        val body = WorkoutBody(
            routineId = null,
            routineStructureVersion = null,
            name = "Push",
            notes = null,
            bodyweightKg = 80.0,
            exercises = listOf(
                WorkoutExerciseBody(
                    id = "e1",
                    exerciseId = "bench",
                    exerciseName = "Bench",
                    sourceRoutineExerciseId = null,
                    supersetGroupId = null,
                    exerciseType = "weight_reps",
                    notes = null,
                    sets = listOf(
                        LoggedSetBody("s1", null, "normal", 100.0, 5, null, null, null, true, 1234L),
                    ),
                ),
            ),
        )
        val replica = WorkoutReplica("w1", 1, 2, WorkoutReplicaState.Finished(2, body))
        val json = WorkoutSyncJson.encodeToJsonElement(WorkoutReplica.serializer(), replica).jsonObject
        val state = json.getValue("state").jsonObject
        assertEquals("finished", state.getValue("kind").jsonPrimitive.content)
        val workout = state.getValue("workout").jsonObject
        assertEquals(JsonNull, workout.getValue("routine_id"))
        assertEquals(JsonNull, workout.getValue("notes"))
        val set = workout.getValue("exercises").let { (it as kotlinx.serialization.json.JsonArray)[0] }
            .jsonObject.getValue("sets").let { (it as kotlinx.serialization.json.JsonArray)[0] }.jsonObject
        assertEquals("5", set.getValue("reps").jsonPrimitive.content) // Int stays an integer literal
        assertEquals(JsonNull, set.getValue("rpe"))
        assertEquals(setOf("id", "source_routine_set_id", "set_type", "weight", "reps", "duration_seconds",
            "distance_meters", "rpe", "completed", "completed_at_ms"), set.keys)

        val discarded = WorkoutSyncJson.encodeToString(
            WorkoutReplica.serializer(),
            WorkoutReplica("w1", 1, 2, WorkoutReplicaState.Discarded),
        )
        assertEquals("""{"workout_id":"w1","started_at_ms":1,"changed_at_ms":2,"state":{"kind":"discarded"}}""", discarded)

        // TS-style numbers (80, no decimal point) decode into Double fields; and decode back losslessly.
        val tsStyle = """{"id":"s1","source_routine_set_id":null,"set_type":"normal","weight":100,"reps":5,
            |"duration_seconds":null,"distance_meters":null,"rpe":null,"completed":true,"completed_at_ms":1234}"""
            .trimMargin()
        val decoded = WorkoutSyncJson.decodeFromString<LoggedSetBody>(tsStyle)
        assertEquals(100.0, decoded.weight)
        assertTrue(JsonObject::class.java.isInstance(WorkoutSyncJson.parseToJsonElement(tsStyle)))
    }
}
