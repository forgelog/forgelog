package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.RecordScope
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.util.jsLocaleCompare
import kotlinx.serialization.Serializable

data class RecordSet(
    val id: String,
    val position: Int,
    val setType: SetType,
    val weight: Double?,
    val reps: Int?,
    val durationSeconds: Int?,
    val distanceMeters: Double?,
    val completedAt: String?,
)

data class ExerciseOccurrence(
    val id: String,
    val workoutId: String,
    val exerciseId: String,
    val exerciseType: ExerciseType,
    val startedAt: String,
    val position: Int,
    val bodyweightKg: Double? = null,
    val sets: List<RecordSet>,
)

data class ComputedRecord(
    val type: RecordType,
    val value: Double,
    val achievedAt: String,
    val loggedSetId: String?,
    val workoutExerciseId: String,
    val workoutId: String,
    val formulaVersion: String? = null,
)

data class ComputedRecordEvent(
    val type: RecordType,
    val value: Double,
    val achievedAt: String,
    val loggedSetId: String?,
    val workoutExerciseId: String,
    val workoutId: String,
    val formulaVersion: String? = null,
    val exerciseId: String,
    val scope: RecordScope,
)

data class RecordState(
    val currentRecords: List<ComputedRecord>,
    val events: List<ComputedRecordEvent>,
)

data class RecordStateOptions(
    val bodyweightKg: Double? = null,
    /** Defaults to the Unix epoch, `1970-01-01T00:00:00.000Z`, as in the TS version. */
    val fallbackAchievedAt: String? = null,
)

@Serializable
data class SetPerformance(
    val weight: Double?,
    val reps: Int?,
)

private const val EPOCH_ISO = "1970-01-01T00:00:00.000Z"

private const val ESTIMATED_1RM_FORMULA_VERSION = "hevy_percent_1_15_v1"

private val ONE_REP_MAX_PERCENTAGES: Map<Int, Double> = mapOf(
    1 to 1.0,
    2 to 0.95,
    3 to 0.93,
    4 to 0.9,
    5 to 0.87,
    6 to 0.86,
    7 to 0.83,
    8 to 0.81,
    9 to 0.78,
    10 to 0.75,
    11 to 0.73,
    12 to 0.71,
    13 to 0.7,
    14 to 0.68,
    15 to 0.67,
)

fun estimateOneRepMax(weight: Double, reps: Int): Double? {
    val percentage = ONE_REP_MAX_PERCENTAGES[reps]
    return if (percentage == null) null else weight / percentage
}

fun effectiveLoadKg(exerciseType: ExerciseType, weight: Double?, bodyweightKg: Double? = null): Double? {
    if (weight == null) return null
    if (exerciseType == ExerciseType.WEIGHTED_BODYWEIGHT) {
        return if (bodyweightKg == null) null else bodyweightKg + weight
    }
    if (exerciseType == ExerciseType.ASSISTED_BODYWEIGHT) {
        return if (bodyweightKg == null) null else maxOf(0.0, bodyweightKg - weight)
    }
    return weight
}

fun computeRecordState(
    occurrences: List<ExerciseOccurrence>,
    options: RecordStateOptions = RecordStateOptions(),
): RecordState {
    val fallbackAchievedAt = options.fallbackAchievedAt ?: EPOCH_ISO
    val current = LinkedHashMap<RecordType, ComputedRecord>()
    val previous = LinkedHashMap<RecordType, ComputedRecord>()
    val events = ArrayList<ComputedRecordEvent>()

    for (occurrence in occurrences.sortedWith(::compareOccurrences)) {
        val occurrenceBest = bestCandidatesForOccurrence(
            occurrence,
            occurrence.bodyweightKg ?: options.bodyweightKg,
            fallbackAchievedAt,
        )
        for (candidate in occurrenceBest) {
            updateBest(current, candidate)

            val historical = previous[candidate.type]
            if (historical != null && candidate.value > historical.value) {
                events.add(
                    ComputedRecordEvent(
                        type = candidate.type,
                        value = candidate.value,
                        achievedAt = candidate.achievedAt,
                        loggedSetId = candidate.loggedSetId,
                        workoutExerciseId = candidate.workoutExerciseId,
                        workoutId = candidate.workoutId,
                        formulaVersion = candidate.formulaVersion,
                        exerciseId = occurrence.exerciseId,
                        scope = RecordScope.SET,
                    ),
                )
            }
        }

        for (candidate in occurrenceBest) {
            updateBest(previous, candidate)
        }
    }

    return RecordState(
        currentRecords = current.values.sortedWith { a, b -> jsLocaleCompare(a.type.wire, b.type.wire) },
        events = events,
    )
}

fun computeRecords(sets: List<SetPerformance>): Map<RecordType, Double> {
    val state = computeRecordState(
        listOf(
            ExerciseOccurrence(
                id = "occurrence",
                workoutId = "workout",
                exerciseId = "exercise",
                exerciseType = inferExerciseType(sets),
                startedAt = EPOCH_ISO,
                position = 0,
                sets = sets.mapIndexed { index, set ->
                    RecordSet(
                        id = "set-$index",
                        position = index,
                        setType = SetType.NORMAL,
                        weight = set.weight,
                        reps = set.reps,
                        durationSeconds = null,
                        distanceMeters = null,
                        completedAt = EPOCH_ISO,
                    )
                },
            ),
        ),
    )
    return state.currentRecords.associate { it.type to it.value }
}

fun isPrSet(weight: Double?, reps: Int?, completed: Boolean, records: Map<RecordType, Double>): Boolean {
    if (!completed) return false
    val maxWeight = records[RecordType.MAX_WEIGHT]
    if (weight != null && maxWeight != null && weight == maxWeight) return true
    val maxReps = records[RecordType.MAX_REPS]
    if (reps != null && maxReps != null && reps.toDouble() == maxReps) return true
    val maxVolume = records[RecordType.MAX_VOLUME]
    if (weight != null && reps != null && maxVolume != null && weight * reps == maxVolume) {
        return true
    }
    return false
}

private fun bestCandidatesForOccurrence(
    occurrence: ExerciseOccurrence,
    bodyweightKg: Double?,
    fallbackAchievedAt: String,
): List<ComputedRecord> {
    val best = LinkedHashMap<RecordType, ComputedRecord>()
    for (set in occurrence.sets) {
        if (!isEligibleSet(set)) continue
        for (candidate in candidatesForSet(occurrence, set, bodyweightKg, fallbackAchievedAt)) {
            updateBest(best, candidate)
        }
    }
    return best.values.toList()
}

private fun candidatesForSet(
    occurrence: ExerciseOccurrence,
    set: RecordSet,
    bodyweightKg: Double?,
    fallbackAchievedAt: String,
): List<ComputedRecord> {
    val achievedAt = set.completedAt ?: fallbackAchievedAt
    fun candidate(type: RecordType, value: Double, formulaVersion: String? = null) = ComputedRecord(
        type = type,
        value = value,
        achievedAt = achievedAt,
        loggedSetId = set.id,
        workoutExerciseId = occurrence.id,
        workoutId = occurrence.workoutId,
        formulaVersion = formulaVersion,
    )

    val candidates = ArrayList<ComputedRecord>()
    val load = effectiveLoadKg(occurrence.exerciseType, set.weight, bodyweightKg)
    val weight = set.weight
    val reps = set.reps

    if (weight != null && allowsMaxWeight(occurrence.exerciseType)) {
        candidates.add(candidate(RecordType.MAX_WEIGHT, weight))
    }

    if (reps != null && allowsMaxReps(occurrence.exerciseType)) {
        candidates.add(candidate(RecordType.MAX_REPS, reps.toDouble()))
    }

    if (load != null && reps != null && allowsVolume(occurrence.exerciseType)) {
        candidates.add(candidate(RecordType.MAX_VOLUME, load * reps))
    }

    if (load != null && reps != null && allowsEstimatedOneRepMax(occurrence.exerciseType)) {
        val estimated = estimateOneRepMax(load, reps)
        if (estimated != null) {
            candidates.add(candidate(RecordType.EST_1RM, estimated, ESTIMATED_1RM_FORMULA_VERSION))
        }
    }

    return candidates
}

private fun isEligibleSet(set: RecordSet): Boolean = set.setType != SetType.WARMUP

private fun allowsMaxWeight(type: ExerciseType): Boolean =
    type == ExerciseType.WEIGHT_REPS ||
        type == ExerciseType.WEIGHTED_BODYWEIGHT ||
        type == ExerciseType.DURATION_WEIGHT ||
        type == ExerciseType.WEIGHT_DISTANCE

private fun allowsMaxReps(type: ExerciseType): Boolean =
    type == ExerciseType.REPS_ONLY || type == ExerciseType.ASSISTED_BODYWEIGHT

private fun allowsVolume(type: ExerciseType): Boolean =
    type == ExerciseType.WEIGHT_REPS ||
        type == ExerciseType.WEIGHTED_BODYWEIGHT ||
        type == ExerciseType.ASSISTED_BODYWEIGHT

private fun allowsEstimatedOneRepMax(type: ExerciseType): Boolean =
    type == ExerciseType.WEIGHT_REPS || type == ExerciseType.WEIGHTED_BODYWEIGHT

private fun updateBest(records: MutableMap<RecordType, ComputedRecord>, candidate: ComputedRecord) {
    val existing = records[candidate.type]
    if (existing == null || isBetter(candidate, existing)) {
        records[candidate.type] = candidate
    }
}

private fun isBetter(candidate: ComputedRecord, existing: ComputedRecord): Boolean =
    candidate.value > existing.value ||
        (
            candidate.value == existing.value &&
                (
                    candidate.achievedAt < existing.achievedAt ||
                        (
                            candidate.achievedAt == existing.achievedAt &&
                                (candidate.loggedSetId ?: "") < (existing.loggedSetId ?: "")
                            )
                    )
            )

private fun compareOccurrences(a: ExerciseOccurrence, b: ExerciseOccurrence): Int {
    val byStart = jsLocaleCompare(a.startedAt, b.startedAt)
    if (byStart != 0) return byStart
    val byPosition = a.position.compareTo(b.position)
    if (byPosition != 0) return byPosition
    return jsLocaleCompare(a.id, b.id)
}

private fun inferExerciseType(sets: List<SetPerformance>): ExerciseType =
    if (sets.any { it.weight != null }) ExerciseType.WEIGHT_REPS else ExerciseType.REPS_ONLY
