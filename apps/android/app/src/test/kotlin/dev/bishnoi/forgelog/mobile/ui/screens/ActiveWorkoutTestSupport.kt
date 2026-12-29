package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.Workout
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.model.WorkoutExercise
import dev.bishnoi.forgelog.mobile.support.AppServicesRule

/** Arranges and inspects workouts through the same use cases the screen uses. */
internal class WorkoutFixtures(private val app: AppServicesRule) {
    val bench: String = "Barbell Bench Press - Medium Grip"
    val squat: String = "Barbell Squat"

    fun exerciseId(name: String): String = onWorker { app.store.exerciseNamed(name).id }

    fun start(name: String? = null, routineId: String? = null, nowMs: Long? = null): Workout = onWorker {
        app.store.runInTransaction { it.workoutReplicas.start(routineId = routineId, name = name, nowMs = nowMs) }
    }

    fun addExercise(workoutId: String, exerciseName: String): WorkoutExercise = onWorker {
        app.services.activeWorkout().addExerciseToWorkout(workoutId, exerciseId(exerciseName))
    }

    fun addSet(workoutExerciseId: String): LoggedSet = onWorker {
        app.services.activeWorkout().addSetToWorkout(workoutExerciseId)
    }

    fun setValues(setId: String, weight: Double? = null, reps: Int? = null) = onWorker {
        app.services.activeWorkout().updateSetAndRecomputeRecords(
            setId,
            "",
            LoggedSetValueUpdate(
                weight = if (weight != null) Opt.Of(weight) else Opt.Unset,
                reps = if (reps != null) Opt.Of(reps) else Opt.Unset,
            ),
        )
    }

    fun complete(setId: String) = onWorker { app.services.activeWorkout().completeSet(setId, "") }

    fun finish(workoutId: String) = onWorker {
        app.services.activeWorkout().finishWorkoutWithRoutineAction(
            workoutId,
            dev.bishnoi.forgelog.core.application.WorkoutFinishAction.FinishOnly,
        )
    }

    fun detail(workoutId: String): WorkoutDetail? = onWorker { app.store.workouts.getDetail(workoutId) }

    /** A workout with one exercise and one empty set; returns (workout id, set id). */
    fun workoutWithSet(name: String, exerciseName: String = bench): Pair<String, String> {
        val workout = start(name)
        val exercise = addExercise(workout.id, exerciseName)
        return workout.id to addSet(exercise.id).id
    }
}

private val NameTag = Regex("workout-exercise-\\d+-name")

/** The exercise names on screen in list order (RN: the `workout-exercise-N-name` nodes). */
internal fun ComposeTestRule.exerciseNamesOnScreen(): List<String> {
    val nodes: SemanticsNodeInteractionCollection = onAllNodes(
        SemanticsMatcher("has an exercise name tag") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.let(NameTag::matches) == true
        },
    )
    return nodes.fetchSemanticsNodes()
        .sortedBy { it.config[SemanticsProperties.TestTag].filter(Char::isDigit).toInt() }
        .map { it.config[SemanticsProperties.Text].joinToString("") { text -> text.text } }
}

/** The text layout of the node with [tag]: used to check ellipsis (RN `numberOfLines`). */
internal fun ComposeTestRule.textLayoutOf(tag: String): TextLayoutResult {
    val node = byTag(tag).fetchSemanticsNode()
    val results = mutableListOf<TextLayoutResult>()
    node.config[SemanticsActions.GetTextLayoutResult].action!!(results)
    return results.single()
}
