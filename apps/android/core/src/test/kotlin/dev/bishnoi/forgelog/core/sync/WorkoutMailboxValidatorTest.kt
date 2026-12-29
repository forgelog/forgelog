package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.model.ActiveLoggedSet
import dev.bishnoi.forgelog.core.model.ActiveWorkoutBody
import dev.bishnoi.forgelog.core.model.ActiveWorkoutExercise
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.EntryVersion
import dev.bishnoi.forgelog.core.model.LoggedSetBody
import dev.bishnoi.forgelog.core.model.LoggedSetFields
import dev.bishnoi.forgelog.core.model.VersionedValue
import dev.bishnoi.forgelog.core.model.WorkoutBody
import dev.bishnoi.forgelog.core.model.WorkoutExerciseBody
import dev.bishnoi.forgelog.core.model.WorkoutExerciseFields
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutReceipt
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import dev.bishnoi.forgelog.core.support.Resources
import dev.bishnoi.forgelog.core.sync.WorkoutMailboxValidator.receiptMatchesPendingFinish
import dev.bishnoi.forgelog.core.sync.WorkoutMailboxValidator.validateWorkoutMailbox
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port of apps/mobile/src/sync/__tests__/workoutMailboxValidator.test.ts. */
class WorkoutMailboxValidatorTest {
    private val validJson = Resources.json("fixtures/workout-mailbox.json")
    private val validMailbox: WorkoutMailbox =
        WorkoutSyncJson.decodeFromJsonElement(WorkoutMailbox.serializer(), validJson)

    private val receipt = WorkoutReceipt("workout-1", 1000, 1002)
    private val version = EntryVersion(1001, WorkoutWriter.WATCH)

    private fun json(mailbox: WorkoutMailbox): JsonElement =
        WorkoutSyncJson.encodeToJsonElement(WorkoutMailbox.serializer(), mailbox)

    private fun validateWatch(mailbox: WorkoutMailbox, known: List<AuthoredWorkoutReplica> = emptyList()) =
        validateWorkoutMailbox(WorkoutWriter.WATCH, json(mailbox), known)

    private fun active(mailbox: WorkoutMailbox) = assertIs<WorkoutReplicaState.Active>(mailbox.candidate!!.state).workout

    private fun WorkoutMailbox.withBody(change: (ActiveWorkoutBody) -> ActiveWorkoutBody): WorkoutMailbox {
        val candidate = candidate!!
        val state = assertIs<WorkoutReplicaState.Active>(candidate.state)
        return copy(candidate = candidate.copy(state = state.copy(workout = change(state.workout))))
    }

    private fun WorkoutMailbox.withChangedAt(changedAtMs: Long) = copy(candidate = candidate!!.copy(changedAtMs = changedAtMs))

    private fun exerciseFields(notes: String? = null) =
        WorkoutExerciseFields("bench", "Bench Press", null, null, "weight_reps", notes)

    private fun setFields(weight: Double = 60.0, completed: Boolean = true, completedAtMs: Long? = 1001) =
        LoggedSetFields(null, "normal", weight, 8, null, null, null, completed, completedAtMs)

    private fun liveSet(id: String = "set-1", fields: LoggedSetFields = setFields()) =
        ActiveLoggedSet(id, version, false, 0, fields)

    private fun liveExercise(id: String = "exercise-1", sets: List<ActiveLoggedSet> = listOf(liveSet())) =
        ActiveWorkoutExercise(id, version, false, 0, exerciseFields(), sets)

    private fun mailboxWithEntries(): WorkoutMailbox =
        validMailbox.withBody { it.copy(exercises = listOf(liveExercise())) }

    private fun withExercise(change: (ActiveWorkoutExercise) -> ActiveWorkoutExercise) =
        mailboxWithEntries().withBody { it.copy(exercises = listOf(change(it.exercises[0]))) }

    private fun withSet(change: (ActiveLoggedSet) -> ActiveLoggedSet) =
        withExercise { it.copy(sets = listOf(change(it.sets[0]))) }

    private fun authored(mailbox: WorkoutMailbox) = AuthoredWorkoutReplica(WorkoutWriter.WATCH, mailbox.candidate!!)

    @Test
    fun `accepts the shared valid fixture from the watch path`() {
        assertEquals(validMailbox, validateWorkoutMailbox(WorkoutWriter.WATCH, validJson, emptyList()))
    }

    @Test
    fun `rejects unsupported versions and receipts in the watch mailbox`() {
        val obj = validJson as JsonObject
        assertNull(validateWorkoutMailbox(WorkoutWriter.WATCH, JsonObject(obj + ("protocol_version" to JsonPrimitive(99))), emptyList()))
        assertNull(validateWatch(validMailbox.copy(watchReceipt = receipt)))
    }

    @Test
    fun `keeps a valid phone receipt when its coexisting candidate is invalid`() {
        val invalidCandidate = buildJsonObject {
            put("protocol_version", 1)
            put("candidate", buildJsonObject { put("invalid", true) })
            put("watch_receipt", WorkoutSyncJson.encodeToJsonElement(WorkoutReceipt.serializer(), receipt))
        }
        assertEquals(
            WorkoutMailbox(1, null, receipt),
            validateWorkoutMailbox(WorkoutWriter.PHONE, invalidCandidate, emptyList()),
        )

        val semanticallyInvalid = validMailbox.withBody {
            it.copy(fields = it.fields.copy(name = VersionedValue(EntryVersion(1003, WorkoutWriter.WATCH), "Push Day")))
        }.copy(watchReceipt = receipt)
        assertEquals(
            WorkoutMailbox(1, null, receipt),
            validateWorkoutMailbox(WorkoutWriter.PHONE, json(semanticallyInvalid), emptyList()),
        )
    }

    @Test
    fun `rejects a watch mailbox whose only candidate is schema-invalid`() {
        val value = buildJsonObject {
            put("protocol_version", 1)
            put("candidate", buildJsonObject { put("invalid", true) })
            put("watch_receipt", JsonNull)
        }
        assertNull(validateWorkoutMailbox(WorkoutWriter.WATCH, value, emptyList()))
    }

    @Test
    fun `rejects non-canonical arrays, invalid tombstones, and future entry versions`() {
        val tombstone = ActiveWorkoutExercise("a", version, true, 1, null, emptyList())
        val unsorted = validMailbox.withBody { it.copy(exercises = listOf(liveExercise("z", emptyList()), tombstone)) }
        assertNull(validateWatch(unsorted))

        val futureName = validMailbox.withBody {
            it.copy(
                exercises = emptyList(),
                fields = it.fields.copy(name = VersionedValue(EntryVersion(1003, WorkoutWriter.WATCH), "Push Day")),
            )
        }
        assertNull(validateWatch(futureName))
    }

    @Test
    fun `accepts a canonical live exercise and set`() {
        val mailbox = mailboxWithEntries()
        assertEquals(mailbox.candidate, validateWatch(mailbox)?.candidate)
    }

    @Test
    fun `drops each kind of invalid entry independently`() {
        val cases = mapOf(
            "future set version" to withSet { it.copy(version = EntryVersion(1003, WorkoutWriter.WATCH)) },
            "live set with negative position" to withSet { it.copy(position = -1) },
            "invalid set tombstone" to withSet { it.copy(deleted = true, position = null) },
            "incomplete set with completion time" to withSet { it.copy(value = setFields(completed = false)) },
            "future exercise version" to withExercise { it.copy(version = EntryVersion(1003, WorkoutWriter.WATCH)) },
            "live exercise with negative position" to withExercise { it.copy(position = -1) },
            "invalid exercise tombstone" to withExercise { it.copy(deleted = true, value = null) },
            "non-canonical sets" to withExercise { it.copy(sets = listOf(it.sets[0].copy(id = "set-z"), it.sets[0])) },
        )
        for ((name, mailbox) in cases) assertNull(validateWatch(mailbox), name)
    }

    @Test
    fun `rejects reused workout and entry versions with conflicting canonical content`() {
        val knownAuthored = authored(validMailbox)
        val conflicting = validMailbox.withBody {
            it.copy(fields = it.fields.copy(name = it.fields.name.copy(value = "Different name")))
        }
        assertNull(validateWatch(conflicting, listOf(knownAuthored)))

        val reusedId = validMailbox.copy(candidate = validMailbox.candidate!!.copy(startedAtMs = validMailbox.candidate!!.startedAtMs + 1))
        assertNull(validateWatch(reusedId, listOf(knownAuthored)))
    }

    @Test
    fun `rejects reused exercise and set versions or a moved set id`() {
        val knownAuthored = authored(mailboxWithEntries())

        val exerciseConflict = withExercise { it.copy(value = exerciseFields(notes = "Different")) }.withChangedAt(1003)
        assertNull(validateWatch(exerciseConflict, listOf(knownAuthored)))

        val setConflict = withSet { it.copy(value = setFields(weight = 70.0)) }.withChangedAt(1003)
        assertNull(validateWatch(setConflict, listOf(knownAuthored)))

        val movedSet = mailboxWithEntries().withChangedAt(1003).withBody { body ->
            val original = body.exercises[0]
            body.copy(exercises = listOf(original.copy(sets = emptyList()), original.copy(id = "exercise-2")))
        }
        assertNull(validateWatch(movedSet, listOf(knownAuthored)))
    }

    private fun finishedBody(exercises: List<WorkoutExerciseBody> = emptyList()) =
        WorkoutBody(null, null, "Finished", null, null, exercises)

    private fun finishedMailbox(endedAtMs: Long, body: WorkoutBody) = WorkoutMailbox(
        1,
        WorkoutReplica("finished-1", 100, 200, WorkoutReplicaState.Finished(endedAtMs, body)),
        null,
    )

    @Test
    fun `rejects an invalid finished lifecycle and incomplete completion timestamp`() {
        assertNull(validateWatch(finishedMailbox(99, finishedBody())))

        val incomplete = WorkoutExerciseBody(
            "exercise-1", "bench", "Bench Press", null, null, "weight_reps", null,
            listOf(LoggedSetBody("set-1", null, "normal", 60.0, 8, null, null, null, false, 150)),
        )
        assertNull(validateWatch(finishedMailbox(200, finishedBody(listOf(incomplete)))))
    }

    @Test
    fun `a finished workout with a consistent lifecycle is accepted`() {
        assertNotNull(validateWatch(finishedMailbox(200, finishedBody())))
    }

    @Test
    fun `matches receipts to one exact pending watch finish`() {
        val pending = WorkoutReplica("workout-1", 1000, 1002, WorkoutReplicaState.Finished(1002, finishedBody()))
        val exact = WorkoutReceipt("workout-1", 1000, 1002)

        assertTrue(receiptMatchesPendingFinish(exact, pending))
        assertFalse(receiptMatchesPendingFinish(exact.copy(watchChangedAtMs = 1003), pending))
    }
}
