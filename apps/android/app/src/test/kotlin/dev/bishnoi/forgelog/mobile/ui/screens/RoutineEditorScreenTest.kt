package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.components.KEYBOARD_INPUT_BOTTOM_OFFSET
import dev.bishnoi.forgelog.mobile.ui.navigation.RoutineEditorRoute
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Port of `RoutineEditorScreen.test.tsx`: RN mocked the repositories, these run on the real database. */
@Config(qualifiers = "w411dp-h2400dp")
@RunWith(RobolectricTestRunner::class)
class RoutineEditorScreenTest {
    @get:Rule
    val db = AppServicesRule()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var focusManager: FocusManager? = null

    private fun showEditor(route: RoutineEditorRoute, services: AppServices = db.services) {
        rule.setContent {
            RoutineScreensTestHost(services, initialRoute = route, onFocusManager = { focusManager = it })
        }
    }

    private fun showCreate(services: AppServices = db.services) {
        showEditor(RoutineEditorRoute(), services)
        rule.waitForTag("routine-name-input")
    }

    private fun showEdit(routineId: String, services: AppServices = db.services) {
        showEditor(RoutineEditorRoute(routineId = routineId), services)
        rule.waitForTag("routine-name-input")
    }

    /** "Push Day": bench press (one 80 kg x 8 set) and squat (no sets), like the RN fixture. */
    private fun seedPushDay(name: String = "Push Day", supersetGroupId: String? = null): RoutineDetail = runBlocking {
        val saved = db.store.routines.saveDraft(
            SaveRoutineDraftInput(
                name = name,
                exercises = listOf(
                    SaveRoutineExerciseInput(
                        exerciseId = BENCH_ID,
                        supersetGroupId = supersetGroupId,
                        exerciseType = "weight_reps",
                        notes = null,
                        sets = listOf(weightRepsSet(80.0, 8)),
                    ),
                    SaveRoutineExerciseInput(
                        exerciseId = SQUAT_ID,
                        supersetGroupId = supersetGroupId,
                        exerciseType = "weight_reps",
                        notes = null,
                        sets = emptyList(),
                    ),
                ),
            ),
        )
        saved
    }

    private fun savedRoutines() = runBlocking { db.store.routines.list() }

    private fun detail(id: String) = runBlocking { db.store.routines.getDetail(id) }

    private fun pressSystemBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        ShadowLooper.idleMainLooper()
        rule.waitForIdle()
    }

    private fun replaceText(tag: String, text: String) {
        rule.byTag(tag).performTextReplacement(text)
        rule.waitForIdle()
    }

    private fun typeNumber(tag: String, text: String) {
        rule.byTag(tag).performClick()
        rule.waitForIdle()
        rule.byTag(tag).performTextReplacement(text)
        rule.waitForIdle()
    }

    private fun blurFocus() {
        rule.runOnIdle { focusManager!!.clearFocus() }
        rule.waitForIdle()
    }

    private fun assertField(tag: String, text: String) = rule.byTag(tag).assert(hasText(text))

    @Test
    fun `shows the appropriate title for new routines`() {
        showCreate()

        rule.byText("Create Routine").assertIsDisplayed()
        assertEquals(0, rule.count(hasText("Edit Routine")))
    }

    @Test
    fun `shows the appropriate title for existing routines`() {
        val routine = seedPushDay()
        showEdit(routine.id)

        rule.byText("Edit Routine").assertIsDisplayed()
        assertEquals(0, rule.count(hasText("Create Routine")))
    }

    @Test
    fun `keeps focused set inputs above the keyboard`() {
        showEdit(seedPushDay().id)

        // RN asserted `bottomOffset > 0` on the keyboard-aware scroll view.
        rule.waitForTag("routine-keyboard-aware-scroll-view")
        assertTrue(KEYBOARD_INPUT_BOTTOM_OFFSET > 0.dp)
    }

    @Test
    fun `does not show superset toggle or tag controls, even with a superset_group_id set`() {
        showEdit(seedPushDay(supersetGroupId = "g1").id)

        rule.waitForText(SQUAT_NAME)
        assertEquals(0, rule.count(hasText("Superset", substring = true)))
        assertEquals(0, rule.count(hasContentDescription("Superset", substring = true)))
    }

    @Test
    fun `clearing the routine name shows an error and does not persist on blur`() {
        val routine = seedPushDay()
        showEdit(routine.id)
        assertField("routine-name-input", "Push Day")

        replaceText("routine-name-input", "   ")
        blurFocus()

        rule.waitForText("Routine name is required.")
        assertEquals("Push Day", detail(routine.id)?.name)
    }

    @Test
    fun `blur does not save a valid routine name`() {
        val routine = seedPushDay()
        showEdit(routine.id)

        replaceText("routine-name-input", "  Leg Day  ")
        blurFocus()

        assertEquals("Push Day", detail(routine.id)?.name)
    }

    @Test
    fun `pressing Save persists the full draft with the trimmed routine name`() {
        val routine = seedPushDay()
        showEdit(routine.id)

        replaceText("routine-name-input", "  Phase Five Workout  ")
        rule.byText("Save").performClick()

        rule.waitForText("Home screen")
        val saved = detail(routine.id)!!
        assertEquals("Phase Five Workout", saved.name)
        assertEquals(2, saved.exercises.size)
        assertEquals(1, savedRoutines().size)
    }

    @Test
    fun `new routine starts empty and Save shows missing-name validation`() {
        showCreate()

        assertField("routine-name-input", "")
        rule.byText("Save").performClick()

        rule.waitForText("Routine name is required.")
        rule.waitForText("Name required")
        rule.byText("Give this routine a name before saving.").assertIsDisplayed()
        assertEquals(0, savedRoutines().size)
    }

    @Test
    fun `template mode seeds an editable new routine and saves without a routine id`() {
        showEditor(RoutineEditorRoute(templateId = "beginner-full-body"))

        rule.waitForText("Barbell Full Squat")
        assertField("routine-name-input", "Beginner Full Body")
        rule.byText("Romanian Deadlift").assertExists()
        rule.byText("Save").performClick()

        rule.waitForText("Home screen")
        val saved = savedRoutines().single()
        assertEquals("Beginner Full Body", saved.name)
        val first = detail(saved.id)!!.exercises.first()
        assertEquals("Barbell_Full_Squat", first.exerciseId)
        assertTrue(first.sets.all { it.targetReps == 8 && it.targetWeight == null })
    }

    @Test
    fun `an unavailable template shows the load failure state without reading a routine`() {
        showEditor(RoutineEditorRoute(templateId = "missing-template"))

        rule.waitForText("Could not load routine.")
        assertEquals(0, savedRoutines().size)
    }

    @Test
    fun `closing an untouched new routine performs no writes or validation`() {
        showCreate()

        rule.byLabel("Close").performClick()

        rule.waitForText("Home screen")
        assertEquals(0, rule.count(hasText("No exercises")))
        assertEquals(0, savedRoutines().size)
    }

    @Test
    fun `closing an existing clean routine does not save it`() {
        val routine = seedPushDay()
        showEdit(routine.id)

        rule.byLabel("Close").performClick()

        rule.waitForText("Home screen")
        assertEquals(routine, detail(routine.id))
    }

    @Test
    fun `load failure still shows a visible Close action`() {
        showEditor(RoutineEditorRoute(routineId = "missing"))

        rule.waitForText("Could not load routine.")
        rule.byText("Edit Routine").assertIsDisplayed()
        rule.byLabel("Close").assertIsDisplayed()
        rule.byLabel("Close").performClick()
        rule.waitForText("Home screen")
    }

    @Test
    fun `picked exercise that no longer exists shows an alert instead of failing`() {
        showEditor(RoutineEditorRoute(pickedExerciseId = "no-such-exercise"))

        rule.waitForText("Save failed")
        rule.byText("Could not add exercise.").assertIsDisplayed()
        assertEquals(0, savedRoutines().size)
    }

    @Test
    fun `picked exercise read failures show an alert instead of rejecting`() {
        // A new routine reads nothing on load, so only adding the picked exercise hits the failing store.
        showEditor(
            RoutineEditorRoute(pickedExerciseId = BENCH_ID),
            AppServices { throw IllegalStateException("bad exercise payload") },
        )

        rule.waitForText("Save failed")
        rule.byText("Could not add exercise.").assertIsDisplayed()
        assertEquals(0, savedRoutines().size)
    }

    @Test
    fun `a newly picked exercise is appended and shown in create mode`() {
        showEditor(RoutineEditorRoute(pickedExerciseId = ROW_ID))

        rule.waitForText(ROW_NAME)
        rule.byText(ROW_NAME).assertIsDisplayed()
    }

    @Test
    fun `dirty close prompt keeps editing until Discard is pressed`() {
        val routine = seedPushDay()
        showEdit(routine.id)

        replaceText("routine-name-input", "Draft Name")
        rule.byLabel("Close").performClick()
        rule.waitForText("Discard changes?")
        rule.byText("You have unsaved changes. Discard them?").assertIsDisplayed()
        rule.byText("Keep editing").performClick()
        rule.waitUntilGone(hasText("Discard changes?"))
        assertEquals(0, rule.count(hasText("Home screen")))

        rule.byLabel("Close").performClick()
        rule.waitForText("Discard changes?")
        rule.byText("Discard").performClick()

        rule.waitForText("Home screen")
        assertEquals("Push Day", detail(routine.id)?.name)
    }

    @Test
    fun `a system back press also prompts before discarding dirty changes`() {
        val routine = seedPushDay()
        showEdit(routine.id)

        replaceText("routine-name-input", "Draft Name")
        pressSystemBack()

        rule.waitForText("Discard changes?")
        assertEquals(0, rule.count(hasText("Home screen")))
        rule.byText("Discard").performClick()

        rule.waitForText("Home screen")
        assertEquals("Push Day", detail(routine.id)?.name)
    }

    @Test
    fun `a system back press leaves a clean editor without a prompt`() {
        showEdit(seedPushDay().id)

        pressSystemBack()

        rule.waitForText("Home screen")
        assertEquals(0, rule.count(hasText("Discard changes?")))
    }

    @Test
    fun `exposes stable E2E labels for routine editing controls`() {
        showEdit(seedPushDay().id)
        rule.waitForText(BENCH_NAME)

        for (label in listOf(
            "Routine name",
            "Routine notes",
            "Routine set 1 weight for $BENCH_NAME",
            "Routine set 1 reps for $BENCH_NAME",
            "Move $BENCH_NAME up",
            "Move $BENCH_NAME down",
            "Add Exercise",
            "Add set to $BENCH_NAME",
            "Remove $BENCH_NAME",
            "View $BENCH_NAME details",
            "Remove set 1 from $BENCH_NAME",
            "Close",
            "Save",
        )) {
            assertEquals("label '$label'", 1, rule.count(hasContentDescription(label)))
        }
        for (tag in listOf(
            "routine-name-input",
            "routine-notes-input",
            "routine-set-0-0-weight",
            "routine-set-0-0-reps",
            "routine-set-0-0-remove",
            "routine-exercise-0-move-up",
            "routine-exercise-0-move-down",
            "routine-exercise-0-add-set",
            "routine-exercise-0-remove",
            "routine-add-exercise",
        )) {
            assertEquals("tag '$tag'", 1, rule.count(hasTestTag(tag)))
        }
    }

    @Test
    fun `pending Save blocks close and discard until the save finishes`() {
        val gate = CompletableDeferred<Unit>()
        var blocking = false
        val routine = seedPushDay()
        showEdit(routine.id, AppServices { if (blocking) gate.await(); db.store })

        replaceText("routine-name-input", "Updated")
        blocking = true
        rule.byText("Save").performClick()
        rule.waitForDescription("Saving...")
        // Edits are ignored while saving: the fields are disabled.
        rule.byLabel("Routine name").assertIsNotEnabled()
        assertField("routine-name-input", "Updated")
        rule.byLabel("Close").performClick()

        rule.waitForText("Save in progress")
        rule.byText("Wait for the routine to finish saving before leaving.").assertIsDisplayed()
        assertEquals(0, rule.count(hasText("Home screen")))
        assertEquals(0, rule.count(hasText("Discard")))
        rule.byText("OK").performClick()
        // The system back button is held back the same way.
        pressSystemBack()
        rule.waitForText("Save in progress")
        rule.byText("OK").performClick()

        gate.complete(Unit)
        rule.waitForText("Home screen")
        assertEquals("Updated", detail(routine.id)?.name)
    }

    @Test
    fun `Save is busy and disabled while submitting`() {
        val gate = CompletableDeferred<Unit>()
        var blocking = false
        val routine = seedPushDay()
        showEdit(routine.id, AppServices { if (blocking) gate.await(); db.store })

        replaceText("routine-name-input", "Updated")
        blocking = true
        rule.byText("Save").performClick()

        rule.waitForDescription("Saving...")
        rule.byLabel("Saving...").assertIsNotEnabled()
        rule.byLabel("Add Exercise").assertIsNotEnabled()
        gate.complete(Unit)
        rule.waitForText("Home screen")
        assertEquals(1, savedRoutines().size)
        assertEquals("Updated", detail(routine.id)?.name)
    }

    // Added beyond the RN suite.

    @Test
    fun `Save without exercises asks for an exercise`() {
        showCreate()

        replaceText("routine-name-input", "Empty")
        rule.byText("Save").performClick()

        rule.waitForText("No exercises")
        rule.byText("Add at least one exercise before saving.").assertIsDisplayed()
        assertEquals(0, savedRoutines().size)
    }

    @Test
    fun `a save failure keeps the draft and reports it`() {
        var failing = false
        val routine = seedPushDay()
        showEdit(routine.id, AppServices { if (failing) throw IllegalStateException("disk full"); db.store })

        replaceText("routine-name-input", "Updated")
        failing = true
        rule.byText("Save").performClick()

        rule.waitForText("Save failed")
        rule.byText("Could not save routine.").assertIsDisplayed()
        rule.byText("OK").performClick()
        assertField("routine-name-input", "Updated")
        rule.byText("Save").assertIsDisplayed()
        assertEquals("Push Day", detail(routine.id)?.name)
    }

    @Test
    fun `reordering, adding and removing sets edits the draft`() {
        val routine = seedPushDay()
        showEdit(routine.id)

        rule.byLabel("Move $SQUAT_NAME up").performClick()
        rule.byLabel("Add set to $SQUAT_NAME").performClick()
        rule.byLabel("Add set to $SQUAT_NAME").performClick()
        rule.byLabel("Remove set 2 from $SQUAT_NAME").performClick()
        rule.byText("Save").performClick()

        rule.waitForText("Home screen")
        val saved = detail(routine.id)!!
        assertEquals(listOf(SQUAT_ID, BENCH_ID), saved.exercises.map { it.exerciseId })
        assertEquals(1, saved.exercises[0].sets.size)
        assertEquals(1, saved.exercises[1].sets.size)
        assertNull(saved.exercises[0].sets[0].targetWeight)
    }
}
