package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.bishnoi.forgelog.mobile.AppServices
import dev.bishnoi.forgelog.mobile.support.AppServicesRule
import org.junit.Rule

/** Hosts [ActiveWorkoutScreen] on its own (no navigation) and records what it asks the app to do. */
abstract class ActiveWorkoutScreenTestBase {
    @get:Rule val app = AppServicesRule(SteppingClock())
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    internal val fixtures by lazy { WorkoutFixtures(app) }

    /** The route's `pickedExerciseId`; tests set it like the library does. */
    var picked by mutableStateOf<String?>(null)
    var consumePick = true

    var backs = 0
    var popsToTop = 0
    var addExerciseRequests = 0
    val openedDetails = mutableListOf<String>()

    internal fun show(workoutId: String, services: AppServices = app.services) {
        rule.setContent { Host(workoutId, services) }
    }

    @androidx.compose.runtime.Composable
    internal fun Host(workoutId: String, services: AppServices) {
        ScreenHost(services) {
            ActiveWorkoutScreen(
                workoutId = workoutId,
                pickedExerciseId = picked,
                onBack = { backs++ },
                onPopToTop = { popsToTop++ },
                onPickExercise = { addExerciseRequests++ },
                onOpenExerciseDetail = { openedDetails += it },
                onPickedExerciseConsumed = { if (consumePick) picked = null },
            )
        }
    }
}
