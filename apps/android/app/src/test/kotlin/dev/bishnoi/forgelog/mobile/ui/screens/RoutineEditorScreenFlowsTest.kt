package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.navigation.RoutineEditorRoute
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Port of `RoutineEditorScreen.flows.test.tsx`: real database, editor between a Home and other screens. */
@Config(qualifiers = "w411dp-h2400dp")
@RunWith(RobolectricTestRunner::class)
class RoutineEditorScreenFlowsTest {
    @get:Rule
    val db = AppServicesRule()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun showEditor(route: RoutineEditorRoute, services: AppServices = db.services) {
        rule.setContent { RoutineScreensTestHost(services, initialRoute = route) }
    }

    private fun pressSystemBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        ShadowLooper.idleMainLooper()
        rule.waitForIdle()
    }

    private fun typeNumber(tag: String, text: String) {
        rule.byTag(tag).performClick()
        rule.waitForIdle()
        rule.byTag(tag).performTextReplacement(text)
        rule.waitForIdle()
    }

    private fun assertField(tag: String, text: String) = rule.byTag(tag).assert(hasText(text))

    private fun savedRoutines() = runBlocking { db.store.routines.list() }

    private fun detail(id: String) = runBlocking { db.store.routines.getDetail(id) }

    private fun seedOriginal() = runBlocking {
        db.store.routines.saveDraft(
            SaveRoutineDraftInput(
                name = "Original",
                exercises = listOf(
                    SaveRoutineExerciseInput(
                        exerciseId = BENCH_ID,
                        exerciseType = "weight_reps",
                        notes = null,
                        sets = listOf(weightRepsSet(80.0, 8)),
                    ),
                    SaveRoutineExerciseInput(
                        exerciseId = SQUAT_ID,
                        exerciseType = "weight_reps",
                        notes = null,
                        sets = emptyList(),
                    ),
                ),
            ),
        )
    }

    @Test
    fun `new routine close without Save creates no DB rows`() {
        showEditor(RoutineEditorRoute())
        rule.waitForDescription("Close")

        rule.byLabel("Close").performClick()

        rule.waitForText("Home screen")
        assertEquals(0, savedRoutines().size)
    }

    @Test
    fun `new routine with a picked exercise can be discarded without DB writes`() {
        showEditor(RoutineEditorRoute(pickedExerciseId = BENCH_ID))

        rule.waitForText(BENCH_NAME)
        rule.byLabel("Close").performClick()
        rule.waitForText("Discard changes?")
        rule.byText("Discard").performClick()

        rule.waitForText("Home screen")
        assertEquals(0, savedRoutines().size)
    }

    @Test
    fun `opens exercise details from the create routine screen`() {
        showEditor(RoutineEditorRoute(pickedExerciseId = BENCH_ID))

        rule.waitForDescription("View $BENCH_NAME details")
        rule.byLabel("View $BENCH_NAME details").performClick()

        rule.waitForText("Exercise detail stand-in: $BENCH_ID")
    }

    @Test
    fun `opens exercise details from the edit routine screen`() {
        val routine = seedOriginal()
        showEditor(RoutineEditorRoute(routineId = routine.id))

        rule.waitForDescription("View $SQUAT_NAME details")
        rule.byLabel("View $SQUAT_NAME details").performClick()

        rule.waitForText("Exercise detail stand-in: $SQUAT_ID")
    }

    @Test
    fun `new routine with a picked exercise saves the routine and children`() {
        showEditor(RoutineEditorRoute(pickedExerciseId = BENCH_ID))

        rule.waitForText(BENCH_NAME)
        rule.byTag("routine-name-input").performTextReplacement("  Push Day  ")
        rule.byLabel("Add set to $BENCH_NAME").performClick()
        typeNumber("routine-set-0-0-weight", "80")
        typeNumber("routine-set-0-0-weight", "80.")
        assertField("routine-set-0-0-weight", "80.")
        typeNumber("routine-set-0-0-weight", "80.5")
        typeNumber("routine-set-0-0-reps", "8")
        rule.byText("Save").performClick()

        rule.waitForText("Home screen")
        val saved = detail(savedRoutines().single().id)!!
        assertEquals("Push Day", saved.name)
        val exercise = saved.exercises.single()
        assertEquals(BENCH_ID, exercise.exerciseId)
        assertEquals(80.5, exercise.sets.single().targetWeight)
        assertEquals(8, exercise.sets.single().targetReps)
    }

    @Test
    fun `template draft uses seeded exercises and saves through the normal create flow`() {
        showEditor(RoutineEditorRoute(templateId = "push-day"))

        rule.waitForText("Triceps Pushdown")
        assertField("routine-name-input", "Push Day")
        rule.byText(BENCH_NAME).assertExists()

        rule.byTag("routine-name-input").performTextReplacement("My Push Day")
        rule.byText("Save").performClick()

        rule.waitForText("Home screen")
        val saved = detail(savedRoutines().single().id)!!
        assertEquals("My Push Day", saved.name)
        assertEquals(
            listOf(BENCH_ID, "Dumbbell_Shoulder_Press", "Side_Lateral_Raise", "Triceps_Pushdown"),
            saved.exercises.map { it.exerciseId },
        )
        assertEquals(listOf(8, 8, 8), saved.exercises[0].sets.map { it.targetReps })
    }

    @Test
    fun `existing routine edits can be discarded without changing the DB`() {
        val routine = seedOriginal()
        val before = detail(routine.id)
        showEditor(RoutineEditorRoute(routineId = routine.id))

        rule.waitForText(BENCH_NAME)
        rule.byTag("routine-name-input").performTextReplacement("Edited")
        rule.byLabel("Remove $BENCH_NAME").performClick()
        rule.byLabel("Move $SQUAT_NAME up").performClick()
        rule.byLabel("Close").performClick()
        rule.waitForText("Discard changes?")
        rule.byText("Discard").performClick()

        rule.waitForText("Home screen")
        assertEquals(before, detail(routine.id))
    }

    @Test
    fun `existing routine Save persists the full draft`() {
        val routine = seedOriginal()
        showEditor(RoutineEditorRoute(routineId = routine.id))

        rule.waitForText(BENCH_NAME)
        rule.byTag("routine-name-input").performTextReplacement("  Edited  ")
        rule.byTag("routine-notes-input").performTextReplacement("  Keep this  ")
        rule.byLabel("Remove $BENCH_NAME").performClick()
        rule.byLabel("Add set to $SQUAT_NAME").performClick()
        typeNumber("routine-set-0-0-weight", "140")
        typeNumber("routine-set-0-0-reps", "5")
        rule.byText("Save").performClick()

        rule.waitForText("Home screen")
        val saved = detail(routine.id)!!
        assertEquals("Edited", saved.name)
        assertEquals("Keep this", saved.notes)
        val exercise = saved.exercises.single()
        assertEquals(SQUAT_ID, exercise.exerciseId)
        assertEquals(0, exercise.position)
        assertEquals(140.0, exercise.sets.single().targetWeight)
        assertEquals(5, exercise.sets.single().targetReps)
    }

    @Test
    fun `picked exercise appends to a dirty draft without wiping unsaved edits`() {
        val routine = runBlocking {
            db.store.routines.saveDraft(
                SaveRoutineDraftInput(
                    name = "Original",
                    exercises = listOf(
                        SaveRoutineExerciseInput(exerciseId = BENCH_ID, exerciseType = "weight_reps", notes = null, sets = emptyList()),
                    ),
                ),
            )
        }
        showEditor(RoutineEditorRoute(routineId = routine.id))

        rule.waitForText(BENCH_NAME)
        rule.byTag("routine-name-input").performTextReplacement("Unsaved Name")
        rule.byLabel("Add Exercise").performClick()
        rule.waitForText("Pick $SQUAT_NAME")
        rule.byText("Pick $SQUAT_NAME").performClick()

        rule.waitForText(SQUAT_NAME)
        assertField("routine-name-input", "Unsaved Name")
        assertEquals(1, rule.count(hasText(SQUAT_NAME)))
        val unchanged = detail(routine.id)!!
        assertEquals("Original", unchanged.name)
        assertEquals(listOf(BENCH_ID), unchanged.exercises.map { it.exerciseId })
    }

    @Test
    fun `picked exercise present during initial load is queued and appears after initialization`() {
        val routine = seedOriginal()
        showEditor(RoutineEditorRoute(routineId = routine.id, pickedExerciseId = ROW_ID))

        rule.waitForText(ROW_NAME)
        rule.waitForText(BENCH_NAME)
        rule.waitForText(SQUAT_NAME)
        assertField("routine-name-input", "Original")
        assertEquals(1, rule.count(hasText(ROW_NAME)))
    }

    // Added beyond the RN suite: the draft must come back intact from the exercise picker.

    @Test
    fun `the whole draft survives opening the exercise picker and returning`() {
        showEditor(RoutineEditorRoute(pickedExerciseId = BENCH_ID))
        rule.waitForText(BENCH_NAME)

        rule.byTag("routine-name-input").performTextReplacement("Half Done")
        rule.byTag("routine-notes-input").performTextReplacement("Remember the belt")
        rule.byLabel("Add set to $BENCH_NAME").performClick()
        typeNumber("routine-set-0-0-reps", "8")
        // The weight field keeps focus (and its half-typed text) while the picker is opened.
        typeNumber("routine-set-0-0-weight", "80.")
        rule.byLabel("Add Exercise").performClick()
        rule.waitForText("Pick $ROW_NAME")
        assertEquals(0, rule.count(hasText("Half Done")))
        rule.byText("Pick $ROW_NAME").performClick()

        rule.waitForText(ROW_NAME)
        assertField("routine-name-input", "Half Done")
        assertField("routine-notes-input", "Remember the belt")
        // The half-typed "80." is still shown, not collapsed to "80".
        assertField("routine-set-0-0-weight", "80.")
        assertField("routine-set-0-0-reps", "8")
        assertEquals(1, rule.count(hasText(BENCH_NAME)))
        assertEquals(1, rule.count(hasText(ROW_NAME)))
        assertEquals(0, rule.count(hasText("Discard changes?")))
    }

    @Test
    fun `each pick appends exactly once, including picking the same exercise twice`() {
        showEditor(RoutineEditorRoute())
        rule.waitForTag("routine-add-exercise")

        for (round in 1..2) {
            rule.byLabel("Add Exercise").performClick()
            rule.waitForText("Pick $SQUAT_NAME")
            rule.byText("Pick $SQUAT_NAME").performClick()
            rule.waitFor { rule.count(hasText(SQUAT_NAME)) == round }
            rule.waitForIdle()
            assertEquals(round, rule.count(hasText(SQUAT_NAME)))
        }
    }

    @Test
    fun `backing out of the picker returns to the editor without a prompt and without adding`() {
        showEditor(RoutineEditorRoute(pickedExerciseId = BENCH_ID))
        rule.waitForText(BENCH_NAME)

        rule.byLabel("Add Exercise").performClick()
        rule.waitForText("Library back")
        pressSystemBack()

        rule.waitForText(BENCH_NAME)
        assertEquals(0, rule.count(hasText("Discard changes?")))
        assertEquals(1, rule.count(hasText(BENCH_NAME)))
        // Still dirty (the picked exercise is unsaved): back now asks.
        pressSystemBack()
        rule.waitForText("Discard changes?")
    }

    @Test
    fun `coming back from exercise details does not re-add the picked exercise`() {
        showEditor(RoutineEditorRoute(pickedExerciseId = BENCH_ID))
        rule.waitForText(BENCH_NAME)

        rule.byLabel("View $BENCH_NAME details").performClick()
        rule.waitForText("Exercise detail stand-in: $BENCH_ID")
        rule.byText("Detail back").performClick()

        rule.waitForText(BENCH_NAME)
        rule.waitForIdle()
        assertEquals(1, rule.count(hasText(BENCH_NAME)))
        assertTrue(savedRoutines().isEmpty())
    }
}
