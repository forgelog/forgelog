package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import dev.bishnoi.forgelog.core.sync.PhoneWorkoutStore
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.sync.NewExercise
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.discard
import dev.bishnoi.forgelog.sync.setSetCompleted
import dev.bishnoi.forgelog.sync.startWorkout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class HomeScreenFlowsTest {
    @get:Rule
    val db = AppServicesRule()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun showHome(services: AppServices = db.services) {
        rule.setContent { RoutineScreensTestHost(services, realHome = true) }
    }

    private fun pressSystemBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        ShadowLooper.idleMainLooper()
        rule.waitForIdle()
    }

    @Test
    fun `shows empty routines`() {
        showHome()

        rule.waitForText("No saved routines yet. Create one above.")
    }

    @Test
    fun `shows a load-error state when routines fail to load`() {
        showHome(AppServices { throw IllegalStateException("routines table is gone") })

        rule.waitForText("Could not load routines.")
    }

    @Test
    fun `starts an empty workout`() {
        showHome()

        rule.waitForDescription("Start Empty Workout")
        rule.byLabel("Start Empty Workout").performClick()

        rule.waitForText("Active workout stand-in:", substring = true)
    }

    @Test
    fun `refreshes the visible home screen when a watch update changes the active workout`() {
        showHome()
        rule.waitForDescription("Start Empty Workout")

        runBlocking { db.services.activeWorkout().startOrResumeWorkout() }
        rule.runOnUiThread { db.services.syncSignal.notifyApplied() }

        rule.waitForDescription("Resume Workout")
    }

    @Test
    fun `keeps visible home content while a sync refresh is pending`() {
        val gate = CompletableDeferred<Unit>()
        var blocking = false
        showHome(AppServices { if (blocking) gate.await(); db.store })
        rule.waitForText("No saved routines yet. Create one above.")

        blocking = true
        rule.runOnUiThread { db.services.syncSignal.notifyApplied() }
        rule.waitForIdle()

        assertEquals(0, rule.count(hasText("Loading routines...")))
        rule.byText("No saved routines yet. Create one above.").assertIsDisplayed()
        gate.complete(Unit)
        rule.waitForIdle()
    }

    @Test
    fun `creates and saves a routine from the inline starter-routine sheet`() {
        showHome()

        rule.waitForDescription("Starter routine Push Day")
        rule.byLabel("Starter routine Push Day").performClick()
        rule.waitForTag("starter-routine-actions-sheet")
        rule.byLabel("Create routine from Push Day").performClick()

        rule.waitForText(BENCH_NAME)
        rule.onNodeWithTag("routine-name-input").assert(hasText("Push Day"))
        rule.byText("Save").performClick()

        rule.waitForDescription("View routine Push Day")
        assertEquals(listOf("Push Day"), runBlocking { db.store.routines.list().map { it.name } })
    }

    @Test
    fun `starts a workout from a routine`() {
        runBlocking { db.store.seedRoutineWithBench("Routine Launch") }
        showHome()

        rule.waitForDescription("Start routine Routine Launch")
        rule.byLabel("Start routine Routine Launch").performClick()

        rule.waitForText("Active workout stand-in:", substring = true)
        val active = runBlocking { db.store.workouts.getActive() }
        assertNotNull(active)
        val detail = runBlocking { db.store.workouts.getDetail(active!!.id) }!!
        assertEquals(BENCH_NAME, detail.exercises.single().exercise.name)
        assertEquals(100.0, detail.exercises.single().sets.single().weight)
    }

    @Test
    fun `opens a routine in read-only detail mode from the routine row`() {
        runBlocking { db.store.seedRoutineWithBench("Read Only Push") }
        showHome()

        rule.waitForDescription("View routine Read Only Push")
        rule.byLabel("View routine Read Only Push").performClick()

        rule.waitForText(BENCH_NAME)
        rule.byText("100 kg × 5 reps").assertIsDisplayed()
        assertEquals(0, rule.count(hasContentDescription("Routine name")))
        assertEquals(0, rule.count(hasContentDescription("Add Exercise")))
    }

    @Test
    fun `shows routine options in a bottom sheet and opens the editor from Edit Routine`() {
        runBlocking { db.store.seedRoutineWithBench("Menu Push") }
        showHome()

        rule.waitForDescription("Routine options Menu Push")
        rule.byLabel("Routine options Menu Push").performClick()

        rule.waitForTag("routine-actions-sheet")
        rule.byLabel("Edit Routine").assertExists()
        rule.byLabel("Delete Routine").assertExists()
        rule.byLabel("Edit Routine").performClick()

        rule.waitForTag("routine-name-input")
        rule.onNodeWithTag("routine-name-input").assert(hasText("Menu Push"))
        rule.byLabel("Routine name").assertExists()
    }

    @Test
    fun `confirms routine deletion inside the bottom sheet`() {
        runBlocking { db.store.seedRoutineWithBench("Delete Me") }
        showHome()

        rule.waitForDescription("Routine options Delete Me")
        rule.byLabel("Routine options Delete Me").performClick()
        rule.waitForDescription("Delete Routine")
        rule.byLabel("Delete Routine").performClick()
        rule.waitForText("Delete this routine?")
        rule.byLabel("Confirm delete routine").performClick()

        rule.waitForText("No saved routines yet. Create one above.")
        assertEquals(0, rule.count(hasText("Delete Me")))
        assertEquals(emptyList<String>(), runBlocking { db.store.routines.list().map { it.name } })
    }

    @Test
    fun `guards active-workout conflicts when starting a routine`() {
        runBlocking { db.store.seedRoutineWithBench("Guarded Routine") }
        val existing = runBlocking { db.services.activeWorkout().startOrResumeWorkout().workout }
        showHome()

        rule.waitForDescription("Start routine Guarded Routine")
        rule.byLabel("Start routine Guarded Routine").performClick()
        rule.waitForText("Workout in progress")
        rule.byText("You have an active workout. Resume it or discard it to start this routine.").assertIsDisplayed()
        rule.byText("Discard & start").performClick()

        rule.waitForText("Active workout stand-in:", substring = true)
        assertNull(runBlocking { db.store.workouts.getDetail(existing.id) })
        assertEquals("Guarded Routine", runBlocking { db.store.workouts.getActive() }?.name)
    }

    @Test
    fun `discarding one of two active workouts asks about the other before starting the routine`() {
        runBlocking {
            db.store.seedRoutineWithBench("Guarded Routine")
            // Started on each device while they were apart.
            val store = PhoneWorkoutStore(db.store)
            store.mergePeer(startWorkout("older", 1_000, Writer.WATCH, "Older"))
            store.mergePeer(startWorkout("newer", 2_000, Writer.WATCH, "Newer"))
        }
        showHome()

        rule.waitForDescription("Start routine Guarded Routine")
        rule.byLabel("Start routine Guarded Routine").performClick()
        rule.waitForText("\"Newer\" is still open. Resume it or discard it to start this routine.")
        rule.byText("Discard & start").performClick()
        rule.waitUntil(10_000) { runBlocking { db.store.workouts.getActive() }?.id == "older" }
        rule.waitForText("\"Older\" is still open. Resume it or discard it to start this routine.")
        rule.byText("Discard & start").performClick()

        rule.waitForText("Active workout stand-in:", substring = true)
        assertEquals("Guarded Routine", runBlocking { db.store.workouts.getActive() }?.name)
    }

    @Test
    fun `two workouts in progress are both listed and either can be opened`() {
        val bench = NewExercise(
            id = "e1",
            exerciseId = BENCH_ID,
            exerciseName = BENCH_NAME,
            exerciseType = "weight_reps",
            sets = listOf(NewSet("s1", weight = 60.0, reps = 5), NewSet("s2", weight = 60.0, reps = 5)),
        )
        runBlocking {
            val store = PhoneWorkoutStore(db.store)
            val older = startWorkout("older", 1_000, Writer.WATCH, "Push Day", exercises = listOf(bench))
            store.mergePeer(older.setSetCompleted(1_500, Writer.WATCH, "s1", true))
            store.mergePeer(startWorkout("newer", 2_000, Writer.WATCH, "Leg Day"))
        }
        showHome()

        rule.waitForText("Workouts in progress")
        rule.onNode(hasText("1 set done", substring = true)).assertIsDisplayed()
        rule.onNode(hasText("0 sets done", substring = true)).assertIsDisplayed()
        assertEquals(0, rule.count(hasContentDescription("Resume Workout")))
        rule.byLabel("Resume workout Leg Day").assertIsDisplayed()
        rule.byLabel("Resume workout Push Day").performClick()

        rule.waitForText("Active workout stand-in: older")
    }

    @Test
    fun `the list goes back to one button when a watch update closes one of two workouts`() {
        val store = runBlocking {
            PhoneWorkoutStore(db.store).also {
                it.mergePeer(startWorkout("older", 1_000, Writer.WATCH, "Push Day"))
                it.mergePeer(startWorkout("newer", 2_000, Writer.WATCH, "Leg Day"))
            }
        }
        showHome()
        rule.waitForText("Workouts in progress")

        runBlocking { store.mergePeer(startWorkout("newer", 2_000, Writer.WATCH, "Leg Day").discard(3_000, Writer.WATCH)) }
        rule.runOnUiThread { db.services.syncSignal.notifyApplied() }

        rule.waitForDescription("Resume Workout")
        assertEquals(0, rule.count(hasText("Workouts in progress")))
    }

    // Added beyond the RN suite.
    @Test
    fun `resuming from the active-workout conflict opens the existing workout`() {
        runBlocking { db.store.seedRoutineWithBench("Guarded Routine") }
        val existing = runBlocking { db.services.activeWorkout().startOrResumeWorkout().workout }
        showHome()

        rule.waitForDescription("Start routine Guarded Routine")
        rule.byLabel("Start routine Guarded Routine").performClick()
        rule.waitForText("Workout in progress")
        rule.byText("Resume").performClick()

        rule.waitForText("Active workout stand-in: ${existing.id}")
    }

    @Test
    fun `shows an error alert when a workout cannot be started`() {
        showHome(AppServices { throw IllegalStateException("db unavailable") })

        rule.waitForDescription("Start Empty Workout")
        rule.byLabel("Start Empty Workout").performClick()

        rule.waitForText("Could not start workout.")
        rule.byText("OK").performClick()
        rule.waitUntilGone(hasText("Could not start workout."))
    }

    @Test
    fun `long-pressing a routine opens its options`() {
        runBlocking { db.store.seedRoutineWithBench("Long Press Me") }
        showHome()

        rule.waitForDescription("View routine Long Press Me")
        rule.byLabel("View routine Long Press Me").performSemanticsAction(SemanticsActions.OnLongClick)

        rule.waitForTag("routine-actions-sheet")
    }

    @Test
    fun `keeps its routines on screen after going to a routine and back`() {
        runBlocking { db.store.seedRoutineWithBench("Round Trip") }
        showHome()
        rule.waitForDescription("View routine Round Trip")

        rule.byLabel("View routine Round Trip").performClick()
        rule.waitForText(BENCH_NAME)
        pressSystemBack()

        // No loading flash: the list is back as soon as the screen is.
        rule.byLabel("View routine Round Trip").assertIsDisplayed()
        assertEquals(0, rule.count(hasText("Loading routines...")))
    }
}
