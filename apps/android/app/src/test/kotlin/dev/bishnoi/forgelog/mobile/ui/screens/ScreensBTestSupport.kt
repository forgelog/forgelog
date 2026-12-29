package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.bishnoi.forgelog.core.db.ExerciseFilters
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeModeStore
import java.time.Instant
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Hosts [content] with services and the theme, as `ForgeLogApp` does. */
internal fun ComposeContentTestRule.setScreen(
    services: AppServices,
    themeStore: ThemeModeStore = FakeThemeStore,
    content: @Composable () -> Unit,
) {
    setContent {
        CompositionLocalProvider(LocalAppServices provides services) {
            ForgeTheme(themeStore, content)
        }
    }
}

/**
 * Polls [condition] until it holds, idling the main looper and the compose clock between polls.
 * (`waitUntil` alone does not run main-thread callbacks that database threads post back, so
 * conditions that depend on a screen coroutine finishing would never become true.)
 */
internal fun ComposeContentTestRule.awaitUntil(timeoutMillis: Long = 20_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    while (!condition()) {
        check(System.currentTimeMillis() < deadline) { "Condition still not satisfied after $timeoutMillis ms" }
        waitForIdle()
        Thread.sleep(10)
    }
}

internal fun ComposeContentTestRule.waitForText(text: String, timeoutMillis: Long = 10_000) =
    awaitUntil(timeoutMillis) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

internal fun ComposeContentTestRule.waitForLabel(label: String, timeoutMillis: Long = 10_000) =
    awaitUntil(timeoutMillis) { onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }

internal fun ComposeContentTestRule.waitForTag(tag: String, timeoutMillis: Long = 10_000) =
    awaitUntil(timeoutMillis) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

internal fun ComposeContentTestRule.waitForNoLabel(label: String, timeoutMillis: Long = 10_000) =
    awaitUntil(timeoutMillis) { onAllNodesWithContentDescription(label).fetchSemanticsNodes().isEmpty() }

internal fun ComposeContentTestRule.countText(text: String): Int = onAllNodesWithText(text).fetchSemanticsNodes().size

internal fun ComposeContentTestRule.countLabel(label: String): Int =
    onAllNodesWithContentDescription(label).fetchSemanticsNodes().size

internal fun ComposeContentTestRule.clickLabel(label: String): SemanticsNodeInteraction =
    onNodeWithContentDescription(label).also { it.performClick() }

/** Services whose database access always fails, like RN's dropped table or rejected promise. */
internal fun failingServices(): AppServices = AppServices { error("database unavailable") }

internal class FinishedWorkout(val id: String, val exerciseId: String, val setId: String)

/**
 * A completed workout with one bench-press set, written through the same replica path the app
 * uses, with explicit timestamps (the RN fixture used `setWorkoutTimestamps`).
 */
internal suspend fun MobileStore.finishedBenchWorkout(
    name: String,
    startedAt: Instant = Instant.parse("2026-07-11T09:00:00.000Z"),
    endedAt: Instant = startedAt.plusSeconds(65 * 60),
    weight: Double = 100.0,
    reps: Int = 5,
): FinishedWorkout {
    val bench = exercises.list(ExerciseFilters(search = "Barbell Bench Press - Medium Grip"))
        .first { it.name == "Barbell Bench Press - Medium Grip" }
    val startMs = startedAt.toEpochMilli()
    return runInTransaction { tx ->
        val workout = tx.workoutReplicas.start(name = name, nowMs = startMs)
        val exercise = tx.workoutReplicas.addExercise(workout.id, bench.id, startMs + 1)
        val set = tx.workoutReplicas.addSet(exercise.id, SetType.NORMAL, startMs + 2)
        tx.workoutReplicas.updateSetValues(
            set.id,
            LoggedSetValueUpdate(weight = Opt.Of(weight), reps = Opt.Of(reps)),
            startMs + 3,
        )
        tx.workoutReplicas.setSetCompletion(set.id, true, startMs + 4)
        tx.workoutReplicas.finish(workout.id, endedAt.toEpochMilli())
        tx.records.replaceCurrentForExercise(bench.id)
        FinishedWorkout(workout.id, bench.id, set.id)
    }
}

internal fun ComposeContentTestRule.onAllNodesWithTextCount(text: String): Int = countText(text)

internal fun ComposeContentTestRule.onNodeWithTextClick(text: String) {
    onNodeWithText(text).performClick()
}

internal fun ComposeContentTestRule.onAllNodesWithTextContaining(text: String) =
    onAllNodesWithText(text, substring = true).fetchSemanticsNodes()

/**
 * Reads the database without blocking the test's main thread. A screen coroutine may be waiting to
 * resume on that thread while holding the database, so a blocking read there can deadlock; this
 * reads on another thread and lets the main thread idle until the result is in.
 */
internal fun <T> ComposeContentTestRule.dbRead(timeoutMillis: Long = 10_000, read: suspend () -> T): T {
    val result = java.util.concurrent.atomic.AtomicReference<Result<T>?>(null)
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
    scope.launch { result.set(runCatching { read() }) }
    try {
        awaitUntil(timeoutMillis) { result.get() != null }
    } finally {
        scope.cancel()
    }
    return result.get()!!.getOrThrow()
}

/** Waits until [read] (re-run on every poll, off the main thread) satisfies [until]. */
internal fun <T> ComposeContentTestRule.waitForDb(timeoutMillis: Long = 10_000, read: suspend () -> T, until: (T) -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    while (true) {
        val value = dbRead(timeoutMillis) { read() }
        if (until(value)) return
        check(System.currentTimeMillis() < deadline) { "Timed out waiting for the database; last value: $value" }
        waitForIdle()
        Thread.sleep(20)
    }
}
