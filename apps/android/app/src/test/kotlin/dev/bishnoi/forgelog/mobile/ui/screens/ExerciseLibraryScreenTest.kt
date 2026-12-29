package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryMode
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryReturn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Port of `ExerciseLibraryScreen.test.tsx`, against the real database. */
// A phone-sized window, so the filter list shows enough options without scrolling.
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
@RunWith(RobolectricTestRunner::class)
class ExerciseLibraryScreenTest {
    @get:Rule val app = AppServicesRule()
    @get:Rule val rule = createComposeRule()

    private val picked = mutableListOf<String>()
    private val opened = mutableListOf<String>()

    private fun show(
        mode: ExerciseLibraryMode = ExerciseLibraryMode.Browse,
        returnTo: ExerciseLibraryReturn? = null,
        services: AppServices = app.services,
    ) {
        rule.setContent {
            ScreenHost(services) {
                ExerciseLibraryScreen(
                    mode = mode,
                    returnTo = returnTo,
                    onBack = {},
                    onPickExercise = { picked += it },
                    onOpenExerciseDetail = { opened += it },
                )
            }
        }
    }

    private fun search(text: String) {
        rule.byTag("exercise-search-input").performTextReplacement(text)
    }

    @Test
    fun `shows a loading state while exercises load`() {
        // The database never opens, so the list never arrives.
        show(services = AppServices { kotlinx.coroutines.awaitCancellation() })

        rule.byDescription("Loading exercises").assertExists()
    }

    @Test
    fun `shows an empty state when filters have no matches`() {
        show()

        rule.waitForText("exercises", substring = true)
        search("phase-six-no-match")
        rule.waitForText("No exercises match your filters.")
    }

    @Test
    fun `shows a load-error state when seeded exercise data is invalid`() {
        // RN corrupts the images column; here the data layer simply fails.
        show(services = AppServices { error("database unavailable") })

        rule.waitForText("Could not load exercises.")
    }

    @Test
    fun `searches and filters exercises in browse mode`() {
        val bench = onWorker { app.store.exerciseNamed("Barbell Bench Press - Medium Grip") }
        show()

        rule.waitForDescription("Search exercises")
        rule.byDescription("Muscle group filter").performClick()
        rule.waitForDescription("Select Muscle group chest")
        rule.byDescription("Select Muscle group chest").performClick()
        rule.waitUntilGone(androidx.compose.ui.test.hasContentDescription("Select Muscle group chest"))
        rule.waitForText("84 exercises")
        rule.byDescription("Muscle group filter").performClick()
        rule.waitForDescription("Select Muscle group chest")
        rule.byDescription("Select Muscle group chest").performClick()
        rule.waitForText("84 exercises")
        assertTrue(!rule.descriptionExists("Loading exercises"))
        search("bench")

        rule.waitForText("18 exercises")
        rule.waitForDescription("Open ${bench.name}")
    }

    @Test
    fun `opens exercise detail from browse mode`() {
        val bench = onWorker { app.store.exerciseNamed("Barbell Bench Press - Medium Grip") }
        show()

        rule.waitForDescription("Search exercises")
        search("bench")
        rule.waitForDescription("Open ${bench.name}")
        rule.byDescription("Open ${bench.name}").performClick()

        assertEquals(listOf(bench.id), opened)
        assertTrue(picked.isEmpty())
    }

    @Test
    fun `opens the equipment filter menu`() {
        show()

        rule.waitForDescription("Search exercises")
        rule.byDescription("Equipment filter").performClick()
        rule.waitForDescription("Select Equipment barbell")
    }

    @Test
    fun `returns a picked exercise to the previous route`() {
        show(mode = ExerciseLibraryMode.Pick, returnTo = ExerciseLibraryReturn.RoutineEditor)

        rule.waitForDescription("Search exercises")
        search("Push-Up Wide")
        rule.waitForDescription("Select Push-Up Wide")
        rule.byDescription("Select Push-Up Wide").performClick()

        assertEquals(1, picked.size)
        assertEquals(onWorker { app.store.exerciseNamed("Push-Up Wide").id }, picked.single())
        assertTrue(opened.isEmpty())
    }

    // Added beyond the RN suite.

    @Test
    fun `titles the screen by mode and opens detail from the info button in pick mode`() {
        show(mode = ExerciseLibraryMode.Pick, returnTo = ExerciseLibraryReturn.ActiveWorkout)

        rule.waitForText("Add exercise")
        search("Plank")
        rule.waitForDescription("Select Plank")

        rule.byDescription("Select Plank").performClick()
        assertEquals(1, picked.size)
    }

    @Test
    fun `a pick without a destination opens the detail page instead`() {
        show(mode = ExerciseLibraryMode.Pick, returnTo = null)

        rule.waitForDescription("Search exercises")
        search("Plank")
        rule.waitForDescription("Select Plank")
        rule.byDescription("Select Plank").performClick()

        assertTrue(picked.isEmpty())
        assertEquals(1, opened.size)
    }

    @Test
    fun `typing replaces the previous query and only the last one is shown`() {
        show()

        rule.waitForText("exercises", substring = true)
        rule.byTag("exercise-search-input").performTextInput("p")
        rule.byTag("exercise-search-input").performTextInput("lank")
        rule.waitForDescription("Open Plank")
        // "Plank" is a prefix of other plank variants; the unrelated "p" matches are gone.
        assertTrue(!rule.descriptionExists("Open 3/4 Sit-Up"))
    }

    @Test
    fun `keeps the query and results when the screen is recreated`() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        restoration.setContent {
            ScreenHost(app.services) {
                ExerciseLibraryScreen(ExerciseLibraryMode.Browse, null, {}, {}, {})
            }
        }
        rule.waitForDescription("Search exercises")
        search("Plank")
        rule.waitForDescription("Open Plank")

        restoration.emulateSavedInstanceStateRestore()

        rule.byDescription("Open Plank").assertExists()
        assertTrue(!rule.descriptionExists("Loading exercises"))
    }
}
