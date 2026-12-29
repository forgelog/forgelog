package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.bishnoi.forgelog.core.sync.WorkoutMailboxSignal
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private const val LONG_ROUTINE_NAME =
    "Push Pull Legs Upper Lower Full Body Hypertrophy Strength Conditioning Routine"

@RunWith(RobolectricTestRunner::class)
class HomeScreenTest {
    @get:Rule
    val db = AppServicesRule()

    @get:Rule
    val rule = createComposeRule()

    private val created = mutableListOf<String>()
    private var createCount = 0

    private fun show(services: AppServices = db.services) {
        rule.setContent {
            CompositionLocalProvider(LocalAppServices provides services) {
                ForgeTheme(FakeThemeStore) {
                    HomeScreen(
                        onOpenActiveWorkout = {},
                        onCreateRoutine = { createCount++ },
                        onCreateRoutineFromTemplate = { created += it },
                        onEditRoutine = {},
                        onOpenRoutineDetail = {},
                    )
                }
            }
        }
    }

    @Test
    fun `cancels the latest mailbox reload when its subscription is cleaned up`() {
        val signal = WorkoutMailboxSignal()
        val cancelFirst = java.util.concurrent.atomic.AtomicInteger()
        val cancelLatest = java.util.concurrent.atomic.AtomicInteger()
        val reloads = mutableListOf<Boolean>()
        val unsubscribe = subscribeHomeMailboxReload(signal) { showLoading ->
            reloads += showLoading
            val counter = if (reloads.size == 1) cancelFirst else cancelLatest
            return@subscribeHomeMailboxReload { counter.incrementAndGet() }
        }

        signal.notifyApplied()
        signal.notifyApplied()
        assertEquals(listOf(false, false), reloads)

        unsubscribe()
        assertEquals(0, cancelFirst.get())
        assertEquals(1, cancelLatest.get())
        signal.notifyApplied()
        assertEquals(2, reloads.size)
    }

    @Config(qualifiers = "w411dp-h891dp")
    @Test
    fun `renders the Home screen with a start action`() {
        show()

        rule.waitForText("Start Empty Workout")
        rule.byLabel("Start Empty Workout").assertIsDisplayed()
        rule.byLabel("Create routine").assertIsDisplayed()
        rule.byText("Starter Routines").assertIsDisplayed()
        for (name in listOf("Beginner Full Body", "Push Day", "Pull Day", "Leg Day")) {
            rule.byLabel("Starter routine $name").assertExists()
        }
        assertEquals(0, rule.count(hasContentDescription("Starter routine options Push Day")))
        assertEquals(0, rule.count(hasContentDescription("Browse routine templates")))

        val pushCard = rule.byTag("starter-routine-card-push-day")
        val bounds = pushCard.getUnclippedBoundsInRoot()
        assertEquals(bounds.width, bounds.height)
        val inCard = hasAnyAncestor(hasTestTag("starter-routine-card-push-day"))
        rule.onNode(hasText("Push Day") and inCard).assertExists()
        rule.onNode(hasText("4 exercises") and inCard).assertExists()
        rule.onNode(hasText("Barbell Bench Press - Medium Grip") and inCard).assertExists()
        rule.onNode(hasText("Dumbbell Shoulder Press") and inCard).assertExists()
        rule.onNode(hasText("+2 more") and inCard).assertExists()
        assertEquals(
            0,
            rule.count(hasText("Chest, shoulders, and triceps with straightforward working sets.") and inCard),
        )
    }

    @Config(qualifiers = "w844dp-h891dp")
    @Test
    fun `keeps starter routine cards in exactly two columns on wide screens`() {
        show()

        rule.waitForTag("starter-routine-card-push-day")
        val bounds = rule.byTag("starter-routine-card-push-day").getUnclippedBoundsInRoot()
        assertEquals(400.dp, bounds.width)
        assertEquals(400.dp, bounds.height)
    }

    @Config(qualifiers = "w320dp-h640dp")
    @Test
    fun `grows starter routine cards instead of clipping content with large text`() {
        RuntimeEnvironment.setFontScale(2f)
        show()

        rule.waitForTag("starter-routine-card-push-day")
        val bounds = rule.byTag("starter-routine-card-push-day").getUnclippedBoundsInRoot()
        assertEquals(138.dp, bounds.width)
        assertTrue("height ${bounds.height} should exceed width ${bounds.width}", bounds.height > bounds.width)
    }

    @Test
    fun `starter routine card opens an action sheet before creating a routine`() {
        show()

        rule.waitForDescription("Starter routine Push Day")
        rule.byLabel("Starter routine Push Day").performClick()

        rule.waitForTag("starter-routine-actions-sheet")
        val inSheet = hasAnyAncestor(hasTestTag("starter-routine-actions-sheet"))
        rule.onNode(hasText("Chest, shoulders, and triceps with straightforward working sets.") and inSheet).assertExists()
        rule.onNode(hasText("Barbell Bench Press - Medium Grip") and inSheet).assertExists()
        rule.onNode(hasText("Dumbbell Shoulder Press") and inSheet).assertExists()
        rule.byLabel("Create routine from Push Day").assertExists()
        assertTrue(created.isEmpty())

        rule.byLabel("Create routine from Push Day").performClick()

        assertEquals(listOf("push-day"), created)
        rule.waitUntilGone(hasTestTag("starter-routine-actions-sheet"))
    }

    @Test
    fun `create routine opens a new editor draft without a routine id`() {
        show()

        rule.waitForDescription("Create routine")
        rule.byLabel("Create routine").performClick()

        assertEquals(1, createCount)
        assertTrue(created.isEmpty())
    }

    @Test
    fun `truncates a long routine name instead of pushing the Start button off-screen`() {
        runBlocking {
            db.store.seedRoutine(
                LONG_ROUTINE_NAME,
                null,
                BENCH_ID to listOf(weightRepsSet(100.0, 5)),
                SQUAT_ID to listOf(weightRepsSet(120.0, 5)),
            )
        }
        show()

        rule.waitForText(LONG_ROUTINE_NAME)
        rule.waitForText("Start")
        rule.byLabel("View routine $LONG_ROUTINE_NAME").assertExists()
        rule.byLabel("Start routine $LONG_ROUTINE_NAME").assertIsDisplayed()
        rule.byLabel("Routine options $LONG_ROUTINE_NAME").assertIsDisplayed()
        rule.onNode(hasText("2 exercises", substring = true)).assertExists()
        // The name takes the space left over: it must end before the Start button begins.
        val name = rule.onNode(hasText(LONG_ROUTINE_NAME)).getUnclippedBoundsInRoot()
        val start = rule.byLabel("Start routine $LONG_ROUTINE_NAME").getUnclippedBoundsInRoot()
        assertTrue("name ends at ${name.right}, Start begins at ${start.left}", name.right <= start.left)
    }

    // Added beyond the RN suite.
    @Test
    fun `shows the load error when the database cannot be read`() {
        show(AppServices { throw IllegalStateException("db unavailable") })

        rule.waitForText("Could not load routines.")
        rule.byLabel("Start Empty Workout").assertIsDisplayed()
    }

    @Test
    fun `lists saved routines with exercise counts and names`() {
        runBlocking {
            db.store.seedRoutine("Meta Routine", null, BENCH_ID to listOf(weightRepsSet(100.0, 5)), SQUAT_ID to emptyList())
        }
        show()

        rule.waitForText("Meta Routine")
        rule.onNode(hasText("2 exercises · $BENCH_NAME, $SQUAT_NAME")).assertExists()
        assertNull(created.firstOrNull())
    }
}
