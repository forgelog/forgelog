package dev.bishnoi.forgelog.mobile.ui.model

import androidx.compose.runtime.Immutable
import dev.bishnoi.forgelog.core.domain.RoutineStructureChange

/**
 * UI-facing copies of `WorkoutFinishPlan` / `WorkoutFinishAction` from `application/activeWorkout.ts`.
 * The application layer (DB port) should adopt or replace these when it lands.
 */
@Immutable
sealed interface WorkoutFinishPlan {
    data class Freestyle(val suggestedName: String) : WorkoutFinishPlan

    data class RoutineUnchanged(val routineName: String) : WorkoutFinishPlan

    data class RoutineUpdateUnavailable(val routineName: String) : WorkoutFinishPlan

    data class RoutineChanged(val routineName: String, val changes: List<RoutineStructureChange>) : WorkoutFinishPlan
}

@Immutable
sealed interface WorkoutFinishAction {
    data object FinishOnly : WorkoutFinishAction

    data class CreateRoutine(val name: String) : WorkoutFinishAction

    data object UpdateRoutine : WorkoutFinishAction
}
