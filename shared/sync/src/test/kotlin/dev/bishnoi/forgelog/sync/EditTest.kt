package dev.bishnoi.forgelog.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EditTest {
    private val base = sampleWorkout(exercises = 2, sets = 2, startedAtMs = 1_000, writer = WATCH)

    @Test
    fun nextStampOutranksEverythingEvenWithAWrongClock() {
        assertEquals(Stamp(5_000, PHONE), base.nextStamp(5_000, PHONE))
        assertEquals(Stamp(1_001, PHONE), base.nextStamp(10, PHONE)) // clock behind
        val ahead = base.finish(9_000_000, WATCH)
        assertEquals(Stamp(9_000_001, PHONE), ahead.nextStamp(1, PHONE))
    }

    @Test
    fun startingAWorkoutStampsEverythingAtTheStart() {
        assertTrue(base.isActive)
        assertEquals(1_000, base.revision(WATCH))
        assertNull(base.revision(PHONE))
        assertEquals(listOf(0, 1), base.liveExercises().map { it.position.value })
        assertEquals(setOf(Stamp(1_000, WATCH)), base.allStamps().toSet())
    }

    @Test
    fun onlyChangedValuesGetTheNewStamp() {
        val edited = base.updateSetValues(2_000, PHONE, "e0s0", SetValuesPatch(weight = Patch.To(70.0), reps = Patch.To(5)))
        val set = edited.liveSet("e0s0")
        assertEquals(Stamped(70.0, Stamp(2_000, PHONE)), set.weight)
        assertEquals(Stamp(1_000, WATCH), set.reps.stamp) // reps was already 5
        assertSame(base, base.updateSetValues(3_000, PHONE, "e0s0", SetValuesPatch(reps = Patch.To(5))))
        assertSame(base, base.updateSetValues(3_000, PHONE, "e0s0", SetValuesPatch()))
        val cleared = edited.updateSetValues(3_000, PHONE, "e0s0", SetValuesPatch(weight = Patch.To(null)))
        assertNull(cleared.liveSet("e0s0").weight.value)
    }

    @Test
    fun completionSetsAndClearsTheTime() {
        val done = base.setSetCompleted(2_000, PHONE, "e0s0", true)
        assertEquals(Completion(true, 2_000), done.liveSet("e0s0").completion.value)
        assertSame(done, done.setSetCompleted(2_500, PHONE, "e0s0", true))
        val undone = done.setSetCompleted(2_500, WATCH, "e0s0", false)
        assertEquals(Completion(false, null), undone.liveSet("e0s0").completion.value)
        // With a clock behind the record, the completion time follows the stamp.
        assertEquals(2_001, done.setSetCompleted(5, WATCH, "e0s1", true).liveSet("e0s1").completion.value.completedAtMs)
    }

    @Test
    fun setTypeAddAndDelete() {
        val typed = base.setSetType(2_000, PHONE, "e0s0", "warmup")
        assertEquals("warmup", typed.liveSet("e0s0").setType.value)
        assertSame(typed, typed.setSetType(2_100, PHONE, "e0s0", "warmup"))
        val added = typed.addSet(2_200, PHONE, "e0", NewSet("new"))
        assertEquals(2, added.liveSet("new").position.value)
        val deleted = added.deleteSet(2_300, WATCH, "new")
        assertEquals(SetEntry.Deleted("new", Stamp(2_300, WATCH)), deleted.set("new"))
        assertFailsWith<IllegalArgumentException> { deleted.setSetCompleted(2_400, WATCH, "new", true) }
        assertFailsWith<IllegalArgumentException> { deleted.addSet(2_400, WATCH, "e0", NewSet("new")) } // ids stay unique
    }

    @Test
    fun addingAndDeletingExercises() {
        val added = base.addExercise(2_000, PHONE, NewExercise("e9", "ex9", "Curl", "weight_reps", sets = listOf(NewSet("e9s0"))))
        assertEquals(2, added.liveExercises().first { it.id == "e9" }.position.value)
        assertFailsWith<IllegalArgumentException> { added.addExercise(2_100, PHONE, NewExercise("e9", "ex9", "Curl", "weight_reps")) }
        assertFailsWith<IllegalArgumentException> {
            added.addExercise(2_100, PHONE, NewExercise("e10", "ex9", "Curl", "weight_reps", sets = listOf(NewSet("e9s0"))))
        }
        val deleted = added.deleteExercise(2_200, WATCH, "e9")
        assertIs<ExerciseEntry.Deleted>(deleted.exercises.first { it.id == "e9" })
        assertEquals(listOf("e0", "e1"), deleted.materialize().exercises.map { it.id })
        assertFailsWith<IllegalArgumentException> { deleted.deleteExercise(2_300, WATCH, "e9") }
    }

    @Test
    fun reorderStampsOnlyTheChangedPositions() {
        val three = base.addExercise(1_500, WATCH, NewExercise("e2", "ex2", "X", "weight_reps"))
        val moved = three.reorderExercises(2_000, PHONE, listOf("e1", "e0", "e2"))
        fun stampOf(id: String) = moved.liveExercises().first { it.id == id }.position.stamp
        assertEquals(Stamp(2_000, PHONE), stampOf("e0"))
        assertEquals(Stamp(2_000, PHONE), stampOf("e1"))
        assertEquals(Stamp(1_500, WATCH), stampOf("e2"))
        assertEquals(listOf("e1", "e0", "e2"), moved.materialize().exercises.map { it.id })
        assertSame(moved, moved.reorderExercises(3_000, PHONE, listOf("e1", "e0", "e2")))
        assertFailsWith<IllegalArgumentException> { moved.reorderExercises(3_000, PHONE, listOf("e1", "e0")) }
        assertEquals(listOf("e0", "e1", "e2"), moved.moveExercise(3_000, PHONE, "e0", -1).materialize().exercises.map { it.id })
        assertSame(moved, moved.moveExercise(3_000, PHONE, "e1", -1))
    }

    @Test
    fun renameFinishAndDiscard() {
        assertEquals("Legs", base.rename(2_000, PHONE, "Legs").fields.name.value)
        assertSame(base, base.rename(2_000, PHONE, "Push"))
        val finished = base.setSetCompleted(1_800, PHONE, "e0s0", true).finish(1_500, WATCH) // clock is behind
        assertEquals(Lifecycle.Finished(1_801), finished.lifecycle.value)
        assertEquals(1_801, finished.materialize().savedEndedAtMs)
        assertIs<Lifecycle.Discarded>(base.discard(2_000, PHONE).lifecycle.value)
    }

    @Test
    fun closedRecordsAndUnknownIdsRefuseEdits() {
        val finished = base.finish(2_000, WATCH)
        val discarded = base.discard(2_000, WATCH)
        for (closed in listOf(finished, discarded)) {
            assertFailsWith<IllegalArgumentException> { closed.rename(3_000, PHONE, "x") }
            assertFailsWith<IllegalArgumentException> { closed.setSetCompleted(3_000, PHONE, "e0s0", true) }
            assertFailsWith<IllegalArgumentException> { closed.finish(3_000, PHONE) }
            assertFailsWith<IllegalArgumentException> { closed.addExercise(3_000, PHONE, NewExercise("x", "x", "x", "x")) }
        }
        assertFailsWith<IllegalArgumentException> { base.setSetCompleted(3_000, PHONE, "nope", true) }
        assertFailsWith<IllegalArgumentException> { base.addSet(3_000, PHONE, "nope", NewSet("n")) }
        assertFailsWith<IllegalArgumentException> { base.deleteSet(3_000, PHONE, "nope") }
        assertFailsWith<IllegalArgumentException> { base.moveExercise(3_000, PHONE, "nope", 1) }
    }

    @Test
    fun revisionIsTheHighestMsPerWriter() {
        val edited = base.setSetCompleted(2_000, PHONE, "e0s0", true).rename(1_500, WATCH, "x")
        assertEquals(2_000, edited.revision(PHONE))
        assertEquals(2_001, edited.revision(WATCH))
        val tombstoned = edited.deleteSet(5_000, PHONE, "e0s1")
        assertEquals(5_000, tombstoned.revision(PHONE)) // tombstones count
    }

    @Test
    fun materializeOrdersByPositionThenIdAndSkipsDeleted() {
        val record = base.addExercise(1_100, WATCH, NewExercise("a", "exa", "A", "weight_reps", position = 0))
            .addSet(1_200, WATCH, "e0", NewSet("e0s9", position = 0))
            .deleteSet(1_300, WATCH, "e0s1")
        val view = record.materialize()
        assertEquals(listOf("a", "e0", "e1"), view.exercises.map { it.id }) // a and e0 share position 0
        assertEquals(listOf("e0s0", "e0s9"), view.exercises[1].sets.map { it.id })
        assertNull(view.savedEndedAtMs)
    }
}
