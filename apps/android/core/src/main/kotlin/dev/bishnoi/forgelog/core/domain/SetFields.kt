package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.SetLike
import dev.bishnoi.forgelog.core.util.jsIsInteger
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.util.jsToNumber
import dev.bishnoi.forgelog.core.util.jsTrim

enum class SetFieldKey { WEIGHT, REPS, DURATION, DISTANCE }

/** Closed union of exercise types. [wire] is the value stored in the `exercise_type` column. */
enum class ExerciseType(val wire: String, val label: String) {
    WEIGHT_REPS("weight_reps", "Weight × reps"),
    REPS_ONLY("reps_only", "Reps"),
    WEIGHTED_BODYWEIGHT("weighted_bodyweight", "Added × reps"),
    ASSISTED_BODYWEIGHT("assisted_bodyweight", "Assist × reps"),
    DURATION("duration", "Time"),
    DURATION_WEIGHT("duration_weight", "Weight × time"),
    DISTANCE_DURATION("distance_duration", "Distance × time"),
    WEIGHT_DISTANCE("weight_distance", "Weight × distance"),
}

/** Same order as the TS `EXERCISE_TYPES` tuple. */
val EXERCISE_TYPES: List<ExerciseType> = ExerciseType.entries

val EXERCISE_TYPE_LABELS: Map<ExerciseType, String> = ExerciseType.entries.associateWith { it.label }

enum class KeyboardType(val wire: String) {
    NUMBER_PAD("number-pad"),
    DECIMAL_PAD("decimal-pad"),
}

enum class FieldParser(val wire: String) {
    INTEGER("integer"),
    NUMBER("number"),
}

data class ExerciseTypeFieldDescriptor(
    val key: SetFieldKey,
    val columnLabel: String,
    val inputLabel: String,
    val placeholder: String,
    val keyboardType: KeyboardType,
    val parser: FieldParser,
)

private val WEIGHT_FIELD = ExerciseTypeFieldDescriptor(
    key = SetFieldKey.WEIGHT,
    columnLabel = "Weight",
    inputLabel = "weight",
    placeholder = "kg",
    keyboardType = KeyboardType.DECIMAL_PAD,
    parser = FieldParser.NUMBER,
)

private val ADDED_WEIGHT_FIELD = WEIGHT_FIELD.copy(columnLabel = "Added", inputLabel = "added weight")

private val ASSISTANCE_WEIGHT_FIELD = WEIGHT_FIELD.copy(columnLabel = "Assist", inputLabel = "assistance")

private val REPS_FIELD = ExerciseTypeFieldDescriptor(
    key = SetFieldKey.REPS,
    columnLabel = "Reps",
    inputLabel = "reps",
    placeholder = "reps",
    keyboardType = KeyboardType.NUMBER_PAD,
    parser = FieldParser.INTEGER,
)

private val DURATION_FIELD = ExerciseTypeFieldDescriptor(
    key = SetFieldKey.DURATION,
    columnLabel = "Time",
    inputLabel = "duration",
    placeholder = "sec",
    keyboardType = KeyboardType.NUMBER_PAD,
    parser = FieldParser.INTEGER,
)

private val DISTANCE_FIELD = ExerciseTypeFieldDescriptor(
    key = SetFieldKey.DISTANCE,
    columnLabel = "Distance",
    inputLabel = "distance",
    placeholder = "m",
    keyboardType = KeyboardType.DECIMAL_PAD,
    parser = FieldParser.NUMBER,
)

private val FIELDS: Map<ExerciseType, List<ExerciseTypeFieldDescriptor>> = mapOf(
    ExerciseType.WEIGHT_REPS to listOf(WEIGHT_FIELD, REPS_FIELD),
    ExerciseType.REPS_ONLY to listOf(REPS_FIELD),
    ExerciseType.WEIGHTED_BODYWEIGHT to listOf(ADDED_WEIGHT_FIELD, REPS_FIELD),
    ExerciseType.ASSISTED_BODYWEIGHT to listOf(ASSISTANCE_WEIGHT_FIELD, REPS_FIELD),
    ExerciseType.DURATION to listOf(DURATION_FIELD),
    ExerciseType.DURATION_WEIGHT to listOf(WEIGHT_FIELD, DURATION_FIELD),
    ExerciseType.DISTANCE_DURATION to listOf(DISTANCE_FIELD, DURATION_FIELD),
    ExerciseType.WEIGHT_DISTANCE to listOf(WEIGHT_FIELD, DISTANCE_FIELD),
)

val FIELD_PLACEHOLDER: Map<SetFieldKey, String> = mapOf(
    SetFieldKey.WEIGHT to WEIGHT_FIELD.placeholder,
    SetFieldKey.REPS to REPS_FIELD.placeholder,
    SetFieldKey.DURATION to DURATION_FIELD.placeholder,
    SetFieldKey.DISTANCE to DISTANCE_FIELD.placeholder,
)

fun normalizeExerciseType(value: String?): ExerciseType? = ExerciseType.entries.firstOrNull { it.wire == value }

fun requireExerciseType(value: String?): ExerciseType =
    normalizeExerciseType(value) ?: throw IllegalArgumentException(
        "Missing or invalid exercise_type: ${value ?: "null"}",
    )

fun fieldsForExerciseType(type: ExerciseType): List<ExerciseTypeFieldDescriptor> = FIELDS.getValue(type)

/**
 * Result of parsing a numeric text input. TS used `number | null | undefined`:
 * [Cleared] is `null` (field intentionally emptied), [Rejected] is `undefined`.
 */
sealed interface ParsedNumber {
    data object Cleared : ParsedNumber

    data object Rejected : ParsedNumber

    data class Value(val value: Double) : ParsedNumber
}

fun parseSetFieldValue(field: ExerciseTypeFieldDescriptor, raw: String): ParsedNumber =
    if (field.parser == FieldParser.INTEGER) parseNonNegativeInteger(raw) else parseNonNegativeNumber(raw)

/**
 * Full display format with units, e.g. "80 kg × 8 reps" — used for read-only
 * history views (workout detail, exercise history).
 */
fun formatSet(exerciseType: String?, set: SetLike): String {
    val type = requireExerciseType(exerciseType)
    return fieldsForExerciseType(type).joinToString(" × ") { formatField(type, it.key, set) }
}

/**
 * Compact, unit-less format, e.g. "77.5 × 8" — used for the narrow PREV
 * column while actively logging a set.
 */
fun formatCompactSet(exerciseType: String?, set: SetLike): String? {
    val type = requireExerciseType(exerciseType)
    val values = fieldsForExerciseType(type).map { valueForField(it.key, set) }
    if (values.any { it == null }) return null
    return values.joinToString(" × ") { jsNumberToString(it!!) }
}

private fun valueForField(field: SetFieldKey, set: SetLike): Double? = when (field) {
    SetFieldKey.WEIGHT -> set.weight
    SetFieldKey.REPS -> set.reps?.toDouble()
    SetFieldKey.DURATION -> set.durationSeconds?.toDouble()
    SetFieldKey.DISTANCE -> set.distanceMeters
}

private fun formatField(type: ExerciseType, field: SetFieldKey, set: SetLike): String {
    val value = valueForField(field, set)?.let(::jsNumberToString) ?: "-"
    return when (field) {
        SetFieldKey.WEIGHT -> when (type) {
            ExerciseType.WEIGHTED_BODYWEIGHT -> "$value kg added"
            ExerciseType.ASSISTED_BODYWEIGHT -> "$value kg assist"
            else -> "$value kg"
        }
        SetFieldKey.REPS -> "$value reps"
        SetFieldKey.DURATION -> "$value s"
        SetFieldKey.DISTANCE -> "$value m"
    }
}

/**
 * Parses a numeric text input, rejecting negative and non-finite values
 * (e.g. "-5", "Infinity", "abc"). Returns [ParsedNumber.Cleared] when the field was
 * intentionally cleared, or [ParsedNumber.Rejected] when the input should be rejected.
 * Accepts the same literals as JS `Number(raw)` (e.g. "1e2", "0x10", " 12 ").
 */
fun parseNonNegativeNumber(raw: String): ParsedNumber {
    if (jsTrim(raw).isEmpty()) return ParsedNumber.Cleared
    val value = jsToNumber(raw)
    if (!value.isFinite() || value < 0) return ParsedNumber.Rejected
    return ParsedNumber.Value(value)
}

/** Same as [parseNonNegativeNumber] but also rejects decimals for integer-only fields. */
fun parseNonNegativeInteger(raw: String): ParsedNumber {
    val parsed = parseNonNegativeNumber(raw)
    if (parsed !is ParsedNumber.Value) return parsed
    // Stored as Int: anything larger would silently become another number.
    return if (jsIsInteger(parsed.value) && parsed.value <= Int.MAX_VALUE) parsed else ParsedNumber.Rejected
}

private fun loggedValue(type: ExerciseType, set: SetLike): Double? = when (type) {
    ExerciseType.WEIGHT_REPS,
    ExerciseType.REPS_ONLY,
    ExerciseType.WEIGHTED_BODYWEIGHT,
    ExerciseType.ASSISTED_BODYWEIGHT,
    -> set.reps?.toDouble()
    ExerciseType.DURATION,
    ExerciseType.DURATION_WEIGHT,
    ExerciseType.DISTANCE_DURATION,
    -> set.durationSeconds?.toDouble()
    ExerciseType.WEIGHT_DISTANCE -> set.distanceMeters
}

fun hasLoggedValue(exerciseType: String?, set: SetLike): Boolean {
    val type = requireExerciseType(exerciseType)
    return (loggedValue(type, set) ?: 0.0) > 0
}
