package dev.bishnoi.forgelog.sync

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Merges two copies of the same workout. Commutative, associative and idempotent for records that
 * follow the spec; see [settleSetIds] for the one deliberate exception (malformed peers).
 *
 * A workout started twice under one id (should not happen) keeps the lower `startedAtMs`, so the
 * function stays total.
 */
fun merge(a: WorkoutRecord, b: WorkoutRecord): WorkoutRecord {
    require(a.workoutId == b.workoutId) { "Cannot merge different workouts: ${a.workoutId} and ${b.workoutId}" }
    return WorkoutRecord(
        workoutId = a.workoutId,
        startedAtMs = minOf(a.startedAtMs, b.startedAtMs),
        lifecycle = mergeLifecycle(a.lifecycle, b.lifecycle),
        fields = WorkoutFields(
            routineId = pick(a.fields.routineId, b.fields.routineId),
            routineStructureVersion = pick(a.fields.routineStructureVersion, b.fields.routineStructureVersion),
            name = pick(a.fields.name, b.fields.name),
            notes = pick(a.fields.notes, b.fields.notes),
            bodyweightKg = pick(a.fields.bodyweightKg, b.fields.bodyweightKg),
        ),
        exercises = mergeExercises(a.exercises, b.exercises),
    )
}

/** The higher stamp wins; equal stamps with different values compare their JSON text. */
private fun <T> pick(a: Stamped<T>, b: Stamped<T>): Stamped<T> {
    val byStamp = a.stamp.compareTo(b.stamp)
    return when {
        byStamp > 0 -> a
        byStamp < 0 -> b
        a.value == b.value -> a
        valueJson(a.value) >= valueJson(b.value) -> a
        else -> b
    }
}

// Finished beats discarded beats active; within a kind the higher stamp wins.
private fun rank(lifecycle: Lifecycle): Int = when (lifecycle) {
    is Lifecycle.Finished -> 2
    Lifecycle.Discarded -> 1
    Lifecycle.Active -> 0
}

private fun mergeLifecycle(a: Stamped<Lifecycle>, b: Stamped<Lifecycle>): Stamped<Lifecycle> {
    val byRank = rank(a.value).compareTo(rank(b.value))
    return when {
        byRank > 0 -> a
        byRank < 0 -> b
        else -> pick(a, b)
    }
}

private fun mergeExercises(a: List<ExerciseEntry>, b: List<ExerciseEntry>): List<ExerciseEntry> {
    val byId = LinkedHashMap<String, ExerciseEntry>()
    for (entry in a + b) {
        val existing = byId[entry.id]
        byId[entry.id] = if (existing == null) entry else mergeExercise(existing, entry)
    }
    return settleSetIds(byId.values.sortedBy { it.id })
}

private fun mergeExercise(a: ExerciseEntry, b: ExerciseEntry): ExerciseEntry = when {
    a is ExerciseEntry.Deleted && b is ExerciseEntry.Deleted -> if (a.deletedAt >= b.deletedAt) a else b
    a is ExerciseEntry.Deleted -> a.outranking(b.latestStamp())
    b is ExerciseEntry.Deleted -> b.outranking(a.latestStamp())
    else -> mergeLiveExercise(a as ExerciseEntry.Live, b as ExerciseEntry.Live)
}

// A deletion keeps the highest stamp it replaced, so merging never lowers the highest stamp in an
// active record. Otherwise, after a backwards clock jump, a new edit could get a stamp the peer has
// already acknowledged and would never be sent.
private fun ExerciseEntry.Deleted.outranking(stamp: Stamp) = copy(deletedAt = maxOf(deletedAt, stamp))

private fun SetEntry.Deleted.outranking(stamp: Stamp) = copy(deletedAt = maxOf(deletedAt, stamp))

private fun mergeLiveExercise(a: ExerciseEntry.Live, b: ExerciseEntry.Live): ExerciseEntry.Live {
    // Identity never changes; if two copies disagree (malformed) keep the larger, so it stays symmetric.
    val identity = if (identityKey(a) >= identityKey(b)) a else b
    val sets = LinkedHashMap<String, SetEntry>()
    for (set in a.sets + b.sets) {
        val existing = sets[set.id]
        sets[set.id] = if (existing == null) set else mergeSet(existing, set)
    }
    return identity.copy(
        position = pick(a.position, b.position),
        supersetGroupId = pick(a.supersetGroupId, b.supersetGroupId),
        notes = pick(a.notes, b.notes),
        sets = sets.values.sortedBy { it.id },
    )
}

private fun identityKey(e: ExerciseEntry.Live): String =
    listOf(e.exerciseId, e.exerciseName, e.exerciseType, e.sourceRoutineExerciseId).joinToString("\u0000") { it ?: "" } +
        if (e.sourceRoutineExerciseId == null) "\u0001" else "\u0002"

private fun mergeSet(a: SetEntry, b: SetEntry): SetEntry = when {
    a is SetEntry.Deleted && b is SetEntry.Deleted -> if (a.deletedAt >= b.deletedAt) a else b
    a is SetEntry.Deleted -> a.outranking(b.latestStamp())
    b is SetEntry.Deleted -> b.outranking(a.latestStamp())
    else -> mergeLiveSet(a as SetEntry.Live, b as SetEntry.Live)
}

private fun mergeLiveSet(a: SetEntry.Live, b: SetEntry.Live): SetEntry.Live {
    val source = when {
        a.sourceRoutineSetId == b.sourceRoutineSetId -> a.sourceRoutineSetId
        a.sourceRoutineSetId == null -> b.sourceRoutineSetId
        b.sourceRoutineSetId == null -> a.sourceRoutineSetId
        else -> maxOf(a.sourceRoutineSetId, b.sourceRoutineSetId)
    }
    return SetEntry.Live(
        id = a.id,
        sourceRoutineSetId = source,
        position = pick(a.position, b.position),
        setType = pick(a.setType, b.setType),
        weight = pick(a.weight, b.weight),
        reps = pick(a.reps, b.reps),
        durationSeconds = pick(a.durationSeconds, b.durationSeconds),
        distanceMeters = pick(a.distanceMeters, b.distanceMeters),
        rpe = pick(a.rpe, b.rpe),
        completion = pick(a.completion, b.completion),
    )
}

/**
 * Set ids are unique in a whole workout. Two valid copies can still disagree about where a set
 * lives (a malformed peer put the same id under two exercises). Rule: the set stays under the
 * live exercise with the lowest id and its value is the merge of every copy; the others are dropped.
 * This is symmetric and idempotent. It is not associative when such a set's exercise is also
 * deleted by a third copy, which no well-behaved device can produce.
 */
private fun settleSetIds(exercises: List<ExerciseEntry>): List<ExerciseEntry> {
    val home = HashMap<String, String>()
    val merged = HashMap<String, SetEntry>()
    var duplicated = false
    for (exercise in exercises) {
        if (exercise !is ExerciseEntry.Live) continue
        for (set in exercise.sets) {
            val existing = merged[set.id]
            if (existing == null) {
                home[set.id] = exercise.id // exercises are sorted, so the first holder has the lowest id
                merged[set.id] = set
            } else {
                duplicated = true
                merged[set.id] = mergeSet(existing, set)
            }
        }
    }
    if (!duplicated) return exercises
    return exercises.map { exercise ->
        if (exercise !is ExerciseEntry.Live) {
            exercise
        } else {
            exercise.copy(sets = exercise.sets.filter { home[it.id] == exercise.id }.map { merged.getValue(it.id) })
        }
    }
}

/** JSON text of a value, used only to break ties between equal stamps. */
private fun valueJson(value: Any?): String = when (value) {
    null -> JsonNull.toString()
    is String -> JsonPrimitive(value).toString()
    is Boolean -> JsonPrimitive(value).toString()
    is Number -> JsonPrimitive(value).toString()
    is Completion -> "{\"completed\":${value.completed},\"completed_at_ms\":${value.completedAtMs}}"
    Lifecycle.Active -> "{\"state\":\"active\"}"
    Lifecycle.Discarded -> "{\"state\":\"discarded\"}"
    is Lifecycle.Finished -> "{\"state\":\"finished\",\"ended_at_ms\":${value.endedAtMs}}"
    else -> value.toString()
}
