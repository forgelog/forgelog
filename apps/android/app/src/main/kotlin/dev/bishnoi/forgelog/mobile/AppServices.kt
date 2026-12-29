package dev.bishnoi.forgelog.mobile

import androidx.compose.runtime.staticCompositionLocalOf
import dev.bishnoi.forgelog.core.application.ActiveWorkoutUseCases
import dev.bishnoi.forgelog.core.application.CompletedWorkoutHistoryUseCases
import dev.bishnoi.forgelog.core.application.ProfileUseCases
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.sync.WorkoutMailboxSignal

/**
 * What screens use to reach data. Opening the database is asynchronous, so every accessor
 * suspends until it is ready and rethrows if opening failed, like awaiting `getDb()` in the
 * React Native app.
 */
class AppServices(private val openStore: suspend () -> MobileStore) {
    val mailboxSignal = WorkoutMailboxSignal()

    suspend fun store(): MobileStore = openStore()

    suspend fun activeWorkout() = ActiveWorkoutUseCases(openStore(), mailboxSignal)

    suspend fun workoutHistory() = CompletedWorkoutHistoryUseCases(openStore())

    suspend fun profile() = ProfileUseCases(openStore())
}

val LocalAppServices = staticCompositionLocalOf<AppServices> { error("AppServices not provided") }
