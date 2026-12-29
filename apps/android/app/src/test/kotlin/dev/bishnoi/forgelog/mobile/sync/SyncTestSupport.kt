package dev.bishnoi.forgelog.mobile.sync

import android.app.Application
import dev.bishnoi.forgelog.mobile.AppContainer
import dev.bishnoi.forgelog.mobile.ForgeLogApplication
import dev.bishnoi.forgelog.sync.NewExercise
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.startWorkout

/** Application whose Data Layer is in memory instead of Play Services. */
class SyncTestApplication : ForgeLogApplication() {
    internal val layer = FakeDataLayer()
    private val items = DataLayerItems(lazyOf<DataLayer>(layer))

    override fun createContainer() = AppContainer(this, DataLayerPeerTransport(items), DataLayerReferenceSink(items))
}

internal val Application.layer get() = (this as SyncTestApplication).layer

internal const val WATCH_NODE = "watch-node"

/** A watch workout with one exercise on a catalog exercise the phone knows (the seeded bench press). */
internal fun watchWorkout(id: String = "w1", exerciseId: String, exerciseType: String, startedAtMs: Long = 1_000): WorkoutRecord = startWorkout(
    workoutId = id,
    startedAtMs = startedAtMs,
    writer = Writer.WATCH,
    name = "Push Day",
    exercises = listOf(
        NewExercise(
            id = "e-$id",
            exerciseId = exerciseId,
            exerciseName = "Bench",
            exerciseType = exerciseType,
            sets = listOf(NewSet(id = "s-$id-0", weight = 100.0, reps = 5)),
        ),
    ),
)

internal fun offline() = java.io.IOException("offline")
