package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.ActiveLoggedSet
import dev.bishnoi.forgelog.core.model.ActiveWorkoutBody
import dev.bishnoi.forgelog.core.model.ActiveWorkoutExercise
import dev.bishnoi.forgelog.core.model.ActiveWorkoutFields
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.EntryVersion
import dev.bishnoi.forgelog.core.model.LoggedSetFields
import dev.bishnoi.forgelog.core.model.VersionedValue
import dev.bishnoi.forgelog.core.model.WorkoutBody
import dev.bishnoi.forgelog.core.model.WorkoutExerciseFields
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WorkoutReplicaSyncTest {
    private fun phoneVersion(changedAtMs: Long) = EntryVersion(changedAtMs, WorkoutWriter.PHONE)

    private fun watchVersion(changedAtMs: Long) = EntryVersion(changedAtMs, WorkoutWriter.WATCH)

    private fun activeBody(version: EntryVersion, name: String = "Workout") = ActiveWorkoutBody(
        fields = ActiveWorkoutFields(
            routineId = VersionedValue(version, null),
            routineStructureVersion = VersionedValue(version, null),
            name = VersionedValue(version, name),
            notes = VersionedValue(version, null),
            bodyweightKg = VersionedValue(version, null),
        ),
        exercises = emptyList(),
    )

    private fun activeReplica(
        writer: WorkoutWriter,
        changedAt: Long,
        body: ActiveWorkoutBody,
        workoutId: String = "workout-1",
        startedAt: Long = 100,
    ) = AuthoredWorkoutReplica(
        writer = writer,
        replica = WorkoutReplica(
            workoutId = workoutId,
            startedAtMs = startedAt,
            changedAtMs = changedAt,
            state = WorkoutReplicaState.Active(body),
        ),
    )

    private fun finishedReplica(
        writer: WorkoutWriter,
        changedAt: Long,
        name: String,
        workoutId: String = "workout-1",
        startedAt: Long = 100,
    ) = AuthoredWorkoutReplica(
        writer = writer,
        replica = WorkoutReplica(
            workoutId = workoutId,
            startedAtMs = startedAt,
            changedAtMs = changedAt,
            state = WorkoutReplicaState.Finished(
                endedAtMs = changedAt,
                workout = WorkoutBody(
                    routineId = null,
                    routineStructureVersion = null,
                    name = name,
                    notes = null,
                    bodyweightKg = null,
                    exercises = emptyList(),
                ),
            ),
        ),
    )

    private fun exerciseValue(notes: String? = null) = WorkoutExerciseFields(
        exerciseId = "bench",
        exerciseName = "Bench Press",
        sourceRoutineExerciseId = null,
        supersetGroupId = null,
        exerciseType = "weight_reps",
        notes = notes,
    )

    private fun exercise(
        id: String,
        version: EntryVersion,
        position: Int?,
        deleted: Boolean = false,
        value: WorkoutExerciseFields? = exerciseValue(),
        sets: List<ActiveLoggedSet> = emptyList(),
    ) = ActiveWorkoutExercise(
        id = id,
        version = version,
        deleted = deleted,
        position = position,
        value = value,
        sets = sets,
    )

    // describe('workout replica merge')

    @Test
    fun `workout replica merge - canonical content equality ignores JSON object key order`() {
        assertTrue(
            canonicalWorkoutContentEqual(
                buildJsonObject {
                    put("state", buildJsonObject { put("kind", "discarded") })
                    put("changed_at_ms", 2)
                    put("workout_id", "w1")
                },
                buildJsonObject {
                    put("workout_id", "w1")
                    put("changed_at_ms", 2)
                    put("state", buildJsonObject { put("kind", "discarded") })
                },
            ),
        )
    }

    @Test
    fun `workout replica merge - compares versions by timestamp and then writer`() {
        assertTrue(compareEntryVersions(phoneVersion(2), watchVersion(1)) > 0)
        assertTrue(compareEntryVersions(watchVersion(2), phoneVersion(2)) > 0)
        assertEquals(0, compareEntryVersions(phoneVersion(2), phoneVersion(2)))
    }

    @Test
    fun `workout replica merge - preserves independent field, exercise, and nested-set changes`() {
        val baseVersion = phoneVersion(1)
        val phoneBase = activeBody(baseVersion, "Phone name")
        val phone = phoneBase.copy(
            fields = phoneBase.fields.copy(name = VersionedValue(phoneVersion(3), "Phone name")),
            exercises = listOf(exercise("exercise-1", phoneVersion(2), 0, value = exerciseValue("phone note"))),
        )

        val watchBase = activeBody(baseVersion, "Workout")
        val watch = watchBase.copy(
            fields = watchBase.fields.copy(notes = VersionedValue(watchVersion(4), "watch workout note")),
            exercises = listOf(
                phone.exercises[0].copy(
                    version = watchVersion(1),
                    value = phone.exercises[0].value!!.copy(notes = null),
                    sets = listOf(
                        ActiveLoggedSet(
                            id = "set-1",
                            version = watchVersion(5),
                            deleted = false,
                            position = 0,
                            value = LoggedSetFields(
                                sourceRoutineSetId = null,
                                setType = "normal",
                                weight = 80.0,
                                reps = 8,
                                durationSeconds = null,
                                distanceMeters = null,
                                rpe = null,
                                completed = true,
                                completedAtMs = 5,
                            ),
                        ),
                    ),
                ),
            ),
        )

        val joined = joinActiveWorkoutBodies(phone, watch)

        assertEquals("Phone name", joined.fields.name.value)
        assertEquals("watch workout note", joined.fields.notes.value)
        assertEquals("phone note", joined.exercises[0].value?.notes)
        assertEquals(1, joined.exercises[0].sets.size)
        assertEquals(80.0, joined.exercises[0].sets[0].value?.weight)
    }

    @Test
    fun `workout replica merge - resolves same-entry edits and deletion-versus-edit by entry version`() {
        val older = activeBody(phoneVersion(1)).copy(
            exercises = listOf(exercise("exercise-1", phoneVersion(2), 0)),
        )
        val deleted = activeBody(watchVersion(1)).copy(
            exercises = listOf(
                exercise("exercise-1", watchVersion(3), position = null, deleted = true, value = null),
            ),
        )

        assertEquals(true, joinActiveWorkoutBodies(older, deleted).exercises[0].deleted)
        assertEquals(true, joinActiveWorkoutBodies(deleted, older).exercises[0].deleted)
    }

    @Test
    fun `workout replica merge - join is commutative, associative, and idempotent`() {
        val a = activeBody(phoneVersion(1), "A")
        val bBase = activeBody(watchVersion(2), "B")
        val b = bBase.copy(fields = bBase.fields.copy(notes = VersionedValue(watchVersion(3), "B notes")))
        val c = activeBody(phoneVersion(4), "C")

        assertEquals(joinActiveWorkoutBodies(a, b), joinActiveWorkoutBodies(b, a))
        assertEquals(a, joinActiveWorkoutBodies(a, a))
        assertEquals(
            joinActiveWorkoutBodies(joinActiveWorkoutBodies(a, b), c),
            joinActiveWorkoutBodies(a, joinActiveWorkoutBodies(b, c)),
        )
    }

    @Test
    fun `workout replica merge - canonical entry ordering matches Kotlin code-unit ordering`() {
        val left = activeBody(phoneVersion(1)).copy(
            exercises = listOf(exercise("a", phoneVersion(1), 1)),
        )
        val right = activeBody(phoneVersion(1)).copy(
            exercises = listOf(exercise("Z", phoneVersion(1), 0)),
        )

        assertEquals(listOf("Z", "a"), joinActiveWorkoutBodies(left, right).exercises.map { it.id })
    }

    @Test
    fun `workout replica merge - materialization hides tombstones and orders entries by position then id`() {
        val body = activeBody(phoneVersion(1)).copy(
            exercises = listOf(
                exercise("hidden", phoneVersion(4), position = null, deleted = true, value = null),
                exercise("b", phoneVersion(2), 1),
                exercise("a", phoneVersion(3), 0),
            ),
        )

        assertEquals(listOf("a", "b"), materializeActiveWorkout(body).exercises.map { it.id })
    }

    // describe('workout lifecycle and outbound selection')

    @Test
    fun `workout lifecycle and outbound selection - finished wins unchanged over active and discarded`() {
        val active = activeReplica(WorkoutWriter.PHONE, 9, activeBody(phoneVersion(9)))
        val finished = finishedReplica(WorkoutWriter.WATCH, 8, "Watch snapshot")
        val discarded = AuthoredWorkoutReplica(
            writer = WorkoutWriter.PHONE,
            replica = WorkoutReplica(
                workoutId = "workout-1",
                startedAtMs = 100,
                changedAtMs = 10,
                state = WorkoutReplicaState.Discarded,
            ),
        )

        assertEquals(finished, resolveSameWorkout(active, finished, WorkoutWriter.PHONE, 11))
        assertEquals(finished, resolveSameWorkout(discarded, finished, WorkoutWriter.PHONE, 11))
    }

    @Test
    fun `workout lifecycle and outbound selection - two finished candidates choose one whole snapshot`() {
        val phone = finishedReplica(WorkoutWriter.PHONE, 8, "Phone snapshot")
        val watch = finishedReplica(WorkoutWriter.WATCH, 9, "Watch snapshot")

        val resolved = resolveSameWorkout(phone, watch, WorkoutWriter.PHONE, 10)

        assertEquals(watch, resolved)
        val state = assertIs<WorkoutReplicaState.Finished>(resolved.replica.state)
        assertEquals("Watch snapshot", state.workout.name)
    }

    @Test
    fun `workout lifecycle and outbound selection - a composite active join gets one local envelope without rewriting entry versions`() {
        val phoneBody = activeBody(phoneVersion(1), "Phone")
        val watchBase = activeBody(phoneVersion(1), "Workout")
        val watchBody = watchBase.copy(
            fields = watchBase.fields.copy(notes = VersionedValue(watchVersion(2), "Watch")),
        )

        val resolved = resolveSameWorkout(
            activeReplica(WorkoutWriter.PHONE, 3, phoneBody),
            activeReplica(WorkoutWriter.WATCH, 2, watchBody),
            WorkoutWriter.PHONE,
            4,
        )

        assertEquals(WorkoutWriter.PHONE, resolved.writer)
        assertEquals(4, resolved.replica.changedAtMs)
        val state = assertIs<WorkoutReplicaState.Active>(resolved.replica.state)
        assertEquals(phoneVersion(1), state.workout.fields.name.version)
        assertEquals(watchVersion(2), state.workout.fields.notes.version)
    }

    @Test
    fun `workout lifecycle and outbound selection - current generation is selected independently from lifecycle rank`() {
        val olderFinished = finishedReplica(WorkoutWriter.PHONE, 500, "Old", "old", 100)
        val newerActive = activeReplica(WorkoutWriter.WATCH, 201, activeBody(watchVersion(201)), "new", 200)

        assertEquals(newerActive, selectCurrentGeneration(listOf(olderFinished, newerActive)))
    }

    @Test
    fun `workout lifecycle and outbound selection - watch outbound selection prefers the oldest pending finish`() {
        val active = activeReplica(WorkoutWriter.WATCH, 30, activeBody(watchVersion(30))).replica
        val finishedA = finishedReplica(WorkoutWriter.WATCH, 10, "A", "a", 1).replica
        val finishedB = finishedReplica(WorkoutWriter.WATCH, 20, "B", "b", 2).replica

        assertEquals(
            finishedA,
            selectOutboundCandidate(WorkoutWriter.WATCH, OutboundState(listOf(finishedA, finishedB), active)),
        )
        assertEquals(
            active,
            selectOutboundCandidate(WorkoutWriter.PHONE, OutboundState(listOf(finishedA), active)),
        )
    }
}
