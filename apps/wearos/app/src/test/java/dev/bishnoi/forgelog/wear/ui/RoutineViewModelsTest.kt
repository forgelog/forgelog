package dev.bishnoi.forgelog.wear.ui

import dev.bishnoi.forgelog.wear.data.WearRepositoryTestFixture
import dev.bishnoi.forgelog.wear.data.sampleRoutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class RoutineViewModelsTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fixture: WearRepositoryTestFixture

    @Before
    fun setUp() {
        fixture = WearRepositoryTestFixture(listOf("w1", "we1", "s1", "s2", "we2", "s3"))
    }

    @After
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun `routine list exposes exercise counts and active workout`() = runBlocking {
        fixture.seedReferenceState()
        fixture.workouts.startWorkout("r1")
        val viewModel = RoutineListViewModel(fixture.references, fixture.workouts) { true }

        val routine = withTimeout(5_000) { viewModel.routines.first { it.isNotEmpty() } }.single()
        val active = withTimeout(5_000) { viewModel.activeWorkout.first { it != null } }

        assertEquals(RoutineListItem("r1", "Push Day", 2), routine)
        assertEquals(ActiveWorkoutListItem("w1", "Push Day", "2026-07-23T10:00:00Z"), active)
    }

    @Test
    fun `request sync reports sending then synced only when the sync call confirms`() = runBlocking {
        val syncResult = CompletableDeferred<Boolean>()
        val viewModel = RoutineListViewModel(fixture.references, fixture.workouts) { syncResult.await() }

        viewModel.requestSync()
        assertEquals(SyncRequestState.SENDING, viewModel.syncRequestState.value)

        syncResult.complete(true)
        assertEquals(
            SyncRequestState.SYNCED,
            withTimeout(5_000) { viewModel.syncRequestState.first { it == SyncRequestState.SYNCED } },
        )
    }

    @Test
    fun `a sync that is not confirmed shows as failed`() = runBlocking {
        val viewModel = RoutineListViewModel(fixture.references, fixture.workouts) { false }

        viewModel.requestSync()

        assertEquals(
            SyncRequestState.FAILED,
            withTimeout(5_000) { viewModel.syncRequestState.first { it == SyncRequestState.FAILED } },
        )
    }

    @Test
    fun `last synced time and workouts waiting for the phone are exposed`() = runBlocking {
        fixture.seedReferenceState()
        fixture.workouts.startWorkout("r1")
        fixture.workouts.finishWorkout("w1")
        val viewModel = RoutineListViewModel(fixture.references, fixture.workouts) { true }

        val lastSynced = withTimeout(5_000) { viewModel.lastSyncedAtMs.first { it != null } }
        val waiting = withTimeout(5_000) { viewModel.waitingForPhone.first { it > 0 } }

        assertEquals(fixture.clock.get().toEpochMilli(), lastSynced)
        assertEquals(1, waiting)
    }

    @Test
    fun `no routine list requests sync on home entry`() = runBlocking {
        var requests = 0
        val viewModel = RoutineListViewModel(fixture.references, fixture.workouts) {
            requests += 1
            true
        }

        viewModel.requestSyncIfNeeded()

        withTimeout(5_000) { viewModel.syncRequestState.first { it == SyncRequestState.SYNCED } }
        assertEquals(1, requests)
    }

    @Test
    fun `corrupt workout state is surfaced and blocks routine starts`() = runBlocking {
        fixture.close()
        fixture = WearRepositoryTestFixture(workoutFileContents = "not-json")
        fixture.seedReferenceState()
        val viewModel = RoutineListViewModel(fixture.references, fixture.workouts) { true }

        assertEquals(true, withTimeout(5_000) { viewModel.workoutStorageError.first { it } })
        assertEquals(null, viewModel.activeWorkout.value)

        val error = runCatching { fixture.workouts.startWorkout("r1") }.exceptionOrNull()
        assertEquals(true, error != null)
    }

    @Test
    fun `routine detail disables start when workout state is corrupt`() = runBlocking {
        fixture.close()
        fixture = WearRepositoryTestFixture(workoutFileContents = "not-json")
        fixture.seedReferenceState()
        val viewModel = RoutineDetailViewModel(fixture.references, fixture.workouts, "r1")
        val state = withTimeout(5_000) { viewModel.uiState.first { it.workoutStorageError } }
        var started = false

        viewModel.startWorkout { started = true }

        assertEquals(true, state.workoutStorageError)
        assertEquals(false, started)
    }

    @Test
    fun `routine detail opens existing workout instead of starting another`() = runBlocking {
        fixture.seedReferenceState()
        fixture.workouts.startWorkout("r1")
        val secondRoutine = sampleRoutine("r2")
        fixture.seedReferenceState(listOf(secondRoutine))
        val viewModel = RoutineDetailViewModel(fixture.references, fixture.workouts, "r2")
        val openedWorkoutId = CompletableDeferred<String>()

        viewModel.startWorkout { openedWorkoutId.complete(it) }

        assertEquals("w1", withTimeout(5_000) { openedWorkoutId.await() })
        assertEquals("w1", fixture.workouts.currentActiveWorkout()?.id)
    }
}
