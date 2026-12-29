package dev.bishnoi.forgelog.sync

sealed interface Lifecycle {
    data object Active : Lifecycle
    data class Finished(val endedAtMs: Long) : Lifecycle
    data object Discarded : Lifecycle
}

/** `completed` and its time change together, so they share one stamp. */
data class Completion(val completed: Boolean, val completedAtMs: Long?)

data class WorkoutFields(
    val routineId: Stamped<String?>,
    val routineStructureVersion: Stamped<Long?>,
    val name: Stamped<String>,
    val notes: Stamped<String?>,
    val bodyweightKg: Stamped<Double?>,
)

/**
 * One workout as a device holds it. In memory every value has its own full stamp; the compact
 * wire form is in WireWorkout.kt. Exercises and sets are kept sorted by id.
 */
data class WorkoutRecord(
    val workoutId: String,
    val startedAtMs: Long,
    val lifecycle: Stamped<Lifecycle>,
    val fields: WorkoutFields,
    val exercises: List<ExerciseEntry>,
    /**
     * Highest ms this record has seen, kept only when it is above every stamp still in it (a merged
     * deletion drops the stamps of what it replaced). Null otherwise, so equal states stay equal.
     */
    val seenMs: Long? = null,
) {
    val isActive: Boolean get() = lifecycle.value is Lifecycle.Active
}

sealed interface ExerciseEntry {
    val id: String

    /** `exerciseId`, name, type and source id never change after the entry is created. */
    data class Live(
        override val id: String,
        val exerciseId: String,
        val exerciseName: String,
        val exerciseType: String,
        val sourceRoutineExerciseId: String?,
        val position: Stamped<Int>,
        val supersetGroupId: Stamped<String?>,
        val notes: Stamped<String?>,
        val sets: List<SetEntry>,
    ) : ExerciseEntry

    data class Deleted(override val id: String, val deletedAt: Stamp) : ExerciseEntry
}

sealed interface SetEntry {
    val id: String

    data class Live(
        override val id: String,
        val sourceRoutineSetId: String?,
        val position: Stamped<Int>,
        val setType: Stamped<String>,
        val weight: Stamped<Double?>,
        val reps: Stamped<Int?>,
        val durationSeconds: Stamped<Int?>,
        val distanceMeters: Stamped<Double?>,
        val rpe: Stamped<Double?>,
        val completion: Stamped<Completion>,
    ) : SetEntry

    data class Deleted(override val id: String, val deletedAt: Stamp) : SetEntry
}

/** Every stamp in the record, including lifecycle and tombstones. */
internal fun WorkoutRecord.allStamps(): Sequence<Stamp> = sequence {
    yield(lifecycle.stamp)
    yield(fields.routineId.stamp)
    yield(fields.routineStructureVersion.stamp)
    yield(fields.name.stamp)
    yield(fields.notes.stamp)
    yield(fields.bodyweightKg.stamp)
    for (exercise in exercises) yieldAll(exercise.stamps())
}

private fun ExerciseEntry.stamps(): Sequence<Stamp> = sequence {
    when (val exercise = this@stamps) {
        is ExerciseEntry.Deleted -> yield(exercise.deletedAt)
        is ExerciseEntry.Live -> {
            yield(exercise.position.stamp)
            yield(exercise.supersetGroupId.stamp)
            yield(exercise.notes.stamp)
            for (set in exercise.sets) yieldAll(set.stamps())
        }
    }
}

private fun SetEntry.stamps(): Sequence<Stamp> = when (this) {
    is SetEntry.Deleted -> sequenceOf(deletedAt)
    is SetEntry.Live -> sequenceOf(
        position.stamp, setType.stamp, weight.stamp, reps.stamp,
        durationSeconds.stamp, distanceMeters.stamp, rpe.stamp, completion.stamp,
    )
}

/** Highest ms [writer] stamped anywhere in the record, or null if it never edited it. */
fun WorkoutRecord.revision(writer: Writer): Long? =
    allStamps().filter { it.writer == writer }.maxOfOrNull { it.ms }

/** The stamp for the next local edit: it outranks everything this record has seen, whatever the clock says. */
fun WorkoutRecord.nextStamp(nowMs: Long, writer: Writer): Stamp {
    return Stamp(maxOf(nowMs, highestMs() + 1), writer)
}

internal fun WorkoutRecord.highestMs(): Long = maxOf(seenMs ?: -1L, allStamps().maxOf { it.ms })

/** This record remembering that [ms] was seen, in the normal form described at [WorkoutRecord.seenMs]. */
internal fun WorkoutRecord.havingSeen(ms: Long): WorkoutRecord =
    copy(seenMs = ms.takeIf { seen -> seen > allStamps().maxOf { it.ms } })
