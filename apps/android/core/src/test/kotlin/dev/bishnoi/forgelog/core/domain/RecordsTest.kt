package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.support.Resources
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Serializable
private data class PersonalRecordsFixture(
    @kotlinx.serialization.SerialName("weighted_sets") val weightedSets: List<SetPerformance>,
    @kotlinx.serialization.SerialName("reps_only_sets") val repsOnlySets: List<SetPerformance>,
)

class RecordsTest {
    private val fixture = Json.decodeFromString<PersonalRecordsFixture>(
        Resources.text("fixtures/personal-records.json"),
    )

    private fun assertCloseTo(expected: Double, actual: Double?) {
        assertNotNull(actual)
        assertTrue(Math.abs(expected - actual) < 0.0005, "expected $expected to be close to $actual")
    }

    @Test
    fun `estimated 1RM uses the supported rep-percentage table`() {
        assertCloseTo(133.333, estimatedOneRepMax(100.0, 10))
        assertNull(estimatedOneRepMax(100.0, 16))
    }

    @Test
    fun `computes maxes across completed sets`() {
        val records = computeRecords(fixture.weightedSets)
        assertEquals(120.0, records[RecordType.MAX_WEIGHT])
        assertNull(records[RecordType.MAX_REPS])
        assertEquals(800.0, records[RecordType.MAX_VOLUME]) // 80 * 10
        assertCloseTo(estimatedOneRepMax(120.0, 3)!!, records[RecordType.EST_1RM])
    }

    @Test
    fun `reps-only sets produce max_reps but no weight-based records`() {
        val records = computeRecords(fixture.repsOnlySets)
        assertEquals(20.0, records[RecordType.MAX_REPS])
        assertNull(records[RecordType.MAX_WEIGHT])
        assertNull(records[RecordType.MAX_VOLUME])
        assertNull(records[RecordType.EST_1RM])
    }

    @Test
    fun `empty set list produces no records`() {
        assertEquals(emptyMap(), computeRecords(emptyList()))
    }

    private val records = mapOf(
        RecordType.MAX_WEIGHT to 100.0,
        RecordType.MAX_REPS to 12.0,
        RecordType.MAX_VOLUME to 800.0,
    )

    @Test
    fun `isPrSet flags a set matching the max weight record`() {
        assertTrue(isPrSet(weight = 100.0, reps = 5, completed = true, records = records))
    }

    @Test
    fun `isPrSet flags a set matching the max reps record`() {
        assertTrue(isPrSet(weight = 40.0, reps = 12, completed = true, records = records))
    }

    @Test
    fun `isPrSet flags a set matching the max volume record`() {
        assertTrue(isPrSet(weight = 80.0, reps = 10, completed = true, records = records))
    }

    @Test
    fun `isPrSet ignores incomplete sets`() {
        assertFalse(isPrSet(weight = 100.0, reps = 5, completed = false, records = records))
    }

    @Test
    fun `isPrSet returns false when nothing matches`() {
        assertFalse(isPrSet(weight = 50.0, reps = 6, completed = true, records = records))
    }
}
