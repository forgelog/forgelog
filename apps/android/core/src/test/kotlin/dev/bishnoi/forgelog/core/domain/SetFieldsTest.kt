package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.SetValues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SetFieldsTest {
    private val set = SetValues(weight = 80.0, reps = 8, durationSeconds = 45, distanceMeters = 400.0)
    private val emptySet = SetValues()

    private fun value(v: Double) = ParsedNumber.Value(v)

    private fun assertField(
        actual: ExerciseTypeFieldDescriptor,
        key: SetFieldKey,
        columnLabel: String? = null,
        inputLabel: String? = null,
        parser: FieldParser? = null,
    ) {
        assertEquals(key, actual.key)
        if (columnLabel != null) assertEquals(columnLabel, actual.columnLabel)
        if (inputLabel != null) assertEquals(inputLabel, actual.inputLabel)
        if (parser != null) assertEquals(parser, actual.parser)
    }

    @Test
    fun `normalizes only canonical exercise type values`() {
        assertEquals(
            listOf(
                "weight_reps",
                "reps_only",
                "weighted_bodyweight",
                "assisted_bodyweight",
                "duration",
                "duration_weight",
                "distance_duration",
                "weight_distance",
            ),
            EXERCISE_TYPES.map { it.wire },
        )

        for (type in EXERCISE_TYPES) {
            assertEquals(type, normalizeExerciseType(type.wire))
        }

        assertNull(normalizeExerciseType("duration_distance"))
        assertNull(normalizeExerciseType("legacy_tracking"))
        assertNull(normalizeExerciseType(null))
    }

    @Test
    fun `requireExerciseType rejects invalid or missing data`() {
        assertEquals(ExerciseType.WEIGHTED_BODYWEIGHT, requireExerciseType("weighted_bodyweight"))
        val missing = assertFailsWith<IllegalArgumentException> { requireExerciseType(null) }
        assertTrue(missing.message!!.contains("Missing or invalid exercise_type"))
        assertEquals("Missing or invalid exercise_type: null", missing.message)
        val invalid = assertFailsWith<IllegalArgumentException> { requireExerciseType("duration_distance") }
        assertTrue(invalid.message!!.contains("Missing or invalid exercise_type"))
        assertEquals("Missing or invalid exercise_type: duration_distance", invalid.message)
    }

    @Test
    fun `field descriptors define UI labels, placeholders, and parsers`() {
        val weightReps = fieldsForExerciseType(ExerciseType.WEIGHT_REPS)
        assertEquals(2, weightReps.size)
        assertField(weightReps[0], SetFieldKey.WEIGHT, "Weight", "weight", FieldParser.NUMBER)
        assertField(weightReps[1], SetFieldKey.REPS, "Reps", "reps", FieldParser.INTEGER)

        val weighted = fieldsForExerciseType(ExerciseType.WEIGHTED_BODYWEIGHT)
        assertEquals(2, weighted.size)
        assertField(weighted[0], SetFieldKey.WEIGHT, "Added", "added weight")
        assertField(weighted[1], SetFieldKey.REPS, "Reps", "reps")

        val assisted = fieldsForExerciseType(ExerciseType.ASSISTED_BODYWEIGHT)
        assertEquals(2, assisted.size)
        assertField(assisted[0], SetFieldKey.WEIGHT, "Assist", "assistance")
        assertField(assisted[1], SetFieldKey.REPS, "Reps", "reps")

        val durationWeight = fieldsForExerciseType(ExerciseType.DURATION_WEIGHT)
        assertEquals(2, durationWeight.size)
        assertField(durationWeight[0], SetFieldKey.WEIGHT, "Weight")
        assertField(durationWeight[1], SetFieldKey.DURATION, "Time", "duration")

        val distanceDuration = fieldsForExerciseType(ExerciseType.DISTANCE_DURATION)
        assertEquals(2, distanceDuration.size)
        assertField(distanceDuration[0], SetFieldKey.DISTANCE, "Distance")
        assertField(distanceDuration[1], SetFieldKey.DURATION, "Time")

        val weightDistance = fieldsForExerciseType(ExerciseType.WEIGHT_DISTANCE)
        assertEquals(2, weightDistance.size)
        assertField(weightDistance[0], SetFieldKey.WEIGHT, "Weight")
        assertField(weightDistance[1], SetFieldKey.DISTANCE, "Distance")
    }

    @Test
    fun `field descriptors are stable module-level references`() {
        assertSame(fieldsForExerciseType(ExerciseType.WEIGHT_REPS), fieldsForExerciseType(ExerciseType.WEIGHT_REPS))
    }

    @Test
    fun `parseSetFieldValue uses the descriptor parser`() {
        val (weight, reps) = fieldsForExerciseType(ExerciseType.WEIGHT_REPS)
        assertEquals(value(77.5), parseSetFieldValue(weight, "77.5"))
        assertEquals(value(7.0), parseSetFieldValue(reps, "7"))
        assertEquals(ParsedNumber.Rejected, parseSetFieldValue(reps, "7.5"))
    }

    @Test
    fun `formatSet renders semantic field labels with units`() {
        assertEquals("80 kg × 8 reps", formatSet("weight_reps", set))
        assertEquals("80 kg added × 8 reps", formatSet("weighted_bodyweight", set))
        assertEquals("80 kg assist × 8 reps", formatSet("assisted_bodyweight", set))
        assertEquals("80 kg × 45 s", formatSet("duration_weight", set))
        assertEquals("400 m × 45 s", formatSet("distance_duration", set))
        assertEquals("80 kg × 400 m", formatSet("weight_distance", set))
    }

    @Test
    fun `formatSet falls back to an en dash for missing values`() {
        assertEquals("- kg × - reps", formatSet("weight_reps", emptySet))
    }

    @Test
    fun `formatCompactSet renders selected fields without units`() {
        assertEquals("80 × 8", formatCompactSet("weight_reps", set))
        assertEquals("400 × 45", formatCompactSet("distance_duration", set))
    }

    @Test
    fun `formatCompactSet returns null when any selected field is missing`() {
        assertNull(formatCompactSet("weight_reps", emptySet))
        assertNull(formatCompactSet("weight_reps", set.copy(reps = null)))
    }

    @Test
    fun `parseNonNegativeNumber clears the field on empty input`() {
        assertEquals(ParsedNumber.Cleared, parseNonNegativeNumber(""))
        assertEquals(ParsedNumber.Cleared, parseNonNegativeNumber("   "))
    }

    @Test
    fun `parseNonNegativeNumber accepts non-negative decimals`() {
        assertEquals(value(80.0), parseNonNegativeNumber("80"))
        assertEquals(value(77.5), parseNonNegativeNumber("77.5"))
        assertEquals(value(0.0), parseNonNegativeNumber("0"))
    }

    @Test
    fun `parseNonNegativeNumber rejects negative, non-finite, and malformed input`() {
        assertEquals(ParsedNumber.Rejected, parseNonNegativeNumber("-5"))
        assertEquals(ParsedNumber.Rejected, parseNonNegativeNumber("Infinity"))
        assertEquals(ParsedNumber.Rejected, parseNonNegativeNumber("abc"))
    }

    @Test
    fun `parseNonNegativeInteger accepts non-negative whole numbers`() {
        assertEquals(value(8.0), parseNonNegativeInteger("8"))
        assertEquals(value(0.0), parseNonNegativeInteger("0"))
        assertEquals(ParsedNumber.Cleared, parseNonNegativeInteger(""))
    }

    @Test
    fun `parseNonNegativeInteger rejects decimals and negatives`() {
        assertEquals(ParsedNumber.Rejected, parseNonNegativeInteger("2.5"))
        assertEquals(ParsedNumber.Rejected, parseNonNegativeInteger("-3"))
    }

    @Test
    fun `hasLoggedValue requires positive reps for reps-based exercise types`() {
        assertTrue(hasLoggedValue("weight_reps", emptySet.copy(reps = 8)))
        assertTrue(hasLoggedValue("weighted_bodyweight", emptySet.copy(reps = 8)))
        assertTrue(hasLoggedValue("assisted_bodyweight", emptySet.copy(reps = 8)))
        assertTrue(hasLoggedValue("reps_only", emptySet.copy(reps = 12)))
        assertEquals(false, hasLoggedValue("weight_reps", emptySet.copy(reps = 0)))
    }

    @Test
    fun `hasLoggedValue requires positive duration for duration-based exercise types`() {
        assertTrue(hasLoggedValue("duration", emptySet.copy(durationSeconds = 30)))
        assertTrue(hasLoggedValue("duration_weight", emptySet.copy(durationSeconds = 30)))
        assertTrue(hasLoggedValue("distance_duration", emptySet.copy(durationSeconds = 60)))
        assertEquals(false, hasLoggedValue("duration", emptySet))
    }

    @Test
    fun `hasLoggedValue requires positive distance for weight_distance`() {
        assertTrue(hasLoggedValue("weight_distance", emptySet.copy(distanceMeters = 25.0)))
        assertEquals(false, hasLoggedValue("weight_distance", emptySet.copy(distanceMeters = 0.0)))
    }

    @Test
    fun `hasLoggedValue does not require weight`() {
        assertTrue(hasLoggedValue("weight_reps", emptySet.copy(weight = null, reps = 10)))
        assertTrue(hasLoggedValue("weight_distance", emptySet.copy(weight = null, distanceMeters = 10.0)))
    }

    // Additions: JS number formatting/parsing behaviours the port reproduces.

    @Test
    fun `extra - formatSet prints numbers like JS`() {
        assertEquals("77.5 kg × 8 reps", formatSet("weight_reps", set.copy(weight = 77.5)))
        assertEquals("0.1 kg × 8 reps", formatSet("weight_reps", set.copy(weight = 0.1)))
        assertEquals("1e+21 kg × 8 reps", formatSet("weight_reps", set.copy(weight = 1e21)))
        assertEquals("0 kg × 8 reps", formatSet("weight_reps", set.copy(weight = -0.0)))
    }

    @Test
    fun `extra - parseNonNegativeNumber accepts JS Number literals`() {
        assertEquals(value(100.0), parseNonNegativeNumber("1e2"))
        assertEquals(value(16.0), parseNonNegativeNumber("0x10"))
        assertEquals(value(12.0), parseNonNegativeNumber(" 12 "))
        assertEquals(value(5.0), parseNonNegativeNumber("5."))
        assertEquals(ParsedNumber.Rejected, parseNonNegativeNumber("1_000"))
        assertEquals(ParsedNumber.Rejected, parseNonNegativeNumber("1,5"))
        assertEquals(ParsedNumber.Rejected, parseNonNegativeNumber("."))
    }

    @Test
    fun `whole numbers too large to store are rejected instead of changed`() {
        assertEquals(ParsedNumber.Rejected, parseNonNegativeInteger("3000000000"))
        assertEquals(ParsedNumber.Value(2147483647.0), parseNonNegativeInteger("2147483647"))
    }
}
