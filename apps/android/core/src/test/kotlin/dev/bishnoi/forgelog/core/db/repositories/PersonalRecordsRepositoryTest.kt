package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.MeasurementValueInput
import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.PersonalRecordState
import dev.bishnoi.forgelog.core.db.RecordMeasurementsInput
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Port of db/repositories/__tests__/personalRecords.test.ts. */
class PersonalRecordsRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store
    private val workouts get() = store.primitives.workouts
    private val records get() = store.primitives.records

    private suspend fun setCompletedAt(setId: String, completedAt: String) =
        rule.db.run("UPDATE logged_sets SET completed_at = ? WHERE id = ?", completedAt, setId)

    private suspend fun clearCompletedAt(setId: String) =
        rule.db.run("UPDATE logged_sets SET completed_at = NULL WHERE id = ?", setId)

    private suspend fun setWorkoutStartedAt(workoutId: String, startedAt: String) =
        rule.db.run("UPDATE workouts SET started_at = ? WHERE id = ?", startedAt, workoutId)

    private suspend fun logSet(setId: String, weight: Double, reps: Int) {
        workouts.updateSetValues(setId, LoggedSetValueUpdate(weight = Opt.Of(weight), reps = Opt.Of(reps)))
        workouts.setSetCompletion(setId, true)
    }

    private fun List<PersonalRecord>.has(type: RecordType, value: Double, setId: String) =
        any { it.recordType == type && it.value == value && it.loggedSetId == setId }

    /** Shared setup of three tests: a baseline workout and an improving one. */
    private class TwoWorkouts(val benchId: String, val firstSetId: String, val topId: String, val rampId: String?)

    private suspend fun baselineAndImprove(withRamp: Boolean): TwoWorkouts {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val firstWorkout = workouts.start(name = "Baseline")
        val firstExercise = workouts.addExercise(firstWorkout.id, bench.id)
        val firstSet = workouts.addSet(firstExercise.id)
        logSet(firstSet.id, 100.0, 5)
        workouts.finish(firstWorkout.id)
        setWorkoutStartedAt(firstWorkout.id, "2026-07-01T10:00:00.000Z")
        setCompletedAt(firstSet.id, "2026-07-01T10:05:00.000Z")

        val secondWorkout = workouts.start(name = "Improve")
        val secondExercise = workouts.addExercise(secondWorkout.id, bench.id)
        val ramp = if (withRamp) workouts.addSet(secondExercise.id) else null
        val top = workouts.addSet(secondExercise.id)
        if (ramp != null) logSet(ramp.id, 105.0, 3)
        logSet(top.id, 110.0, 5)
        workouts.finish(secondWorkout.id)
        setWorkoutStartedAt(secondWorkout.id, "2026-07-08T10:00:00.000Z")
        if (ramp != null) setCompletedAt(ramp.id, "2026-07-08T10:05:00.000Z")
        setCompletedAt(top.id, if (withRamp) "2026-07-08T10:08:00.000Z" else "2026-07-08T10:05:00.000Z")
        return TwoWorkouts(bench.id, firstSet.id, top.id, ramp?.id)
    }

    @Test
    fun `bodyweight exercise calculations use the workout bodyweight snapshot`() = runBlocking {
        store.profile.completeOnboarding(OnboardingProfile("Jordan", 80.0))
        val pullUps = rule.seededExercise("Weighted Pull Ups")
        val workout = workouts.start(name = "Weighted pull-ups")
        val workoutExercise = workouts.addExercise(workout.id, pullUps.id)
        val set = workouts.addSet(workoutExercise.id)

        assertEquals(80.0, workout.bodyweightKg)

        logSet(set.id, 10.0, 5)
        workouts.finish(workout.id)
        store.measurements.record(RecordMeasurementsInput("2026-07-17", listOf(MeasurementValueInput("bodyweight", 100.0))))

        val result = records.replaceCurrentForExercise(pullUps.id)

        assertTrue(result.any { it.recordType == RecordType.MAX_VOLUME && it.value == 450.0 })
    }

    @Test
    fun `replacement uses completed sets and earliest timing tie-breaks`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = workouts.start(name = "PR session")
        val workoutExercise = workouts.addExercise(workout.id, bench.id)
        val laterTie = workouts.addSet(workoutExercise.id)
        val earlierTie = workouts.addSet(workoutExercise.id)
        val ignoredIncomplete = workouts.addSet(workoutExercise.id)

        logSet(laterTie.id, 100.0, 5)
        logSet(earlierTie.id, 100.0, 5)
        workouts.updateSetValues(ignoredIncomplete.id, LoggedSetValueUpdate(weight = Opt.Of(200.0), reps = Opt.Of(1)))
        workouts.finish(workout.id)
        setCompletedAt(laterTie.id, "2026-07-11T10:00:00.000Z")
        setCompletedAt(earlierTie.id, "2026-07-11T09:00:00.000Z")

        val result = records.replaceCurrentForExercise(bench.id)

        assertEquals(3, result.size)
        assertTrue(result.all { it.loggedSetId == earlierTie.id })
        val stored = records.getForExercise(bench.id)
        assertTrue(stored.has(RecordType.MAX_WEIGHT, 100.0, earlierTie.id))
        assertTrue(stored.has(RecordType.MAX_VOLUME, 500.0, earlierTie.id))
    }

    @Test
    fun `replacement keeps completed sets eligible when completed_at is missing`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        val workout = workouts.start(name = "Imported history")
        val workoutExercise = workouts.addExercise(workout.id, bench.id)
        val legacyCompleted = workouts.addSet(workoutExercise.id)

        logSet(legacyCompleted.id, 100.0, 5)
        workouts.finish(workout.id)
        clearCompletedAt(legacyCompleted.id)

        val result = records.replaceCurrentForExercise(bench.id)

        assertTrue(result.has(RecordType.MAX_WEIGHT, 100.0, legacyCompleted.id))
        assertTrue(result.has(RecordType.MAX_VOLUME, 500.0, legacyCompleted.id))
    }

    @Test
    fun `record state baselines first occurrence and writes later historical events`() = runBlocking {
        val s = baselineAndImprove(withRamp = true)

        val state = records.replaceForExercise(s.benchId)

        assertTrue(state.currentRecords.has(RecordType.MAX_WEIGHT, 110.0, s.topId))
        assertTrue(state.currentRecords.has(RecordType.MAX_VOLUME, 550.0, s.topId))
        assertTrue(state.events.any { it.recordType == RecordType.MAX_WEIGHT && it.value == 110.0 && it.loggedSetId == s.topId })
        assertTrue(state.events.any { it.recordType == RecordType.MAX_VOLUME && it.value == 550.0 && it.loggedSetId == s.topId })
        assertTrue(state.events.none { it.loggedSetId == s.firstSetId })
        assertTrue(state.events.none { it.loggedSetId == s.rampId })
        assertEquals(state.events.size, records.getEventsForExercise(s.benchId).size)
    }

    @Test
    fun `personal record backfill rebuilds current records and historical events`() = runBlocking {
        val s = baselineAndImprove(withRamp = false)
        rule.db.run("DELETE FROM personal_records WHERE exercise_id = ?", s.benchId)
        rule.db.run("DELETE FROM personal_record_events WHERE exercise_id = ?", s.benchId)

        PersonalRecordState.backfillPersonalRecordState(rule.db)

        val current = records.getForExercise(s.benchId)
        assertTrue(current.has(RecordType.MAX_WEIGHT, 110.0, s.topId))
        assertTrue(current.has(RecordType.MAX_VOLUME, 550.0, s.topId))
        val events = records.getEventsForExercise(s.benchId)
        assertTrue(events.any { it.recordType == RecordType.MAX_WEIGHT && it.value == 110.0 && it.loggedSetId == s.topId })
        assertTrue(events.any { it.recordType == RecordType.MAX_VOLUME && it.value == 550.0 && it.loggedSetId == s.topId })
    }

    @Test
    fun `record state removes or moves events after completed set edits`() = runBlocking {
        val s = baselineAndImprove(withRamp = false)

        records.replaceForExercise(s.benchId)
        assertTrue(records.getEventsForExercise(s.benchId).any { it.loggedSetId == s.topId })

        workouts.updateSetValues(s.topId, LoggedSetValueUpdate(weight = Opt.Of(90.0), reps = Opt.Of(5)))
        records.replaceForExercise(s.benchId)

        assertEquals(emptyList(), records.getEventsForExercise(s.benchId))
        assertTrue(records.getForExercise(s.benchId).has(RecordType.MAX_WEIGHT, 100.0, s.firstSetId))
    }
}
