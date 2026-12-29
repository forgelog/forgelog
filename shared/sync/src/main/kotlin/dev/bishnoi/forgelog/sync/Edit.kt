package dev.bishnoi.forgelog.sync

// Pure local edits shared by both apps, so stamping rules exist once. Every edit uses one fresh
// stamp (see nextStamp) for the values it changes; values that stay the same keep their stamp, and
// an edit that changes nothing returns the same record. The fresh stamp is above `seenMs`, so an edit
// clears it. Editing a record that is not active, or an unknown or deleted id, throws
// IllegalArgumentException.

data class NewSet(
    val id: String,
    val setType: String = "normal",
    /** Null puts the set after the exercise's other live sets. */
    val position: Int? = null,
    val weight: Double? = null,
    val reps: Int? = null,
    val durationSeconds: Int? = null,
    val distanceMeters: Double? = null,
    val sourceRoutineSetId: String? = null,
)

data class NewExercise(
    val id: String,
    val exerciseId: String,
    val exerciseName: String,
    val exerciseType: String,
    /** Null puts the exercise after the workout's other live exercises. */
    val position: Int? = null,
    val sourceRoutineExerciseId: String? = null,
    val supersetGroupId: String? = null,
    val notes: String? = null,
    val sets: List<NewSet> = emptyList(),
)

/** Keep leaves a value alone; To changes it (to null too). */
sealed interface Patch<out T> {
    data object Keep : Patch<Nothing>
    data class To<T>(val value: T) : Patch<T>
}

data class SetValuesPatch(
    val weight: Patch<Double?> = Patch.Keep,
    val reps: Patch<Int?> = Patch.Keep,
    val durationSeconds: Patch<Int?> = Patch.Keep,
    val distanceMeters: Patch<Double?> = Patch.Keep,
    val rpe: Patch<Double?> = Patch.Keep,
)

fun startWorkout(
    workoutId: String,
    startedAtMs: Long,
    writer: Writer,
    name: String,
    routineId: String? = null,
    routineStructureVersion: Long? = null,
    bodyweightKg: Double? = null,
    exercises: List<NewExercise> = emptyList(),
): WorkoutRecord {
    require(workoutId.isNotBlank()) { "Blank workout id" }
    val stamp = Stamp(startedAtMs, writer)
    val entries = ArrayList<ExerciseEntry>()
    for ((index, exercise) in exercises.withIndex()) entries += buildExercise(exercise, index, stamp)
    requireUniqueIds(entries)
    return WorkoutRecord(
        workoutId = workoutId,
        startedAtMs = startedAtMs,
        lifecycle = Stamped(Lifecycle.Active, stamp),
        fields = WorkoutFields(
            routineId = Stamped(routineId, stamp),
            routineStructureVersion = Stamped(routineStructureVersion, stamp),
            name = Stamped(name, stamp),
            notes = Stamped(null, stamp),
            bodyweightKg = Stamped(bodyweightKg, stamp),
        ),
        exercises = entries.sortedBy { it.id },
    )
}

fun WorkoutRecord.addExercise(nowMs: Long, writer: Writer, exercise: NewExercise): WorkoutRecord {
    requireActive()
    val stamp = nextStamp(nowMs, writer)
    val position = exercise.position ?: nextPosition(exercises.filterIsInstance<ExerciseEntry.Live>().map { it.position.value })
    val next = copy(seenMs = null, exercises = (exercises + buildExercise(exercise, position, stamp)).sortedBy { it.id })
    requireUniqueIds(next.exercises)
    return next
}

fun WorkoutRecord.addSet(nowMs: Long, writer: Writer, exerciseId: String, set: NewSet): WorkoutRecord {
    requireActive()
    val exercise = liveExercise(exerciseId)
    val stamp = nextStamp(nowMs, writer)
    val position = set.position ?: nextPosition(exercise.sets.filterIsInstance<SetEntry.Live>().map { it.position.value })
    val withSet = exercise.copy(sets = (exercise.sets + buildSet(set, position, stamp)).sortedBy { it.id })
    val next = replaceExercise(withSet)
    requireUniqueIds(next.exercises)
    return next
}

fun WorkoutRecord.updateSetValues(nowMs: Long, writer: Writer, setId: String, patch: SetValuesPatch): WorkoutRecord {
    requireActive()
    val (exercise, set) = liveSet(setId)
    val stamp = nextStamp(nowMs, writer)
    val updated = set.copy(
        weight = set.weight.patched(patch.weight, stamp),
        reps = set.reps.patched(patch.reps, stamp),
        durationSeconds = set.durationSeconds.patched(patch.durationSeconds, stamp),
        distanceMeters = set.distanceMeters.patched(patch.distanceMeters, stamp),
        rpe = set.rpe.patched(patch.rpe, stamp),
    )
    return replaceSet(exercise, set, updated)
}

fun WorkoutRecord.setSetCompleted(nowMs: Long, writer: Writer, setId: String, completed: Boolean): WorkoutRecord {
    requireActive()
    val (exercise, set) = liveSet(setId)
    if (set.completion.value.completed == completed) return this
    val stamp = nextStamp(nowMs, writer)
    val value = Completion(completed, if (completed) stamp.ms else null)
    return replaceSet(exercise, set, set.copy(completion = Stamped(value, stamp)))
}

fun WorkoutRecord.setSetType(nowMs: Long, writer: Writer, setId: String, setType: String): WorkoutRecord {
    requireActive()
    val (exercise, set) = liveSet(setId)
    if (set.setType.value == setType) return this
    return replaceSet(exercise, set, set.copy(setType = Stamped(setType, nextStamp(nowMs, writer))))
}

fun WorkoutRecord.deleteSet(nowMs: Long, writer: Writer, setId: String): WorkoutRecord {
    requireActive()
    val (exercise, set) = liveSet(setId)
    val tombstone = SetEntry.Deleted(set.id, nextStamp(nowMs, writer))
    return replaceExercise(exercise.copy(sets = exercise.sets.map { if (it.id == set.id) tombstone else it }))
}

fun WorkoutRecord.deleteExercise(nowMs: Long, writer: Writer, exerciseId: String): WorkoutRecord {
    requireActive()
    liveExercise(exerciseId)
    val tombstone = ExerciseEntry.Deleted(exerciseId, nextStamp(nowMs, writer))
    return copy(seenMs = null, exercises = exercises.map { if (it.id == exerciseId) tombstone else it })
}

/** [order] must list every live exercise exactly once; only exercises whose position changes are stamped. */
fun WorkoutRecord.reorderExercises(nowMs: Long, writer: Writer, order: List<String>): WorkoutRecord {
    requireActive()
    val live = exercises.filterIsInstance<ExerciseEntry.Live>()
    require(order.size == live.size && order.toSet() == live.map { it.id }.toSet()) {
        "Order must list each live exercise exactly once"
    }
    val stamp = nextStamp(nowMs, writer)
    val positions = order.withIndex().associate { (index, id) -> id to index }
    var changed = false
    val next = exercises.map { entry ->
        val target = positions[entry.id]
        if (entry is ExerciseEntry.Live && target != null && entry.position.value != target) {
            changed = true
            entry.copy(position = Stamped(target, stamp))
        } else {
            entry
        }
    }
    return if (changed) copy(seenMs = null, exercises = next) else this
}

/** Moves one exercise up or down the displayed order (negative = up); out of range is a no-op. */
fun WorkoutRecord.moveExercise(nowMs: Long, writer: Writer, exerciseId: String, delta: Int): WorkoutRecord {
    requireActive()
    liveExercise(exerciseId)
    val order = materialize().exercises.map { it.id }
    val from = order.indexOf(exerciseId)
    val to = from + delta
    if (to < 0 || to >= order.size) return this
    val moved = order.toMutableList()
    moved.removeAt(from)
    moved.add(to, exerciseId)
    return reorderExercises(nowMs, writer, moved)
}

fun WorkoutRecord.rename(nowMs: Long, writer: Writer, name: String): WorkoutRecord {
    requireActive()
    if (fields.name.value == name) return this
    return copy(seenMs = null, fields = fields.copy(name = Stamped(name, nextStamp(nowMs, writer))))
}

/** Ends the workout; `ended_at_ms` is the finish stamp's ms. */
fun WorkoutRecord.finish(nowMs: Long, writer: Writer): WorkoutRecord {
    requireActive()
    val stamp = nextStamp(nowMs, writer)
    return copy(seenMs = null, lifecycle = Stamped(Lifecycle.Finished(stamp.ms), stamp))
}

fun WorkoutRecord.discard(nowMs: Long, writer: Writer): WorkoutRecord {
    requireActive()
    return copy(seenMs = null, lifecycle = Stamped(Lifecycle.Discarded, nextStamp(nowMs, writer)))
}

private fun WorkoutRecord.requireActive() = require(isActive) { "Workout $workoutId is not active" }

private fun nextPosition(live: List<Int>): Int = (live.maxOrNull() ?: -1) + 1

private fun <T> Stamped<T>.patched(patch: Patch<T>, stamp: Stamp): Stamped<T> = when (patch) {
    Patch.Keep -> this
    is Patch.To -> if (patch.value == value) this else Stamped(patch.value, stamp)
}

private fun WorkoutRecord.liveExercise(id: String): ExerciseEntry.Live =
    exercises.firstOrNull { it.id == id } as? ExerciseEntry.Live
        ?: throw IllegalArgumentException("Exercise not found: $id")

private fun WorkoutRecord.liveSet(setId: String): Pair<ExerciseEntry.Live, SetEntry.Live> {
    for (exercise in exercises) {
        if (exercise !is ExerciseEntry.Live) continue
        val set = exercise.sets.firstOrNull { it.id == setId } ?: continue
        return exercise to (set as? SetEntry.Live ?: throw IllegalArgumentException("Set deleted: $setId"))
    }
    throw IllegalArgumentException("Set not found: $setId")
}

private fun WorkoutRecord.replaceExercise(updated: ExerciseEntry.Live): WorkoutRecord =
    copy(seenMs = null, exercises = exercises.map { if (it.id == updated.id) updated else it })

private fun WorkoutRecord.replaceSet(exercise: ExerciseEntry.Live, old: SetEntry.Live, new: SetEntry.Live): WorkoutRecord =
    if (new == old) this else replaceExercise(exercise.copy(sets = exercise.sets.map { if (it.id == old.id) new else it }))

private fun buildExercise(exercise: NewExercise, defaultPosition: Int, stamp: Stamp): ExerciseEntry.Live {
    require(exercise.id.isNotBlank() && exercise.exerciseId.isNotBlank()) { "Blank exercise id" }
    return ExerciseEntry.Live(
        id = exercise.id,
        exerciseId = exercise.exerciseId,
        exerciseName = exercise.exerciseName,
        exerciseType = exercise.exerciseType,
        sourceRoutineExerciseId = exercise.sourceRoutineExerciseId,
        position = Stamped(exercise.position ?: defaultPosition, stamp),
        supersetGroupId = Stamped(exercise.supersetGroupId, stamp),
        notes = Stamped(exercise.notes, stamp),
        sets = exercise.sets.mapIndexed { index, set -> buildSet(set, index, stamp) }.sortedBy { it.id },
    )
}

private fun buildSet(set: NewSet, defaultPosition: Int, stamp: Stamp): SetEntry.Live {
    require(set.id.isNotBlank()) { "Blank set id" }
    return SetEntry.Live(
        id = set.id,
        sourceRoutineSetId = set.sourceRoutineSetId,
        position = Stamped(set.position ?: defaultPosition, stamp),
        setType = Stamped(set.setType, stamp),
        weight = Stamped(set.weight, stamp),
        reps = Stamped(set.reps, stamp),
        durationSeconds = Stamped(set.durationSeconds, stamp),
        distanceMeters = Stamped(set.distanceMeters, stamp),
        rpe = Stamped(null, stamp),
        completion = Stamped(Completion(false, null), stamp),
    )
}

// Exercise ids are unique, and set ids are unique across the whole workout (tombstones included).
private fun requireUniqueIds(exercises: List<ExerciseEntry>) {
    require(exercises.map { it.id }.toSet().size == exercises.size) { "Duplicate exercise id" }
    val setIds = exercises.filterIsInstance<ExerciseEntry.Live>().flatMap { e -> e.sets.map { it.id } }
    require(setIds.toSet().size == setIds.size) { "Duplicate set id" }
}
