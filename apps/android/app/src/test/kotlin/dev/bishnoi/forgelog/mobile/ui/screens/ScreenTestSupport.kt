package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dev.bishnoi.forgelog.core.db.ExerciseFilters
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.FakeThemeStore
import dev.bishnoi.forgelog.mobile.ui.components.testTagsAsResourceIds
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicLong

/**
 * A clock that moves forward a minute every time it is read, so rows created one after another
 * always have increasing timestamps (the RN tests set `started_at` by hand for the same reason).
 */
internal class SteppingClock : Clock() {
    private val next = AtomicLong(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)

    override fun getZone() = ZoneOffset.UTC

    override fun withZone(zone: java.time.ZoneId?): Clock = this

    override fun instant(): Instant = Instant.ofEpochMilli(next.getAndAdd(60_000L))
}

/** The shared screen host: real services, no network images, theme and resource ids as in the app. */
@Composable
internal fun ScreenHost(services: AppServices, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalAppServices provides services,
        LocalExerciseImageLoader provides NoExerciseImages,
    ) {
        ForgeTheme(FakeThemeStore) {
            Box(Modifier.testTagsAsResourceIds()) { content() }
        }
    }
}

internal suspend fun MobileStore.exerciseNamed(name: String): Exercise =
    exercises.list(ExerciseFilters(search = name)).first { it.name == name }

private const val WAIT_MS = 10_000L

@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) =
    waitUntilAtLeastOneExists(hasText(text, substring = substring), WAIT_MS)

@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.waitForTag(tag: String) = waitUntilAtLeastOneExists(hasTestTag(tag), WAIT_MS)

@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.waitForDescription(description: String) =
    waitUntilAtLeastOneExists(hasContentDescription(description), WAIT_MS)

@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.waitUntilGone(matcher: androidx.compose.ui.test.SemanticsMatcher) =
    waitUntilDoesNotExist(matcher, WAIT_MS)

/** Polls [condition], letting the main looper run between polls (work that only posts to it makes no frame). */
internal fun ComposeTestRule.waitFor(condition: () -> Boolean) = waitUntil(WAIT_MS) {
    waitForIdle()
    condition()
}

internal fun ComposeTestRule.textExists(text: String, substring: Boolean = false): Boolean =
    onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

internal fun ComposeTestRule.tagExists(tag: String): Boolean = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

internal fun ComposeTestRule.descriptionExists(description: String): Boolean =
    onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

internal fun ComposeTestRule.byText(text: String): SemanticsNodeInteraction = onNodeWithText(text)

internal fun ComposeTestRule.byTag(tag: String): SemanticsNodeInteraction = onNodeWithTag(tag)

internal fun ComposeTestRule.byDescription(description: String): SemanticsNodeInteraction =
    onNodeWithContentDescription(description)

/**
 * Keeps the database's single connection busy (an open transaction) until [release], so writes
 * made meanwhile stay queued: it makes "pending persistence" observable.
 */
internal class DatabaseHold(store: MobileStore) {
    private val release = CompletableDeferred<Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        val held = CompletableDeferred<Unit>()
        scope.launch {
            store.runInTransaction {
                held.complete(Unit)
                release.await()
            }
        }
        onWorker { held.await() }
    }

    fun release() {
        release.complete(Unit)
    }
}

/**
 * Runs suspend DB work on a worker thread while the main looper keeps idling, so a screen that is
 * showing can still resume its own coroutines. Never blocks the main thread on DB work.
 */
fun <T> onWorker(timeoutMs: Long = 60_000, block: suspend () -> T): T {
    if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
        return kotlinx.coroutines.runBlocking { block() }
    }
    val future = java.util.concurrent.CompletableFuture<Result<T>>()
    val thread = Thread { future.complete(runCatching { kotlinx.coroutines.runBlocking { block() } }) }
    thread.isDaemon = true
    thread.start()
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!future.isDone) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        check(System.currentTimeMillis() < deadline) { "worker did not finish within ${timeoutMs}ms" }
        Thread.sleep(2)
    }
    return future.get().getOrThrow()
}
