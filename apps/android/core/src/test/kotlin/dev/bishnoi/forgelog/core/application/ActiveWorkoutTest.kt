package dev.bishnoi.forgelog.core.application

import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.core.db.SaveRoutineSetInput
import dev.bishnoi.forgelog.core.domain.RoutineStructureChangeKind
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.support.StoreRule
import dev.bishnoi.forgelog.core.sync.WorkoutMailboxSignal
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port of application/__tests__/activeWorkout.test.ts. */
class ActiveWorkoutTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store
    private val signal = WorkoutMailboxSignal()
    private val useCases by lazy { ActiveWorkoutUseCases(store, signal) }

    @Before
    fun insertExercise() = runBlocking {
        rule.db.run(
            """INSERT INTO exercises (id, name, muscle_group, equipment, exercise_type, is_custom)
               VALUES ('ex1', 'Squat', 'legs', 'barbell', 'weight_reps', 1)""",
        )
    }

    private fun values(weight: Double? = null, reps: Int? = null, rpe: Double? = null) = LoggedSetValueUpdate(
        weight = if (weight != null) Opt.Of(weight) else Opt.Unset,
        reps = if (reps != null) Opt.Of(reps) else Opt.Unset,
        rpe = if (rpe != null) Opt.Of(rpe) else Opt.Unset,
    )

    private class Started(val workoutId: String, val exerciseId: String, val setId: String)

    private suspend fun startWeightedWorkout(): Started {
        val workout = useCases.startOrResumeWorkout().workout
        val exercise = useCases.addExerciseToWorkout(workout.id, "ex1")
        val set = useCases.addSetToWorkout(exercise.id)
        return Started(workout.id, exercise.id, set.id)
    }

    private suspend fun finishBaseline(weight: Double = 100.0, reps: Int = 5) {
        val s = startWeightedWorkout()
        useCases.updateSetAndRecomputeRecords(s.setId, "ex1", values(weight, reps))
        useCases.completeSet(s.setId, "ex1")
        useCases.finishWorkoutWithRoutineAction(s.workoutId, WorkoutFinishAction.FinishOnly)
    }

    private suspend fun workoutCount() = rule.db.first("SELECT COUNT(*) FROM workouts") { it.int(0) }

    private fun routineInput(name: String, notes: String?, exerciseNotes: String?, sets: List<SaveRoutineSetInput>) = SaveRoutineDraftInput(
        name = name,
        notes = notes,
        exercises = listOf(SaveRoutineExerciseInput(exerciseId = "ex1", exerciseType = "weight_reps", notes = exerciseNotes, sets = sets)),
    )

    private val hundredByFive = SaveRoutineSetInput(SetType.NORMAL, 100.0, 5, null, null)

    @Test
    fun `stale set and exercise callbacks are harmless after the active workout is gone`() = runBlocking {
        assertEquals(CompleteSetResult(emptyList(), emptyList()), useCases.completeSet("missing-set", "ex1"))
        useCases.uncompleteSet("missing-set", "ex1")
        assertEquals(emptyList<Any>(), useCases.updateSetAndRecomputeRecords("missing-set", "ex1", values(weight = 100.0)))
        useCases.deleteSet("missing-set", "ex1")
        useCases.deleteExerciseFromWorkout("missing-exercise", "ex1")
    }

    @Test
    fun `a default freestyle workout has an empty suggested finish name`() = runBlocking {
        val workout = useCases.startOrResumeWorkout().workout
        assertEquals(WorkoutFinishPlan.Freestyle(""), useCases.getWorkoutFinishPlan(workout.id))
    }

    @Test
    fun `a named freestyle workout suggests its current name at finish`() = runBlocking {
        val workout = useCases.startOrResumeWorkout().workout
        store.runInTransaction { it.workoutReplicas.updateName(workout.id, "Evening session") }
        assertEquals(WorkoutFinishPlan.Freestyle("Evening session"), useCases.getWorkoutFinishPlan(workout.id))
    }

    @Test
    fun `active completion stays out of normalized PR tables until finish`() = runBlocking {
        val s = startWeightedWorkout()
        useCases.updateSetAndRecomputeRecords(s.setId, "ex1", values(100.0, 5))
        useCases.completeSet(s.setId, "ex1")

        assertEquals(emptyList(), store.records.getForExercise("ex1"))
        assertEquals(0, workoutCount())

        useCases.finishWorkoutWithRoutineAction(s.workoutId, WorkoutFinishAction.FinishOnly)

        assertTrue(store.records.getForExercise("ex1").any { it.recordType == RecordType.MAX_WEIGHT && it.value == 100.0 })
        assertEquals(1, workoutCount())
    }

    @Test
    fun `active PR feedback derives from finished baseline and alerts each type once`() = runBlocking {
        finishBaseline()
        val s = startWeightedWorkout()
        useCases.updateSetAndRecomputeRecords(s.setId, "ex1", values(110.0, 5))

        val first = useCases.completeSet(s.setId, "ex1")

        assertTrue(first.recordEvents.map { it.recordType }.containsAll(listOf(RecordType.MAX_WEIGHT, RecordType.MAX_VOLUME)))
        assertTrue(useCases.getActiveWorkoutRecordEvents(s.workoutId).any { it.workoutExerciseId == s.exerciseId && it.loggedSetId == s.setId })

        useCases.uncompleteSet(s.setId, "ex1")
        assertEquals(emptyList(), useCases.getActiveWorkoutRecordEvents(s.workoutId))
        val second = useCases.addSetToWorkout(s.exerciseId)
        useCases.updateSetAndRecomputeRecords(second.id, "ex1", values(120.0, 5))
        assertEquals(emptyList(), useCases.completeSet(second.id, "ex1").recordEvents)
    }

    @Test
    fun `active edits and deletes update the replica without touching history`() = runBlocking {
        finishBaseline()
        val s = startWeightedWorkout()
        useCases.updateSetAndRecomputeRecords(s.setId, "ex1", values(130.0, 3))
        useCases.completeSet(s.setId, "ex1")
        useCases.deleteSet(s.setId, "ex1")

        assertEquals(emptyList(), assertNotNull(store.workouts.getDetail(s.workoutId)).exercises[0].sets)
        assertEquals(100.0, store.records.getForExercise("ex1").first { it.recordType == RecordType.MAX_WEIGHT }.value)
        val json = rule.db.first("SELECT replica_json FROM workout_replica_state WHERE workout_id = ?", s.workoutId) { it.text(0) }!!
        assertTrue(json.contains("\"id\":\"${s.setId}\",\"version\""))
        assertTrue(json.contains("\"deleted\":true"))
    }

    @Test
    fun `discard creates a terminal fence and rejects a non-current workout`() = runBlocking {
        val s = startWeightedWorkout()

        useCases.discardWorkout(s.workoutId)
        assertEquals("Active workout not found", assertFailsWith<IllegalStateException> { useCases.discardWorkout("missing-workout") }.message)

        assertNull(store.workouts.getActive())
        assertEquals("discarded", rule.db.first("SELECT state_kind FROM workout_replica_state WHERE workout_id = ?", s.workoutId) { it.text(0) })
    }

    @Test
    fun `startOrResumeWorkout returns the canonical active workout without normalized rows`() = runBlocking {
        val first = useCases.startOrResumeWorkout()
        val second = useCases.startOrResumeWorkout()

        assertEquals(StartOrResumeResult(first.workout, resumed = true), second)
        assertEquals(0, workoutCount())
    }

    @Test
    fun `routine target edits do not change structure but added sets do`() = runBlocking {
        val routine = store.routines.saveDraft(routineInput("Strength", "Routine note", "Exercise note", listOf(hundredByFive)))
        val workout = useCases.startOrResumeWorkout(routine.id).workout
        val exercise = assertNotNull(store.workouts.getDetail(workout.id)).exercises[0]
        val set = exercise.sets[0]
        useCases.updateSetAndRecomputeRecords(set.id, "ex1", values(130.0, 3, 9.0))

        assertEquals(WorkoutFinishPlan.RoutineUnchanged("Strength"), useCases.getWorkoutFinishPlan(workout.id))

        useCases.addSetToWorkout(exercise.id)
        val plan = assertIs<WorkoutFinishPlan.RoutineChanged>(useCases.getWorkoutFinishPlan(workout.id))
        assertEquals("Strength", plan.routineName)
        assertEquals(1, plan.changes.size)
        assertEquals(RoutineStructureChangeKind.SETS_ADDED_OR_REMOVED, plan.changes[0].kind)
    }

    @Test
    fun `a workout falls back to freestyle finishing when its source routine was deleted`() = runBlocking {
        val routine = store.routines.saveDraft(routineInput("Temporary Routine", null, null, emptyList()))
        val workout = useCases.startOrResumeWorkout(routine.id).workout
        store.routines.remove(routine.id)

        assertEquals(WorkoutFinishPlan.Freestyle("Temporary Routine"), useCases.getWorkoutFinishPlan(workout.id))
    }

    @Test
    fun `finishing freestyle can create a structure-only routine`() = runBlocking {
        val s = startWeightedWorkout()
        useCases.updateSetAndRecomputeRecords(s.setId, "ex1", values(120.0, 8))
        useCases.completeSet(s.setId, "ex1")

        val routineId = assertNotNull(useCases.finishWorkoutWithRoutineAction(s.workoutId, WorkoutFinishAction.CreateRoutine("Tuesday Strength")))

        val detail = assertNotNull(store.workouts.getDetail(s.workoutId))
        assertNull(detail.routineId)
        assertNotNull(detail.endedAt)
        val routine = assertNotNull(store.routines.getDetail(routineId))
        assertEquals("Tuesday Strength", routine.name)
        val exercise = routine.exercises.single()
        assertEquals("ex1", exercise.exerciseId)
        val target = exercise.sets.single()
        assertNull(target.targetWeight)
        assertNull(target.targetReps)
    }

    @Test
    fun `finishing with a routine update changes structure and preserves targets`() = runBlocking {
        val routine = store.routines.saveDraft(routineInput("Strength", "Keep routine note", "Keep exercise note", listOf(hundredByFive)))
        val workout = useCases.startOrResumeWorkout(routine.id).workout
        val exercise = assertNotNull(store.workouts.getDetail(workout.id)).exercises[0]
        useCases.addSetToWorkout(exercise.id)

        useCases.finishWorkoutWithRoutineAction(workout.id, WorkoutFinishAction.UpdateRoutine)

        val updated = assertNotNull(store.routines.getDetail(routine.id))
        assertEquals("Keep routine note", updated.notes)
        val e = updated.exercises.single()
        assertEquals("Keep exercise note", e.notes)
        assertEquals(listOf(100.0 to 5, null to null), e.sets.map { it.targetWeight to it.targetReps })
    }

    @Test
    fun `application transaction exposes canonical replica operations`() = runBlocking {
        assertNull(store.runInTransaction { it.workoutReplicas.getActive() })
    }
}
