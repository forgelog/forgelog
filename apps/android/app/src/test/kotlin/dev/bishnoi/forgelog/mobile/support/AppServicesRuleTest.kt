package dev.bishnoi.forgelog.mobile.support

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppServicesRuleTest {
    @get:Rule val app = AppServicesRule()

    @Test
    fun `screen tests can use the real database`() = runBlocking {
        val workout = app.services.activeWorkout().startOrResumeWorkout().workout
        assertEquals(workout.id, app.store.workouts.getActive()?.id)
        assertNotNull(app.store.exercises.listMuscleGroups().firstOrNull())
    }
}
