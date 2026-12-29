package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.model.SetType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalRecordsTest {
    private fun occurrence(
        id: String,
        startedAt: String,
        sets: List<RecordSet>,
        exerciseType: ExerciseType = ExerciseType.WEIGHT_REPS,
    ) = ExerciseOccurrence(
        id = id,
        workoutId = "workout-$id",
        exerciseId = "bench",
        exerciseType = exerciseType,
        startedAt = startedAt,
        position = 0,
        sets = sets,
    )

    private fun set(
        id: String,
        position: Int,
        setType: SetType = SetType.NORMAL,
        weight: Double?,
        reps: Int?,
        completedAt: String?,
    ) = RecordSet(
        id = id,
        position = position,
        setType = setType,
        weight = weight,
        reps = reps,
        durationSeconds = null,
        distanceMeters = null,
        completedAt = completedAt,
    )

    private fun List<ComputedRecord>.has(type: RecordType, value: Double? = null, loggedSetId: String? = null) =
        any {
            it.type == type &&
                (value == null || it.value == value) &&
                (loggedSetId == null || it.loggedSetId == loggedSetId)
        }

    private fun List<ComputedRecordEvent>.has(type: RecordType, value: Double, loggedSetId: String) =
        any { it.type == type && it.value == value && it.loggedSetId == loggedSetId }

    @Test
    fun `first occurrence seeds current records but emits no PR events`() {
        val state = computeRecordState(
            listOf(
                occurrence(
                    "first",
                    "2026-07-01T10:00:00.000Z",
                    listOf(set("set-1", 0, weight = 100.0, reps = 5, completedAt = "2026-07-01T10:05:00.000Z")),
                ),
            ),
        )

        assertEquals(emptyList(), state.events)
        assertTrue(state.currentRecords.has(RecordType.MAX_WEIGHT, 100.0, "set-1"))
        assertTrue(state.currentRecords.has(RecordType.MAX_VOLUME, 500.0, "set-1"))
        assertTrue(state.currentRecords.has(RecordType.EST_1RM, loggedSetId = "set-1"))
        assertTrue(state.currentRecords.none { it.type == RecordType.MAX_REPS })
    }

    @Test
    fun `later occurrence emits one event per improved metric on occurrence-best sets`() {
        val state = computeRecordState(
            listOf(
                occurrence(
                    "first",
                    "2026-07-01T10:00:00.000Z",
                    listOf(
                        set("baseline-heavy", 0, weight = 100.0, reps = 5, completedAt = "2026-07-01T10:05:00.000Z"),
                    ),
                ),
                occurrence(
                    "second",
                    "2026-07-08T10:00:00.000Z",
                    listOf(
                        set("ramp", 0, weight = 105.0, reps = 3, completedAt = "2026-07-08T10:05:00.000Z"),
                        set("top", 1, weight = 110.0, reps = 5, completedAt = "2026-07-08T10:08:00.000Z"),
                    ),
                ),
            ),
        )

        assertTrue(state.events.has(RecordType.MAX_WEIGHT, 110.0, "top"))
        assertTrue(state.events.has(RecordType.MAX_VOLUME, 550.0, "top"))
        assertEquals(1, state.events.count { it.type == RecordType.MAX_WEIGHT })
        assertTrue(state.events.none { it.loggedSetId == "ramp" })
    }

    @Test
    fun `warmups are excluded and ties do not emit PR events`() {
        val state = computeRecordState(
            listOf(
                occurrence(
                    "first",
                    "2026-07-01T10:00:00.000Z",
                    listOf(set("baseline", 0, weight = 100.0, reps = 5, completedAt = "2026-07-01T10:05:00.000Z")),
                ),
                occurrence(
                    "second",
                    "2026-07-08T10:00:00.000Z",
                    listOf(
                        set(
                            "warmup",
                            0,
                            setType = SetType.WARMUP,
                            weight = 140.0,
                            reps = 5,
                            completedAt = "2026-07-08T10:05:00.000Z",
                        ),
                        set("tie", 1, weight = 100.0, reps = 5, completedAt = "2026-07-08T10:08:00.000Z"),
                    ),
                ),
            ),
        )

        assertEquals(emptyList(), state.events)
        val maxWeight = assertNotNull(state.currentRecords.find { it.type == RecordType.MAX_WEIGHT })
        assertEquals(100.0, maxWeight.value)
        assertEquals("baseline", maxWeight.loggedSetId)
    }

    @Test
    fun `completed rows with missing completed_at still use fallback timestamps`() {
        val state = computeRecordState(
            listOf(
                occurrence(
                    "first",
                    "2026-07-01T10:00:00.000Z",
                    listOf(set("legacy-completed", 0, weight = 100.0, reps = 5, completedAt = null)),
                ),
            ),
            RecordStateOptions(fallbackAchievedAt = "2026-07-01T10:05:00.000Z"),
        )

        assertTrue(
            state.currentRecords.any {
                it.type == RecordType.MAX_WEIGHT &&
                    it.value == 100.0 &&
                    it.achievedAt == "2026-07-01T10:05:00.000Z" &&
                    it.loggedSetId == "legacy-completed"
            },
        )
    }

    @Test
    fun `assisted bodyweight uses bodyweight only when available`() {
        val assistedSet = set("assisted", 0, weight = 20.0, reps = 8, completedAt = "2026-07-01T10:05:00.000Z")

        assertEquals(60.0, effectiveLoadKg(ExerciseType.ASSISTED_BODYWEIGHT, weight = 20.0, bodyweightKg = 80.0))

        val withoutBodyweight = computeRecordState(
            listOf(occurrence("first", "2026-07-01T10:00:00.000Z", listOf(assistedSet), ExerciseType.ASSISTED_BODYWEIGHT)),
        ).currentRecords
        assertEquals(1, withoutBodyweight.size)
        assertEquals(RecordType.MAX_REPS, withoutBodyweight[0].type)
        assertEquals(8.0, withoutBodyweight[0].value)

        val withBodyweight = computeRecordState(
            listOf(occurrence("first", "2026-07-01T10:00:00.000Z", listOf(assistedSet), ExerciseType.ASSISTED_BODYWEIGHT)),
            RecordStateOptions(bodyweightKg = 80.0),
        ).currentRecords
        assertTrue(withBodyweight.has(RecordType.MAX_REPS, 8.0))
        assertTrue(withBodyweight.has(RecordType.MAX_VOLUME, 480.0))
    }

    @Test
    fun `Hevy-style estimated 1RM table is capped to supported reps`() {
        val close = assertNotNull(estimateOneRepMax(75.0, 10))
        assertTrue(Math.abs(close - 100.0) < 0.0005)
        assertNull(estimateOneRepMax(75.0, 16))
    }
}
