package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.core.db.SaveRoutineSetInput
import dev.bishnoi.forgelog.core.db.DatabaseConfig
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.sync.PhoneWorkoutStore
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.startWorkout
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Port of `ActiveWorkoutScreen.flows.test.tsx`: the screen against the real database. RN also
 * renders Home and the library next to it; those navigation cases live in
 * [ActiveWorkoutNavigationTest].
 */
@RunWith(RobolectricTestRunner::class)
class ActiveWorkoutScreenFlowsTest : ActiveWorkoutScreenTestBase() {
    @Test
    fun `shows a missing-workout state`() {
        show("missing-workout")

        rule.waitForText("Workout not found.")
    }

    @Test
    fun `navigates home when a watch update makes the workout terminal`() {
        val workout = fixtures.start("Finished on Watch")
        show(workout.id)
        rule.waitForText("Finished on Watch")

        fixtures.finish(workout.id)
        app.services.syncSignal.notifyApplied()

        rule.waitFor { backs == 1 }
    }

    @Test
    fun `stays on its workout and says so when the watch brings a newer one`() {
        val workout = fixtures.start("Push Day", nowMs = 1_000)
        show(workout.id)
        rule.waitForText("Push Day")

        onWorker { PhoneWorkoutStore(app.store).mergePeer(startWorkout("watch-w", 2_000, Writer.WATCH, "Leg Day")) }
        app.services.syncSignal.notifyApplied()

        rule.waitForText("Leg Day was also started on your watch")
        rule.byText("Push Day").assertExists()
        rule.waitUntilGone(hasText("Leg Day was also started on your watch"))
        app.services.syncSignal.notifyApplied()
        rule.waitForIdle()
        assertEquals("announced once", 0, rule.count(hasText("Leg Day was also started on your watch")))
        assertEquals(0, backs)

        fixtures.finish(workout.id)
        app.services.syncSignal.notifyApplied()

        rule.waitFor { backs == 1 }
    }

    @Test
    fun `does not announce a workout that was already open`() {
        val workout = fixtures.start("Push Day", nowMs = 1_000)
        onWorker { PhoneWorkoutStore(app.store).mergePeer(startWorkout("watch-w", 2_000, Writer.WATCH, "Leg Day")) }
        show(workout.id)
        rule.waitForText("Push Day")

        app.services.syncSignal.notifyApplied()
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()

        assertEquals(0, rule.count(hasText("Leg Day was also started on your watch")))
        assertEquals(0, backs)
    }

    @Test
    fun `does not pop a child screen when a watch update makes the workout terminal`() {
        val workout = fixtures.start("Finished while picking")
        show(workout.id)
        rule.waitForText("Finished while picking")
        // A pushed screen (library, detail) means this one is no longer in front.
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.waitForIdle()

        fixtures.finish(workout.id)
        app.services.syncSignal.notifyApplied()
        onWorker { kotlinx.coroutines.delay(300) }
        rule.waitForIdle()
        assertEquals(0, backs)

        // Coming back to it leaves for home.
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitFor { backs == 1 }
    }

    @Test
    fun `shows a load-error state`() {
        show("broken-workout", AppServices { error("workouts table is gone") })

        rule.waitForText("Could not load workout.")
    }

    @Test
    fun `ignores stale reload responses after a newer reload wins`() {
        val workout = fixtures.start("Reload Race")
        val bench = fixtures.exerciseId(fixtures.bench)

        // The next reload (coming back to the screen) gets its answer from an empty database, and
        // only after the newer reload has finished.
        val empty = openEmptyStore()
        val staleGate = CompletableDeferred<Unit>()
        val armed = AtomicBoolean(false)
        val calls = AtomicInteger()
        val gatedServices = AppServices {
            if (armed.compareAndSet(true, false)) {
                calls.incrementAndGet()
                staleGate.await()
                empty
            } else {
                app.store
            }
        }
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        restoration.setContent { Host(workout.id, gatedServices) }
        rule.waitForText("Reload Race")

        armed.set(true)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED) // starts the stale reload
        rule.waitFor { calls.get() == 1 }
        picked = bench // starts the newer one: adds the exercise and reloads

        rule.waitForText(fixtures.bench)
        staleGate.complete(Unit)
        rule.waitForIdle()
        onWorker { kotlinx.coroutines.delay(300) }
        rule.waitForIdle()

        assertTrue(!rule.textExists("Workout not found."))
        rule.byText(fixtures.bench).assertExists()
        empty.close()
    }

    private fun openEmptyStore(): MobileStore = onWorker {
        val dir = File.createTempFile("empty-store", "").apply { delete(); mkdirs(); deleteOnExit() }
        MobileStore.open(File(dir, "empty.db").path, DatabaseConfig())
    }

    @Test
    fun `completes PR sets`() {
        // A finished baseline (100 x 5), then an active workout beating it (110 x 5).
        val baseline = fixtures.start("Baseline Day")
        val baselineExercise = fixtures.addExercise(baseline.id, fixtures.bench)
        val baselineSet = fixtures.addSet(baselineExercise.id)
        fixtures.setValues(baselineSet.id, weight = 100.0, reps = 5)
        fixtures.complete(baselineSet.id)
        fixtures.finish(baseline.id)

        val (workoutId, setId) = fixtures.workoutWithSet("Active PR Day")
        fixtures.setValues(setId, weight = 110.0, reps = 5)
        show(workoutId)
        rule.waitForTag("workout-set-0-0-complete")

        rule.byTag("workout-set-0-0-complete").performClick()

        rule.waitForTag("personal-record-toast")
        rule.byText("3 new personal records").assertExists()
        // Not an alert: no dialog with an OK button.
        assertTrue(!rule.textExists("OK"))
        rule.waitFor { fixtures.detail(workoutId)!!.exercises[0].sets[0].completed }
        // The badge must survive the post-completion refresh, which reads active-workout records.
        rule.waitForText("PR")
    }

    @Test
    fun `renders fields from the workout exercise snapshot`() {
        val (workoutId, _) = fixtures.workoutWithSet("Tracking Switch")
        show(workoutId)

        rule.waitForDescription("Workout set 1 weight for ${fixtures.bench}")
        rule.byTag("workout-set-0-0-weight").assertExists()
        rule.byTag("workout-set-0-0-reps").assertExists()
        assertTrue(!rule.tagExists("workout-exercise-0-tracking-type"))
    }

    @Test
    fun `persists the visible numeric values when completing a focused set`() {
        val (workoutId, _) = fixtures.workoutWithSet("Decimal Input")
        show(workoutId)

        rule.waitForTag("workout-set-0-0-weight")
        val weight = rule.byTag("workout-set-0-0-weight")
        weight.performClick()
        weight.performTextReplacement("3")
        weight.performTextReplacement("3.")
        rule.waitForIdle()
        weight.assertTextEquals("3.")
        weight.performTextReplacement("3.5")

        val reps = rule.byTag("workout-set-0-0-reps")
        reps.performClick()
        reps.performTextReplacement("4")
        reps.performTextReplacement("4.5")
        rule.waitForIdle()
        reps.assertTextEquals("4")

        rule.byTag("workout-set-0-0-complete").performClick()

        rule.waitFor {
            fixtures.detail(workoutId)!!.exercises[0].sets[0].let { it.weight == 3.5 && it.reps == 4 && it.completed }
        }
    }

    @Test
    fun `removes an exercise through its options menu`() {
        val workout = fixtures.start("Remove Exercise")
        fixtures.addExercise(workout.id, fixtures.bench)
        show(workout.id)

        rule.waitForDescription("Exercise options ${fixtures.bench}")
        rule.byDescription("Exercise options ${fixtures.bench}").performClick()
        rule.waitForTag("workout-exercise-options-sheet")
        rule.byDescription("Remove ${fixtures.bench} from workout").performClick()

        rule.waitForText("Remove ${fixtures.bench} from this workout?")
        rule.byText("Remove").performClick()

        rule.waitUntilGone(androidx.compose.ui.test.hasText(fixtures.bench))
        assertEquals(emptyList<Any>(), fixtures.detail(workout.id)!!.exercises)
    }

    @Test
    fun `reorders exercises and persists the new workout order`() {
        val workout = fixtures.start("Reorder Exercises")
        fixtures.addExercise(workout.id, fixtures.bench)
        fixtures.addExercise(workout.id, fixtures.squat)
        show(workout.id)

        rule.waitForDescription("Move ${fixtures.squat} up")
        rule.byDescription("Move ${fixtures.squat} up").performClick()

        rule.waitFor { rule.exerciseNamesOnScreen() == listOf(fixtures.squat, fixtures.bench) }
        rule.waitFor { fixtures.detail(workout.id)!!.exercises.map { it.exercise.name } == listOf(fixtures.squat, fixtures.bench) }
    }

    @Test
    fun `finishes a workout`() {
        val (workoutId, setId) = fixtures.workoutWithSet("Finish Me")
        fixtures.setValues(setId, weight = 100.0, reps = 5)
        fixtures.complete(setId)
        show(workoutId)

        rule.waitForText("Finish")
        rule.byText("Finish").performClick()
        rule.waitForTag("finish-workout-sheet")
        rule.byTag("finish-without-routine").performClick()

        rule.waitFor { fixtures.detail(workoutId)?.endedAt != null }
        rule.waitFor { popsToTop == 1 }
    }

    @Test
    fun `finishes a freestyle workout and saves its structure as a routine`() {
        val (workoutId, setId) = fixtures.workoutWithSet("Workout")
        fixtures.setValues(setId, weight = 105.0, reps = 6)
        fixtures.complete(setId)
        show(workoutId)

        rule.waitForText("Finish")
        rule.byText("Finish").performClick()
        rule.waitForTag("finish-workout-sheet")
        rule.byTag("finish-routine-name").performTextInput("Bench Day")
        rule.waitFor {
            runCatching { rule.byTag("finish-save-routine").assertIsEnabled() }.isSuccess
        }
        rule.byTag("finish-save-routine").performClick()

        rule.waitFor { fixtures.detail(workoutId)?.endedAt != null }
        val routines = onWorker { app.store.routines.list() }
        assertEquals(1, routines.size)
        val detail = onWorker { app.store.routines.getDetail(routines[0].id) }!!
        assertEquals("Bench Day", detail.name)
        val exercise = detail.exercises.single()
        assertEquals(fixtures.exerciseId(fixtures.bench), exercise.exerciseId)
        assertNull(exercise.sets.single().targetWeight)
        assertNull(exercise.sets.single().targetReps)
    }

    @Test
    fun `offers to update a routine when workout structure changed`() {
        val bench = fixtures.exerciseId(fixtures.bench)
        val routine = onWorker {
            app.store.routines.saveDraft(
                SaveRoutineDraftInput(
                    name = "Push Day",
                    exercises = listOf(
                        SaveRoutineExerciseInput(
                            exerciseId = bench,
                            exerciseType = "weight_reps",
                            notes = null,
                            sets = listOf(SaveRoutineSetInput(SetType.NORMAL, 100.0, 5, null, null)),
                        ),
                    ),
                ),
            )
        }
        val workout = fixtures.start(routineId = routine.id)
        val exercise = fixtures.detail(workout.id)!!.exercises[0]
        fixtures.complete(exercise.sets[0].id)
        onWorker { app.store.runInTransaction { it.activeWorkouts.addSet(exercise.id, SetType.WARMUP) } }
        show(workout.id)

        rule.waitForText("Finish")
        rule.byText("Finish").performClick()
        rule.waitForText("Sets were added or removed")
        rule.byTag("finish-update-routine").performClick()

        rule.waitFor { fixtures.detail(workout.id)?.endedAt != null }
        val updated = onWorker { app.store.routines.getDetail(routine.id) }!!
        val sets = updated.exercises.single().sets
        assertEquals(listOf(SetType.NORMAL, SetType.WARMUP), sets.map { it.setType })
        assertEquals(100.0, sets[0].targetWeight)
        assertEquals(5, sets[0].targetReps)
        assertNull(sets[1].targetWeight)
        assertNull(sets[1].targetReps)
    }

    @Test
    fun `discards a workout`() {
        val (workoutId, _) = fixtures.workoutWithSet("Discard Me")
        show(workoutId)

        rule.waitForDescription("Discard workout")
        rule.byDescription("Discard workout").performClick()
        rule.waitForText("This workout will be permanently deleted.")
        rule.byText("Discard").performClick()

        rule.waitFor { fixtures.detail(workoutId) == null }
        rule.waitFor { popsToTop == 1 }
    }

    // Added beyond the RN suite: the "never lose a logged value" and rollback behaviour.

    @Test
    fun `a failed save rolls the field back, tells the user, and keeps the stored value`() {
        val (workoutId, setId) = fixtures.workoutWithSet("Rollback")
        fixtures.setValues(setId, weight = 50.0, reps = 5)
        val failNext = AtomicBoolean(false)
        show(workoutId, AppServices { if (failNext.compareAndSet(true, false)) error("disk full") else app.store })
        rule.waitForTag("workout-set-0-0-weight")
        rule.byTag("workout-set-0-0-weight").assertTextEquals("50")

        failNext.set(true)
        rule.byTag("workout-set-0-0-weight").performClick()
        rule.byTag("workout-set-0-0-weight").performTextReplacement("60")

        rule.waitForText("Save failed")
        rule.waitForText("Could not save field value.")
        rule.byText("OK").performClick()
        // The reload shows what is really stored.
        rule.waitFor { runCatching { rule.byTag("workout-set-0-0-weight").assertTextEquals("50") }.isSuccess }
        assertEquals(50.0, fixtures.detail(workoutId)!!.exercises[0].sets[0].weight)
    }

    @Test
    fun `completing a set without a logged value is refused`() {
        val (workoutId, _) = fixtures.workoutWithSet("Missing Values")
        show(workoutId)
        rule.waitForTag("workout-set-0-0-complete")

        rule.byTag("workout-set-0-0-complete").performClick()

        rule.waitForText("Missing values")
        rule.waitForText("Enter reps (or time) before marking this set complete.")
        assertEquals(false, fixtures.detail(workoutId)!!.exercises[0].sets[0].completed)
    }

    @Test
    fun `edits made just before completing and finishing are saved in order`() {
        val (workoutId, _) = fixtures.workoutWithSet("Rapid")
        show(workoutId)
        rule.waitForTag("workout-set-0-0-weight")

        // Hold the database: every edit below is queued behind this, so the order matters.
        val hold = DatabaseHold(app.store)

        rule.byTag("workout-set-0-0-reps").performClick()
        rule.byTag("workout-set-0-0-reps").performTextReplacement("5")
        rule.byTag("workout-set-0-0-weight").performClick()
        rule.byTag("workout-set-0-0-weight").performTextReplacement("80")
        rule.byTag("workout-set-0-0-complete").performClick()
        rule.byText("Finish").performClick()

        hold.release()

        // The finish plan was computed after the edits, and everything reached the database.
        rule.waitForTag("finish-workout-sheet")
        rule.byTag("finish-without-routine").performClick()
        rule.waitFor { fixtures.detail(workoutId)?.endedAt != null }
        val set = fixtures.detail(workoutId)!!.exercises[0].sets[0]
        assertEquals(80.0, set.weight)
        assertEquals(5, set.reps)
        assertTrue(set.completed)
    }

    @Test
    fun `a watch update arriving with edits still unsaved keeps every edit on screen`() {
        val workout = fixtures.start("Push Day")
        val exercise = fixtures.addExercise(workout.id, fixtures.bench)
        repeat(4) { fixtures.addSet(exercise.id) }
        // Saves run off the main thread; hold them, so the edits are on screen but none is stored.
        val saves = CompletableDeferred<Unit>()
        val holding = AtomicBoolean(false)
        val main = android.os.Looper.getMainLooper().thread
        val services = AppServices {
            if (holding.get() && Thread.currentThread() !== main) saves.await()
            app.store
        }
        show(workout.id, services)
        rule.waitForTag("workout-set-0-3-reps")
        holding.set(true)
        repeat(4) { rule.byTag("workout-set-0-$it-reps").performTextReplacement("${it + 5}") }
        services.syncSignal.notifyApplied()
        rule.waitForIdle()
        onWorker { kotlinx.coroutines.delay(300) } // time for a reload that does not wait for the saves
        rule.waitForIdle()
        saves.complete(Unit)

        rule.waitFor { fixtures.detail(workout.id)!!.exercises.single().sets.map { it.reps } == listOf(5, 6, 7, 8) }
        onWorker { kotlinx.coroutines.delay(300) } // let the reload finish
        rule.waitForIdle()
        repeat(4) { rule.byTag("workout-set-0-$it-reps").assertTextEquals("${it + 5}") }
    }
}
