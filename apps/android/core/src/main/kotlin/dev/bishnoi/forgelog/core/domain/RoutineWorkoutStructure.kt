package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.core.model.RoutineExerciseDetail
import dev.bishnoi.forgelog.core.model.RoutineSet
import dev.bishnoi.forgelog.core.model.SourceRef
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.model.WorkoutExerciseDetail
import dev.bishnoi.forgelog.core.util.jsLocaleCompare

enum class RoutineStructureChangeKind(val wire: String, val label: String) {
    EXERCISES_ADDED_OR_REMOVED("exercises-added-or-removed", "Exercises were added or removed"),
    EXERCISE_ORDER("exercise-order", "Exercise order changed"),
    SETS_ADDED_OR_REMOVED("sets-added-or-removed", "Sets were added or removed"),
    SET_TYPE_OR_ORDER("set-type-or-order", "Set types or order changed"),
    SUPERSET_GROUPING("superset-grouping", "Superset grouping changed"),
}

data class RoutineStructureChange(
    val kind: RoutineStructureChangeKind,
    val label: String,
)

/** Same shape as [SaveReadyRoutineDraft]: a routine ready to be persisted. */
typealias RoutineStructureDraft = SaveReadyRoutineDraft

/** The id carried by a [SourceRef] when JS would see a truthy string (non-empty), else null. */
private fun SourceRef.truthyId(): String? = (this as? SourceRef.Id)?.value?.takeIf { it.isNotEmpty() }

private fun SourceRef.isNull(): Boolean = this == SourceRef.None

private fun SourceRef.hasKey(): Boolean = this != SourceRef.Absent

private fun SourceRef.idOrEmpty(): String = (this as? SourceRef.Id)?.value ?: ""

fun findRoutineStructureChanges(routine: RoutineDetail, workout: WorkoutDetail): List<RoutineStructureChange> {
    val kinds = HashSet<RoutineStructureChangeKind>()
    val routineExerciseKeys = occurrenceKeys(routine.exercises) { it.exerciseId }
    val workoutExerciseKeys = occurrenceKeys(workout.exercises) { it.exerciseId }
    val hasExerciseOrigins = workout.exercises.all { it.sourceRoutineExercise.hasKey() }
    val routineExercisesById = HashMap<String, RoutineExerciseDetail>()
    for (exercise in routine.exercises) routineExercisesById[exercise.id] = exercise
    val sourcedExerciseIds = workout.exercises.flatMap { exercise ->
        val id = exercise.sourceRoutineExercise.truthyId()
        if (id != null && routineExercisesById.containsKey(id)) listOf(id) else emptyList()
    }
    val hasExplicitlyNewExercise =
        hasExerciseOrigins && workout.exercises.any { it.sourceRoutineExercise.isNull() }
    val hasReliableExerciseOrigins =
        hasExerciseOrigins &&
            workout.exercises.all { exercise ->
                val id = exercise.sourceRoutineExercise.truthyId()
                id != null && routineExercisesById.containsKey(id)
            } && sourcedExerciseIds.toSet().size == sourcedExerciseIds.size
    val exerciseMembershipChanged = hasExerciseMembershipChange(
        hasExplicitlyNewExercise = hasExplicitlyNewExercise,
        hasReliableExerciseOrigins = hasReliableExerciseOrigins,
        routineExerciseIds = routine.exercises.map { it.id },
        sourcedExerciseIds = sourcedExerciseIds,
        routineExerciseKeys = routineExerciseKeys,
        workoutExerciseKeys = workoutExerciseKeys,
    )
    val exerciseOrderChanged = if (hasReliableExerciseOrigins) {
        !sameArray(routine.exercises.map { it.id }, sourcedExerciseIds)
    } else {
        !sameArray(routineExerciseKeys, workoutExerciseKeys)
    }

    if (exerciseMembershipChanged) {
        kinds.add(RoutineStructureChangeKind.EXERCISES_ADDED_OR_REMOVED)
    } else if (exerciseOrderChanged) {
        kinds.add(RoutineStructureChangeKind.EXERCISE_ORDER)
    }

    val routineByOccurrence = HashMap<String, RoutineExerciseDetail>()
    routineExerciseKeys.forEachIndexed { index, key -> routineByOccurrence[key] = routine.exercises[index] }
    workoutExerciseKeys.forEachIndexed { workoutIndex, key ->
        val workoutExercise = workout.exercises[workoutIndex]
        val routineExercise = comparableRoutineExercise(
            workoutExercise = workoutExercise,
            hasReliableExerciseOrigins = hasReliableExerciseOrigins,
            routineExercisesById = routineExercisesById,
            routineByOccurrence = routineByOccurrence,
            occurrenceKey = key,
        ) ?: return@forEachIndexed
        if (hasSetMembershipChange(routineExercise.sets, workoutExercise.sets)) {
            kinds.add(RoutineStructureChangeKind.SETS_ADDED_OR_REMOVED)
        }
        if (hasSetTypeOrOrderChange(routineExercise.sets, workoutExercise.sets)) {
            kinds.add(RoutineStructureChangeKind.SET_TYPE_OR_ORDER)
        }
    }

    val supersetKeys = supersetIdentityKeys(routine.exercises, workout.exercises, routineExercisesById)
    val routineSupersetGroups = supersetGroups(routine.exercises.map { it.supersetGroupId }, supersetKeys.routine)
    val workoutSupersetGroups = supersetGroups(workout.exercises.map { it.supersetGroupId }, supersetKeys.workout)
    if (!sameNestedArray(routineSupersetGroups, workoutSupersetGroups)) {
        kinds.add(RoutineStructureChangeKind.SUPERSET_GROUPING)
    }

    return RoutineStructureChangeKind.entries
        .filter { it in kinds }
        .map { RoutineStructureChange(it, it.label) }
}

private fun hasExerciseMembershipChange(
    hasExplicitlyNewExercise: Boolean,
    hasReliableExerciseOrigins: Boolean,
    routineExerciseIds: List<String>,
    sourcedExerciseIds: List<String>,
    routineExerciseKeys: List<String>,
    workoutExerciseKeys: List<String>,
): Boolean {
    if (hasExplicitlyNewExercise) return true
    if (hasReliableExerciseOrigins) {
        return routineExerciseIds.any { it !in sourcedExerciseIds }
    }
    return !sameMultiset(routineExerciseKeys, workoutExerciseKeys)
}

private fun comparableRoutineExercise(
    workoutExercise: WorkoutExerciseDetail,
    hasReliableExerciseOrigins: Boolean,
    routineExercisesById: Map<String, RoutineExerciseDetail>,
    routineByOccurrence: Map<String, RoutineExerciseDetail>,
    occurrenceKey: String,
): RoutineExerciseDetail? {
    if (workoutExercise.sourceRoutineExercise.isNull()) return null
    if (hasReliableExerciseOrigins) {
        return routineExercisesById[workoutExercise.sourceRoutineExercise.idOrEmpty()]
    }
    return routineByOccurrence[occurrenceKey]
}

private fun hasSetMembershipChange(routineSets: List<RoutineSet>, workoutSets: List<LoggedSet>): Boolean {
    val hasSetOrigins = workoutSets.all { it.sourceRoutineSet.hasKey() }
    if (!hasSetOrigins) return routineSets.size != workoutSets.size

    val routineSetIds = routineSets.map { it.id }.toSet()
    if (workoutSets.any { it.sourceRoutineSet.isNull() }) return true
    val sourcedSetIds = workoutSets.flatMap { set ->
        val id = set.sourceRoutineSet.truthyId()
        if (id != null && id in routineSetIds) listOf(id) else emptyList()
    }
    val hasReliableSetOrigins = workoutSets.all { set ->
        val id = set.sourceRoutineSet.truthyId()
        id != null && id in routineSetIds
    } && sourcedSetIds.toSet().size == sourcedSetIds.size
    if (!hasReliableSetOrigins) return routineSets.size != workoutSets.size
    return sourcedSetIds.size != workoutSets.size || routineSets.any { it.id !in sourcedSetIds }
}

/** What an updated/new routine is built from: an existing routine to update, or a new name. */
sealed interface RoutineDraftTarget {
    data class ExistingRoutine(val routine: RoutineDetail) : RoutineDraftTarget

    data class NewRoutine(val name: String) : RoutineDraftTarget
}

fun buildRoutineDraftFromWorkout(workout: WorkoutDetail, target: RoutineDraftTarget): RoutineStructureDraft {
    val existingRoutine = (target as? RoutineDraftTarget.ExistingRoutine)?.routine
    val usedRoutineExerciseIds = HashSet<String>()

    return SaveReadyRoutineDraft(
        routineId = existingRoutine?.id,
        name = existingRoutine?.name ?: (target as? RoutineDraftTarget.NewRoutine)?.name ?: "",
        notes = existingRoutine?.notes,
        exercises = workout.exercises.map { workoutExercise ->
            val routineExercise = existingRoutine?.let {
                matchRoutineExercise(it.exercises, workoutExercise, usedRoutineExerciseIds)
            }
            if (routineExercise != null) usedRoutineExerciseIds.add(routineExercise.id)
            val usedRoutineSetIds = HashSet<String>()

            SaveReadyRoutineExercise(
                exerciseId = workoutExercise.exerciseId,
                supersetGroupId = workoutExercise.supersetGroupId,
                exerciseType = workoutExercise.exerciseType,
                notes = routineExercise?.notes,
                sets = workoutExercise.sets.map { workoutSet ->
                    val routineSet = routineExercise?.let {
                        matchRoutineSet(it.sets, workoutSet, usedRoutineSetIds)
                    }
                    if (routineSet != null) usedRoutineSetIds.add(routineSet.id)
                    SaveReadyRoutineSet(
                        setType = workoutSet.setType,
                        targetWeight = routineSet?.targetWeight,
                        targetReps = routineSet?.targetReps,
                        targetDurationSeconds = routineSet?.targetDurationSeconds,
                        targetDistanceMeters = routineSet?.targetDistanceMeters,
                    )
                },
            )
        },
    )
}

private fun hasSetTypeOrOrderChange(routineSets: List<RoutineSet>, workoutSets: List<LoggedSet>): Boolean {
    val routineById = HashMap<String, RoutineSet>()
    for (set in routineSets) routineById[set.id] = set
    val sourcedWorkoutSets = workoutSets.mapNotNull { set ->
        val id = set.sourceRoutineSet.truthyId()
        if (id != null && routineById.containsKey(id)) set to id else null
    }

    if (sourcedWorkoutSets.isNotEmpty()) {
        if (sourcedWorkoutSets.any { (set, id) -> routineById[id]?.setType != set.setType }) {
            return true
        }
        val sourcedIds = sourcedWorkoutSets.map { it.second }
        val retainedRoutineOrder = routineSets
            .filter { set -> sourcedIds.any { it == set.id } }
            .map { it.id }
        return !sameArray(retainedRoutineOrder, sourcedIds)
    }

    if (routineSets.size != workoutSets.size) return false
    return !sameArray(routineSets.map { it.setType }, workoutSets.map { it.setType })
}

private fun matchRoutineExercise(
    routineExercises: List<RoutineExerciseDetail>,
    workoutExercise: WorkoutExerciseDetail,
    usedIds: Set<String>,
): RoutineExerciseDetail? {
    if (workoutExercise.sourceRoutineExercise.isNull()) return null
    val candidates = routineExercises.filter { it.id !in usedIds }
    val sourceId = (workoutExercise.sourceRoutineExercise as? SourceRef.Id)?.value
    return candidates.firstOrNull { sourceId != null && it.id == sourceId }
        ?: candidates.firstOrNull {
            it.exerciseId == workoutExercise.exerciseId && it.position == workoutExercise.position
        }
        ?: candidates.firstOrNull { it.exerciseId == workoutExercise.exerciseId }
}

private fun matchRoutineSet(
    routineSets: List<RoutineSet>,
    workoutSet: LoggedSet,
    usedIds: Set<String>,
): RoutineSet? {
    if (workoutSet.sourceRoutineSet.isNull()) return null
    val candidates = routineSets.filter { it.id !in usedIds }
    val sourceId = (workoutSet.sourceRoutineSet as? SourceRef.Id)?.value
    return candidates.firstOrNull { sourceId != null && it.id == sourceId }
        ?: candidates.firstOrNull { it.position == workoutSet.position }
}

private fun <T> occurrenceKeys(values: List<T>, keyOf: (T) -> String): List<String> {
    val occurrences = HashMap<String, Int>()
    return values.map { value ->
        val base = keyOf(value)
        val occurrence = occurrences[base] ?: 0
        occurrences[base] = occurrence + 1
        "$base#$occurrence"
    }
}

private class SupersetKeys(val routine: List<String>, val workout: List<String>)

private fun supersetIdentityKeys(
    routineExercises: List<RoutineExerciseDetail>,
    workoutExercises: List<WorkoutExerciseDetail>,
    routineExercisesById: Map<String, RoutineExerciseDetail>,
): SupersetKeys {
    val hasValidOrigin = workoutExercises.any { exercise ->
        val id = exercise.sourceRoutineExercise.truthyId()
        id != null && routineExercisesById.containsKey(id)
    }
    if (!hasValidOrigin) {
        return SupersetKeys(
            routine = occurrenceKeys(routineExercises) { it.exerciseId },
            workout = occurrenceKeys(workoutExercises) { it.exerciseId },
        )
    }

    val usedSourceIds = HashSet<String>()
    val fallbackKeys = occurrenceKeys(workoutExercises) { it.exerciseId }
    return SupersetKeys(
        routine = routineExercises.map { "source:${it.id}" },
        workout = workoutExercises.mapIndexed { index, exercise ->
            val sourceId = exercise.sourceRoutineExercise.truthyId()
            if (sourceId != null && routineExercisesById.containsKey(sourceId) && sourceId !in usedSourceIds) {
                usedSourceIds.add(sourceId)
                "source:$sourceId"
            } else {
                "workout:${fallbackKeys[index]}"
            }
        },
    )
}

private fun supersetGroups(groupIds: List<String?>, keys: List<String>): List<List<String>> {
    val groups = LinkedHashMap<String, MutableList<String>>()
    groupIds.forEachIndexed { index, groupId ->
        if (groupId.isNullOrEmpty()) return@forEachIndexed
        groups.getOrPut(groupId) { ArrayList() }.add(keys[index])
    }
    return groups.values
        .map { members -> members.sortedWith(::compareStrings) }
        .sortedWith(::compareArrays)
}

private fun sameMultiset(left: List<String>, right: List<String>): Boolean =
    sameArray(left.sortedWith(::compareStrings), right.sortedWith(::compareStrings))

private fun <T> sameArray(left: List<T>, right: List<T>): Boolean =
    left.size == right.size && left.indices.all { left[it] == right[it] }

private fun sameNestedArray(left: List<List<String>>, right: List<List<String>>): Boolean =
    left.size == right.size && left.indices.all { sameArray(left[it], right.getOrElse(it) { emptyList() }) }

private fun compareArrays(left: List<String>, right: List<String>): Int =
    jsLocaleCompare(left.joinToString("\u0000"), right.joinToString("\u0000"))

private fun compareStrings(left: String, right: String): Int = jsLocaleCompare(left, right)
