package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.core.model.RoutineExerciseDetail
import dev.bishnoi.forgelog.core.model.RoutineSet
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.SourceRef
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.model.WorkoutExerciseDetail
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RoutineDraftTest {
    private fun fieldDescriptor(key: SetFieldKey): ExerciseTypeFieldDescriptor =
        fieldsForExerciseType(ExerciseType.WEIGHT_REPS).find { it.key == key }
            ?: throw IllegalStateException("Missing descriptor for $key")

    private fun makeLocalId(): () -> String {
        var next = 0
        return { "local-${next++}" }
    }

    private fun makeExercise(id: String, name: String = id) = Exercise(
        id = id,
        name = name,
        muscleGroup = "chest",
        equipment = "barbell",
        exerciseType = "weight_reps",
        isCustom = false,
        instructions = emptyList(),
        images = emptyList(),
        secondaryMuscles = emptyList(),
        createdAt = "2026-01-01",
    )

    private val detail = RoutineDetail(
        id = "routine-1",
        name = "Push Day",
        notes = "Heavy",
        position = 0,
        createdAt = "2026-01-01",
        updatedAt = "2026-01-01",
        exercises = listOf(
            RoutineExerciseDetail(
                id = "re-1",
                routineId = "routine-1",
                exerciseId = "bench",
                position = 0,
                supersetGroupId = "group-a",
                exerciseType = "weight_reps",
                notes = "Pause",
                exercise = makeExercise("bench", "Bench Press"),
                sets = listOf(
                    RoutineSet(
                        id = "rs-1",
                        routineExerciseId = "re-1",
                        position = 0,
                        setType = SetType.NORMAL,
                        targetWeight = 80.0,
                        targetReps = 8,
                        targetDurationSeconds = null,
                        targetDistanceMeters = null,
                    ),
                ),
            ),
        ),
    )

    private val workoutDetail = WorkoutDetail(
        id = "workout-1",
        routineId = null,
        name = "Bench PR Day",
        startedAt = "2026-07-11T09:00:00.000Z",
        endedAt = "2026-07-11T10:05:00.000Z",
        notes = "Felt strong",
        bodyweightKg = null,
        exercises = listOf(
            WorkoutExerciseDetail(
                id = "we-1",
                workoutId = "workout-1",
                exerciseId = "bench",
                position = 0,
                sourceRoutineExercise = SourceRef.None,
                supersetGroupId = "group-a",
                exerciseType = "weight_reps",
                notes = "Pause",
                exercise = makeExercise("bench", "Bench Press"),
                sets = listOf(
                    LoggedSet(
                        id = "ls-1",
                        workoutExerciseId = "we-1",
                        position = 0,
                        sourceRoutineSet = SourceRef.None,
                        setType = SetType.NORMAL,
                        weight = 100.0,
                        reps = 5,
                        durationSeconds = null,
                        distanceMeters = null,
                        rpe = 8.0,
                        completed = true,
                        completedAt = "2026-07-11T09:30:00.000Z",
                    ),
                ),
            ),
        ),
    )

    @Test
    fun `converts routine detail to a draft without mutating source objects`() {
        val source = detail.copy() // all model types are immutable data classes
        val draft = routineDetailToDraft(source, makeLocalId())

        assertEquals("routine-1", draft.routineId)
        assertEquals("Push Day", draft.name)
        assertEquals("Heavy", draft.notes)
        assertEquals(1, draft.exercises.size)
        val exercise = draft.exercises[0]
        assertEquals("local-0", exercise.localId)
        assertEquals("re-1", exercise.persistedId)
        assertEquals("bench", exercise.exerciseId)
        assertEquals("group-a", exercise.supersetGroupId)
        assertEquals("Pause", exercise.notes)
        assertEquals(1, exercise.sets.size)
        assertEquals("local-1", exercise.sets[0].localId)
        assertEquals("rs-1", exercise.sets[0].persistedId)
        assertEquals(detail, source)
        assertNotSame<Any>(source.exercises[0].sets[0], draft.exercises[0].sets[0])
    }

    @Test
    fun `converts workout detail to a new routine draft with logged set targets`() {
        val source = workoutDetail.copy()
        val draft = workoutDetailToRoutineDraft(source, makeLocalId())

        assertEquals("Bench PR Day", draft.name)
        assertEquals("Felt strong", draft.notes)
        assertEquals(1, draft.exercises.size)
        val exercise = draft.exercises[0]
        assertEquals("local-0", exercise.localId)
        assertEquals("bench", exercise.exerciseId)
        assertEquals("group-a", exercise.supersetGroupId)
        assertEquals("Pause", exercise.notes)
        assertEquals(1, exercise.sets.size)
        assertEquals("local-1", exercise.sets[0].localId)
        assertEquals(SetType.NORMAL, exercise.sets[0].setType)
        assertEquals(100.0, exercise.sets[0].targetWeight)
        assertEquals(5, exercise.sets[0].targetReps)
        // TS: 'routineId'/'persistedId' in object === false (keys absent); here they are null.
        assertNull(draft.routineId)
        assertNull(draft.exercises[0].persistedId)
        assertNull(draft.exercises[0].sets[0].persistedId)
        assertEquals(workoutDetail, source)
    }

    @Test
    fun `creates an empty new routine draft`() {
        assertEquals(RoutineDraft(name = "", notes = "", exercises = emptyList()), createEmptyRoutineDraft())
    }

    @Test
    fun `adds an exercise with the current empty-set strategy`() {
        val draft = addExerciseToDraft(createEmptyRoutineDraft(), makeExercise("bench"), makeLocalId())

        assertEquals(1, draft.exercises.size)
        val exercise = draft.exercises[0]
        assertEquals("local-0", exercise.localId)
        assertEquals("bench", exercise.exerciseId)
        assertNull(exercise.supersetGroupId)
        assertEquals("weight_reps", exercise.exerciseType)
        assertNull(exercise.notes)
        assertEquals(emptyList(), exercise.sets)
    }

    @Test
    fun `add, remove, and move operations preserve order and local ids`() {
        val ids = makeLocalId()
        var draft = createEmptyRoutineDraft()
        draft = addExerciseToDraft(draft, makeExercise("bench"), ids)
        draft = addExerciseToDraft(draft, makeExercise("squat"), ids)
        draft = addSetToDraft(draft, "local-0", ids)
        draft = addSetToDraft(
            updateDraftSetField(draft, "local-0", "local-2", fieldDescriptor(SetFieldKey.WEIGHT), "100"),
            "local-0",
            ids,
        )
        draft = moveExerciseInDraft(draft, 0, 1)
        draft = removeSetFromDraft(draft, "local-0", "local-2")
        draft = removeExerciseFromDraft(draft, "local-1")

        assertEquals(listOf("local-0"), draft.exercises.map { it.localId })
        assertEquals(1, draft.exercises[0].sets.size)
        assertEquals("local-3", draft.exercises[0].sets[0].localId)
        assertEquals(100.0, draft.exercises[0].sets[0].targetWeight)
    }

    @Test
    fun `set field updates affect only the intended set and field`() {
        val ids = makeLocalId()
        var draft = addExerciseToDraft(createEmptyRoutineDraft(), makeExercise("bench"), ids)
        draft = addSetToDraft(draft, "local-0", ids)
        draft = addSetToDraft(draft, "local-0", ids)

        val updated = updateDraftSetField(draft, "local-0", "local-2", fieldDescriptor(SetFieldKey.REPS), "5")

        val sets = updated.exercises[0].sets
        assertEquals(2, sets.size)
        assertEquals("local-1", sets[0].localId)
        assertNull(sets[0].targetReps)
        assertEquals("local-2", sets[1].localId)
        assertEquals(5, sets[1].targetReps)
    }

    @Test
    fun `validation trims name and notes and rejects missing name or empty exercises`() {
        val ids = makeLocalId()
        val empty = validateRoutineDraft(createEmptyRoutineDraft())
        assertEquals(false, empty.ok)
        assertEquals("Routine name is required.", empty.errors.name)
        assertEquals("Add at least one exercise before saving.", empty.errors.exercises)

        val draft = updateDraftName(
            addExerciseToDraft(createEmptyRoutineDraft(), makeExercise("bench"), ids),
            "  Push  ",
        )
        val valid = validateRoutineDraft(draft.copy(notes = "  Notes  "))
        assertEquals(true, valid.ok)
        assertIs<RoutineDraftValidationResult.Valid>(valid)
        assertEquals("Push", valid.value.name)
        assertEquals("Notes", valid.value.notes)
    }

    // TS asserts `'isNew' in draft` / `'mode' in draft` are false. A Kotlin data class has a fixed
    // property set, so assert the exact shape of the draft instead.
    @Test
    fun `draft data does not include route mode concerns`() {
        val draft = createEmptyRoutineDraft()

        val properties = RoutineDraft::class.java.declaredFields.map { it.name }.toSet()
        assertEquals(setOf("routineId", "name", "notes", "exercises"), properties)
        assertTrue("isNew" !in properties && "mode" !in properties)
        assertSame(draft, draft)
    }

    // Additions for behaviours TS tests do not pin down.

    @Test
    fun `extra - rejected input leaves the draft unchanged and cleared input nulls the field`() {
        val ids = makeLocalId()
        var draft = addExerciseToDraft(createEmptyRoutineDraft(), makeExercise("bench"), ids)
        draft = addSetToDraft(draft, "local-0", ids)
        val weight = fieldDescriptor(SetFieldKey.WEIGHT)
        val reps = fieldDescriptor(SetFieldKey.REPS)

        val withWeight = updateDraftSetField(draft, "local-0", "local-1", weight, "77.5")
        assertEquals(77.5, withWeight.exercises[0].sets[0].targetWeight)
        assertSame(withWeight, updateDraftSetField(withWeight, "local-0", "local-1", weight, "-1"))
        assertSame(withWeight, updateDraftSetField(withWeight, "local-0", "local-1", reps, "2.5"))
        assertNull(updateDraftSetField(withWeight, "local-0", "local-1", weight, "  ").exercises[0].sets[0].targetWeight)
        // Above Int range: TS would store it, Kotlin treats it as rejected (reps are Int).
        assertSame(withWeight, updateDraftSetField(withWeight, "local-0", "local-1", reps, "99999999999"))
    }

    @Test
    fun `extra - add set copies the previous set and move is a no-op out of range`() {
        val ids = makeLocalId()
        var draft = addExerciseToDraft(createEmptyRoutineDraft(), makeExercise("bench"), ids)
        draft = addExerciseToDraft(draft, makeExercise("squat"), ids)
        draft = addSetToDraft(draft, "local-0", ids)
        draft = updateDraftSetField(draft, "local-0", "local-2", fieldDescriptor(SetFieldKey.REPS), "6")
        draft = addSetToDraft(draft, "local-0", ids)
        assertEquals(6, draft.exercises[0].sets[1].targetReps)
        assertSame(draft, moveExerciseInDraft(draft, 0, -1))
        assertSame(draft, moveExerciseInDraft(draft, 1, 1))
        assertEquals(listOf("local-1", "local-0"), moveExerciseInDraft(draft, 0, 1).exercises.map { it.localId })
    }
}
