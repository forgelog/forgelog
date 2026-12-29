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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoutineWorkoutStructureTest {
    private fun exercise(id: String, name: String) = Exercise(
        id = id,
        name = name,
        muscleGroup = "chest",
        equipment = "barbell",
        exerciseType = "weight_reps",
        isCustom = false,
        instructions = emptyList(),
        images = emptyList(),
        secondaryMuscles = emptyList(),
        createdAt = "2026-07-01T00:00:00.000Z",
    )

    private fun routine(exercises: List<RoutineExerciseDetail>? = null) = RoutineDetail(
        id = "routine-1",
        name = "Strength",
        notes = "Keep this routine note",
        position = 0,
        createdAt = "2026-07-01T00:00:00.000Z",
        updatedAt = "2026-07-01T00:00:00.000Z",
        exercises = exercises ?: listOf(
            RoutineExerciseDetail(
                id = "routine-exercise-bench",
                routineId = "routine-1",
                exerciseId = "bench",
                position = 0,
                supersetGroupId = null,
                exerciseType = "weight_reps",
                notes = "Keep this exercise note",
                exercise = exercise("bench", "Bench Press"),
                sets = listOf(
                    RoutineSet(
                        id = "routine-set-bench-1",
                        routineExerciseId = "routine-exercise-bench",
                        position = 0,
                        setType = SetType.NORMAL,
                        targetWeight = 100.0,
                        targetReps = 5,
                        targetDurationSeconds = null,
                        targetDistanceMeters = null,
                    ),
                ),
            ),
        ),
    )

    private fun workout(exercises: List<WorkoutExerciseDetail>? = null) = WorkoutDetail(
        id = "workout-1",
        routineId = "routine-1",
        name = "Strength",
        startedAt = "2026-07-22T08:00:00.000Z",
        endedAt = null,
        notes = "A workout-only note",
        bodyweightKg = 80.0,
        exercises = exercises ?: listOf(
            WorkoutExerciseDetail(
                id = "workout-exercise-bench",
                workoutId = "workout-1",
                exerciseId = "bench",
                position = 0,
                sourceRoutineExercise = SourceRef.Id("routine-exercise-bench"),
                supersetGroupId = null,
                exerciseType = "weight_reps",
                notes = "Changed during this workout",
                exercise = exercise("bench", "Bench Press"),
                sets = listOf(
                    LoggedSet(
                        id = "workout-set-bench-1",
                        workoutExerciseId = "workout-exercise-bench",
                        position = 0,
                        sourceRoutineSet = SourceRef.Id("routine-set-bench-1"),
                        setType = SetType.NORMAL,
                        weight = 120.0,
                        reps = 8,
                        durationSeconds = null,
                        distanceMeters = null,
                        rpe = 9.0,
                        completed = true,
                        completedAt = "2026-07-22T08:05:00.000Z",
                    ),
                ),
            ),
        ),
    )

    private fun kinds(changes: List<RoutineStructureChange>) = changes.map { it.kind.wire }

    @Test
    fun `logged values, completion, and notes do not count as routine changes`() {
        assertEquals(emptyList(), findRoutineStructureChanges(routine(), workout()))
    }

    @Test
    fun `reports only structural routine changes`() {
        val squatRoutine = routine(
            listOf(
                routine().exercises[0],
                routine().exercises[0].copy(
                    id = "routine-exercise-squat",
                    exerciseId = "squat",
                    position = 1,
                    exercise = exercise("squat", "Squat"),
                    sets = emptyList(),
                ),
            ),
        )
        val changedWorkout = workout(
            listOf(
                workout().exercises[0].copy(
                    id = "workout-exercise-squat",
                    exerciseId = "squat",
                    position = 0,
                    sourceRoutineExercise = SourceRef.Id("routine-exercise-squat"),
                    supersetGroupId = "pair-a",
                    exercise = exercise("squat", "Squat"),
                    sets = emptyList(),
                ),
                workout().exercises[0].copy(
                    position = 1,
                    supersetGroupId = "pair-a",
                    sets = listOf(
                        workout().exercises[0].sets[0].copy(
                            id = "workout-set-bench-2",
                            position = 0,
                            sourceRoutineSet = SourceRef.None,
                        ),
                        workout().exercises[0].sets[0].copy(position = 1, setType = SetType.WARMUP),
                    ),
                ),
            ),
        )

        assertEquals(
            listOf("exercise-order", "sets-added-or-removed", "set-type-or-order", "superset-grouping"),
            kinds(findRoutineStructureChanges(squatRoutine, changedWorkout)),
        )
    }

    @Test
    fun `reports exercise additions and removals without treating their sets as separate changes`() {
        val added = workout().exercises[0].copy(
            id = "workout-exercise-row",
            exerciseId = "row",
            position = 1,
            sourceRoutineExercise = SourceRef.None,
            exercise = exercise("row", "Row"),
        )

        assertEquals(
            listOf("exercises-added-or-removed"),
            kinds(findRoutineStructureChanges(routine(), workout(listOf(added)))),
        )
    }

    @Test
    fun `updating a routine preserves retained targets and notes while new sets stay targetless`() {
        val currentWorkout = workout(
            listOf(
                workout().exercises[0].copy(
                    notes = "Do not copy this note",
                    sets = listOf(
                        workout().exercises[0].sets[0].copy(weight = 140.0, reps = 3),
                        workout().exercises[0].sets[0].copy(
                            id = "workout-set-bench-2",
                            position = 1,
                            sourceRoutineSet = SourceRef.None,
                            setType = SetType.DROPSET,
                            weight = 60.0,
                            reps = 12,
                        ),
                    ),
                ),
            ),
        )

        assertEquals(
            SaveReadyRoutineDraft(
                routineId = "routine-1",
                name = "Strength",
                notes = "Keep this routine note",
                exercises = listOf(
                    SaveReadyRoutineExercise(
                        exerciseId = "bench",
                        supersetGroupId = null,
                        exerciseType = "weight_reps",
                        notes = "Keep this exercise note",
                        sets = listOf(
                            SaveReadyRoutineSet(
                                setType = SetType.NORMAL,
                                targetWeight = 100.0,
                                targetReps = 5,
                                targetDurationSeconds = null,
                                targetDistanceMeters = null,
                            ),
                            SaveReadyRoutineSet(
                                setType = SetType.DROPSET,
                                targetWeight = null,
                                targetReps = null,
                                targetDurationSeconds = null,
                                targetDistanceMeters = null,
                            ),
                        ),
                    ),
                ),
            ),
            buildRoutineDraftFromWorkout(currentWorkout, RoutineDraftTarget.ExistingRoutine(routine())),
        )
    }

    @Test
    fun `saving a freestyle workout creates a structure-only routine draft`() {
        val draft = buildRoutineDraftFromWorkout(workout(), RoutineDraftTarget.NewRoutine("My Routine"))
        assertNull(draft.routineId)
        assertEquals("My Routine", draft.name)
        assertNull(draft.notes)
        assertEquals(1, draft.exercises.size)
        assertNull(draft.exercises[0].notes)
        assertEquals(1, draft.exercises[0].sets.size)
        val set = draft.exercises[0].sets[0]
        assertNull(set.targetWeight)
        assertNull(set.targetReps)
        assertNull(set.targetDurationSeconds)
        assertNull(set.targetDistanceMeters)
    }

    @Test
    fun `re-added routine items with explicit null origins do not inherit removed targets or notes`() {
        val replacedWorkout = workout(
            listOf(
                workout().exercises[0].copy(
                    sourceRoutineExercise = SourceRef.None,
                    sets = listOf(workout().exercises[0].sets[0].copy(sourceRoutineSet = SourceRef.None)),
                ),
            ),
        )

        assertEquals(
            listOf("exercises-added-or-removed"),
            kinds(findRoutineStructureChanges(routine(), replacedWorkout)),
        )

        val built = buildRoutineDraftFromWorkout(
            replacedWorkout,
            RoutineDraftTarget.ExistingRoutine(routine()),
        ).exercises[0]
        assertNull(built.notes)
        assertNull(built.sets[0].targetWeight)
        assertNull(built.sets[0].targetReps)
    }

    @Test
    fun `stale non-null origins fall back to structural comparison after routine-only edits`() {
        val staleWorkout = workout(
            listOf(
                workout().exercises[0].copy(
                    sourceRoutineExercise = SourceRef.Id("deleted-routine-exercise-id"),
                    sets = listOf(
                        workout().exercises[0].sets[0].copy(
                            sourceRoutineSet = SourceRef.Id("deleted-routine-set-id"),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(emptyList(), findRoutineStructureChanges(routine(), staleWorkout))
        val built = buildRoutineDraftFromWorkout(
            staleWorkout,
            RoutineDraftTarget.ExistingRoutine(routine()),
        ).exercises[0]
        assertEquals("Keep this exercise note", built.notes)
        assertEquals(100.0, built.sets[0].targetWeight)
        assertEquals(5, built.sets[0].targetReps)
    }

    @Test
    fun `a same-position replacement set is structural and remains targetless`() {
        val replacedSetWorkout = workout(
            listOf(
                workout().exercises[0].copy(
                    sets = listOf(workout().exercises[0].sets[0].copy(sourceRoutineSet = SourceRef.None)),
                ),
            ),
        )

        assertEquals(
            listOf("sets-added-or-removed"),
            kinds(findRoutineStructureChanges(routine(), replacedSetWorkout)),
        )
        val set = buildRoutineDraftFromWorkout(
            replacedSetWorkout,
            RoutineDraftTarget.ExistingRoutine(routine()),
        ).exercises[0].sets[0]
        assertNull(set.targetWeight)
        assertNull(set.targetReps)
    }

    @Test
    fun `duplicate exercise origins fall back to occurrence-based membership comparison`() {
        val sourceExercise = workout().exercises[0]
        val duplicateOriginWorkout = workout(
            listOf(sourceExercise, sourceExercise.copy(id = "workout-exercise-bench-duplicate", position = 1)),
        )

        assertEquals(
            listOf("exercises-added-or-removed"),
            kinds(findRoutineStructureChanges(routine(), duplicateOriginWorkout)),
        )
    }

    @Test
    fun `duplicate set origins count as a set membership change`() {
        val sourceSet = workout().exercises[0].sets[0]
        val duplicateOriginWorkout = workout(
            listOf(
                workout().exercises[0].copy(
                    sets = listOf(sourceSet, sourceSet.copy(id = "workout-set-bench-duplicate", position = 1)),
                ),
            ),
        )

        assertTrue(
            "sets-added-or-removed" in kinds(findRoutineStructureChanges(routine(), duplicateOriginWorkout)),
        )
    }

    @Test
    fun `reordering duplicate exercises preserves source-based superset membership`() {
        val routineExercise = routine().exercises[0].copy(sets = emptyList(), supersetGroupId = "pair-a")
        val duplicateRoutineExercise = routineExercise.copy(
            id = "routine-exercise-bench-duplicate",
            position = 1,
            supersetGroupId = null,
        )
        val sourceWorkoutExercise = workout().exercises[0].copy(sets = emptyList(), supersetGroupId = "pair-a")
        val duplicateWorkoutExercise = sourceWorkoutExercise.copy(
            id = "workout-exercise-bench-duplicate",
            position = 0,
            sourceRoutineExercise = SourceRef.Id(duplicateRoutineExercise.id),
            supersetGroupId = null,
        )

        assertEquals(
            listOf("exercise-order"),
            kinds(
                findRoutineStructureChanges(
                    routine(listOf(routineExercise, duplicateRoutineExercise)),
                    workout(listOf(duplicateWorkoutExercise, sourceWorkoutExercise.copy(position = 1))),
                ),
            ),
        )
    }

    @Test
    fun `inserting a new duplicate preserves retained superset membership`() {
        val benchRoutineExercise = routine().exercises[0].copy(sets = emptyList(), supersetGroupId = "pair-a")
        val rowRoutineExercise = benchRoutineExercise.copy(
            id = "routine-exercise-row",
            exerciseId = "row",
            position = 1,
            exercise = exercise("row", "Row"),
        )
        val benchWorkoutExercise = workout().exercises[0].copy(
            position = 1,
            sets = emptyList(),
            supersetGroupId = "pair-a",
        )
        val newBenchWorkoutExercise = benchWorkoutExercise.copy(
            id = "workout-exercise-bench-new",
            position = 0,
            sourceRoutineExercise = SourceRef.None,
            supersetGroupId = null,
        )
        val rowWorkoutExercise = benchWorkoutExercise.copy(
            id = "workout-exercise-row",
            exerciseId = "row",
            position = 2,
            sourceRoutineExercise = SourceRef.Id(rowRoutineExercise.id),
            exercise = exercise("row", "Row"),
        )

        assertEquals(
            listOf("exercises-added-or-removed"),
            kinds(
                findRoutineStructureChanges(
                    routine(listOf(benchRoutineExercise, rowRoutineExercise)),
                    workout(listOf(newBenchWorkoutExercise, benchWorkoutExercise, rowWorkoutExercise)),
                ),
            ),
        )
    }

    // Additions: legacy rows with no origin key at all (SourceRef.Absent) use the occurrence-based path.

    @Test
    fun `extra - rows without origin keys compare structurally by occurrence`() {
        val legacy = workout(
            listOf(
                workout().exercises[0].copy(
                    sourceRoutineExercise = SourceRef.Absent,
                    sets = listOf(workout().exercises[0].sets[0].copy(sourceRoutineSet = SourceRef.Absent)),
                ),
            ),
        )
        assertEquals(emptyList(), findRoutineStructureChanges(routine(), legacy))
        val built = buildRoutineDraftFromWorkout(legacy, RoutineDraftTarget.ExistingRoutine(routine())).exercises[0]
        assertEquals("Keep this exercise note", built.notes)
        assertEquals(100.0, built.sets[0].targetWeight)
    }
}
