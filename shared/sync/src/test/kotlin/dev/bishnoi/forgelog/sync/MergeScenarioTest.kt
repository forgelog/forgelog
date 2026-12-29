package dev.bishnoi.forgelog.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MergeScenarioTest {
    private val base = sampleWorkout(exercises = 1, sets = 3, writer = WATCH)

    private fun both(a: WorkoutRecord, b: WorkoutRecord): WorkoutRecord {
        val ab = merge(a, b)
        assertEquals(ab, merge(b, a))
        return ab
    }

    @Test
    fun phoneCompletesTwoSetsWhileWatchFinishesUnseen() {
        val phone = base.setSetCompleted(1_500, PHONE, "e0s0", true).setSetCompleted(1_600, PHONE, "e0s1", true)
        val watch = base.finish(2_000, WATCH)
        val merged = both(phone, watch)
        assertIs<Lifecycle.Finished>(merged.lifecycle.value)
        assertTrue(merged.completed("e0s0") && merged.completed("e0s1"))
        assertEquals(false, merged.completed("e0s2"))
        // The saved end time is the later of the finish and the last completed set.
        assertEquals(2_000, merged.materialize().savedEndedAtMs)
        val lateSets = both(base.setSetCompleted(2_500, PHONE, "e0s0", true), watch)
        assertEquals(2_500, lateSets.materialize().savedEndedAtMs)
    }

    @Test
    fun twoDifferentActiveWorkoutsAreIndependent() {
        val one = sampleWorkout(id = "w1", startedAtMs = 1_000)
        val two = sampleWorkout(id = "w2", startedAtMs = 2_000)
        assertFailsWith<IllegalArgumentException> { merge(one, two) }
        val finishedOne = one.finish(3_000, PHONE)
        assertTrue(two.isActive)
        assertEquals(two, both(two, two))
        assertIs<Lifecycle.Finished>(finishedOne.lifecycle.value)
    }

    @Test
    fun weightOnOneDeviceAndCompletionOnTheOtherBothSurvive() {
        val phone = base.updateSetValues(1_500, PHONE, "e0s0", SetValuesPatch(weight = Patch.To(82.5)))
        val watch = base.setSetCompleted(1_700, WATCH, "e0s0", true)
        val set = both(phone, watch).liveSet("e0s0")
        assertEquals(82.5, set.weight.value)
        assertEquals(Completion(true, 1_700), set.completion.value)
    }

    @Test
    fun editAfterADeletionAndABackwardsClockJumpStillOutranksWhatWasAcknowledged() {
        val phone = base.setSetCompleted(5_000, PHONE, "e0s0", true)
        val acknowledged = phone.revision(PHONE)!!
        val merged = both(phone, base.deleteExercise(2_000, WATCH, "e0"))
        val renamed = merged.rename(3_000, PHONE, "After the clock went back")
        assertTrue(renamed.revision(PHONE)!! > acknowledged)
        assertTrue(roundTrip(merged).rename(3_000, PHONE, "After a restart").revision(PHONE)!! > acknowledged)
    }

    @Test
    fun deleteBeatsALaterEdit() {
        val phone = base.deleteSet(1_500, PHONE, "e0s1")
        val watch = base.updateSetValues(1_900, WATCH, "e0s1", SetValuesPatch(reps = Patch.To(12)))
        assertEquals(SetEntry.Deleted("e0s1", Stamp(1_500, PHONE)), both(phone, watch).set("e0s1"))
        val exerciseGone = both(base.deleteExercise(1_500, PHONE, "e0"), base.setSetCompleted(1_900, WATCH, "e0s0", true))
        assertIs<ExerciseEntry.Deleted>(exerciseGone.exercises.single())
        // Deletion is permanent: merging an old live copy back changes nothing.
        assertEquals(exerciseGone, merge(exerciseGone, base))
    }

    @Test
    fun finishedBeatsDiscardedEvenWhenDiscardIsLater() {
        val finished = base.finish(2_000, WATCH)
        val discarded = base.discard(2_500, PHONE)
        assertIs<Lifecycle.Finished>(both(finished, discarded).lifecycle.value)
        assertIs<Lifecycle.Discarded>(both(base, discarded).lifecycle.value)
    }

    @Test
    fun finishedOnBothTakesTheLaterFinishAndKeepsEverySet() {
        val phone = base.setSetCompleted(2_400, PHONE, "e0s0", true).finish(3_000, PHONE)
        val watch = base.setSetCompleted(2_300, WATCH, "e0s1", true).finish(2_500, WATCH)
        val merged = both(phone, watch)
        assertEquals(Lifecycle.Finished(3_000), merged.lifecycle.value)
        assertTrue(merged.completed("e0s0") && merged.completed("e0s1"))
    }

    @Test
    fun equalStampsResolveByEncodedValueInBothOrders() {
        val a = base.updateSetValues(1_500, PHONE, "e0s0", SetValuesPatch(weight = Patch.To(80.0)))
        val b = base.updateSetValues(1_500, PHONE, "e0s0", SetValuesPatch(weight = Patch.To(82.5)))
        assertEquals(Stamp(1_500, PHONE), a.liveSet("e0s0").weight.stamp)
        assertEquals(82.5, both(a, b).liveSet("e0s0").weight.value)
    }

    @Test
    fun aSetIdUnderTwoExercisesStaysUnderTheLowestExerciseId() {
        // A malformed peer put "dup" under both exercises, with different values.
        val a = sampleWorkout(exercises = 2, sets = 0).addSet(1_500, PHONE, "e0", NewSet("dup", weight = 10.0))
        val b = sampleWorkout(exercises = 2, sets = 0).addSet(1_600, WATCH, "e1", NewSet("dup", weight = 20.0))
        val merged = both(a, b)
        assertEquals(listOf("dup"), merged.liveSets().map { it.id })
        assertEquals(listOf("dup"), merged.liveExercises().first { it.id == "e0" }.sets.map { it.id })
        assertEquals(emptyList(), merged.liveExercises().first { it.id == "e1" }.sets)
        assertEquals(20.0, merged.liveSet("dup").weight.value) // the later edit wins
        assertEquals(merged, merge(merged, merged))
        assertEquals(merged, decodeOk(encodeWorkout(merged)))
    }

    @Test
    fun differingStartTimeKeepsTheLowerOne() {
        val a = base
        val b = base.copy(startedAtMs = 900)
        assertEquals(900, both(a, b).startedAtMs)
    }

    @Test
    fun mergingDifferentWorkoutsThrows() {
        assertFailsWith<IllegalArgumentException> { merge(base, base.copy(workoutId = "other")) }
    }
}
