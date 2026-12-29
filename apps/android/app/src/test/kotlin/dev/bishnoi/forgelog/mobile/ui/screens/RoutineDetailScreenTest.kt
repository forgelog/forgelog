package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.core.db.SaveRoutineSetInput
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// RoutineDetailScreen has no RN tests; these cover its behaviour.
@Config(qualifiers = "w411dp-h2400dp")
@RunWith(RobolectricTestRunner::class)
class RoutineDetailScreenTest {
    @get:Rule
    val db = AppServicesRule()

    @get:Rule
    val rule = createComposeRule()

    private val backs = AtomicInteger()

    private fun show(routineId: String, services: AppServices = db.services) {
        rule.setContent {
            CompositionLocalProvider(LocalAppServices provides services) {
                ForgeTheme(FakeThemeStore) {
                    RoutineDetailScreen(routineId = routineId, onBack = { backs.incrementAndGet() })
                }
            }
        }
    }

    @Test
    fun `shows the routine with notes, summary and each exercise's target sets`() {
        val routine = runBlocking {
            db.store.routines.saveDraft(
                SaveRoutineDraftInput(
                    name = "Upper Body",
                    notes = "Keep it strict",
                    exercises = listOf(
                        SaveRoutineExerciseInput(
                            exerciseId = BENCH_ID,
                            exerciseType = "weight_reps",
                            notes = null,
                            sets = listOf(weightRepsSet(100.0, 5), weightRepsSet(102.5, 3)),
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
        show(routine.id)

        rule.waitForText(BENCH_NAME)
        // The name is the header title and the heading of the body.
        assertEquals(2, rule.count(hasText("Upper Body")))
        rule.byText("Keep it strict").assertIsDisplayed()
        rule.byText("2 exercises").assertIsDisplayed()
        rule.byText("100 kg × 5 reps").assertIsDisplayed()
        rule.byText("102.5 kg × 3 reps").assertIsDisplayed()
        rule.byText("1").assertIsDisplayed()
        rule.byText("2").assertIsDisplayed()
        rule.byText(SQUAT_NAME).assertIsDisplayed()
        rule.byText("No target sets").assertIsDisplayed()
    }

    @Test
    fun `formats sets by exercise type`() {
        val routine = runBlocking {
            db.store.routines.saveDraft(
                SaveRoutineDraftInput(
                    name = "Mixed",
                    exercises = listOf(
                        SaveRoutineExerciseInput(
                            exerciseId = "Adductor",
                            exerciseType = "duration",
                            notes = null,
                            sets = listOf(SaveRoutineSetInput(SetType.NORMAL, null, null, 45, null)),
                        ),
                    ),
                ),
            )
        }
        show(routine.id)

        rule.waitForText("45 s")
        rule.byText("Adductor").assertIsDisplayed()
    }

    @Test
    fun `reports a routine that does not exist`() {
        show("missing")

        rule.waitForText("Routine not found.")
        rule.byText("Routine").assertIsDisplayed()
    }

    @Test
    fun `reports a load failure`() {
        show("any", AppServices { throw IllegalStateException("db unavailable") })

        rule.waitForText("Could not load routine.")
    }

    @Test
    fun `shows a loading message until the routine arrives`() {
        val routine = runBlocking { db.store.seedRoutineWithBench("Slow") }
        val gate = CompletableDeferred<Unit>()
        show(routine.id, AppServices { gate.await(); db.store })

        rule.byText("Loading routine...").assertIsDisplayed()
        gate.complete(Unit)
        rule.waitForText(BENCH_NAME)
        assertEquals(0, rule.count(hasText("Loading routine...")))
    }

    @Test
    fun `the back button leaves the screen`() {
        val routine = runBlocking { db.store.seedRoutineWithBench("Back Me") }
        show(routine.id)
        rule.waitForText(BENCH_NAME)

        rule.byLabel("Back").performClick()

        assertEquals(1, backs.get())
    }
}
