package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.MeasurementDimension
import dev.bishnoi.forgelog.core.db.MeasurementValueInput
import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.db.RecordMeasurementsInput
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port of db/repositories/__tests__/measurements.test.ts. */
class MeasurementsRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store

    private fun input(date: String, vararg values: Pair<String, Double>) =
        RecordMeasurementsInput(date, values.map { MeasurementValueInput(it.first, it.second) })

    private suspend fun insertLegacyBodyweight() = rule.db.run(
        """INSERT INTO measurements (id, measurement_type_id, canonical_value, measured_at, notes)
           VALUES ('legacy-invalid-bodyweight', 'bodyweight', 9999, '2026-07-18', NULL)""",
    )

    private fun failure(block: suspend () -> Unit): String = runBlocking { assertFailsWith<IllegalArgumentException> { block() }.message!! }

    @Test
    fun `lists all types with their latest recorded values`() = runBlocking {
        store.measurements.record(input("2026-07-17", "bodyweight" to 80.5))
        store.measurements.record(input("2026-07-16", "bodyweight" to 81.2, "waist" to 90.0))

        val current = store.measurements.listCurrent()

        assertEquals(18, current.size)
        val first = current[0]
        assertEquals("bodyweight", first.id)
        assertEquals("Body Weight", first.name)
        assertEquals(MeasurementDimension.MASS, first.dimension)
        assertEquals("kg", first.canonicalUnit)
        assertEquals(0, first.position)
        assertEquals(80.5, first.current?.canonicalValue)
        assertEquals("2026-07-17", first.current?.measuredAt)
        val waist = current.first { it.id == "waist" }.current
        assertEquals(90.0, waist?.canonicalValue)
        assertEquals("2026-07-16", waist?.measuredAt)
        assertNull(current.first { it.id == "neck" }.current)
    }

    @Test
    fun `current bodyweight ignores legacy out-of-range measurements`() = runBlocking {
        store.measurements.record(input("2026-07-17", "bodyweight" to 80.5))
        insertLegacyBodyweight()

        val current = store.measurements.listCurrent().first { it.id == "bodyweight" }.current
        assertEquals(80.5, current?.canonicalValue)
        assertEquals("2026-07-17", current?.measuredAt)
    }

    @Test
    fun `records only valid values for known measurement types`() = runBlocking {
        suspend fun reject(date: String, type: String, value: Double): String =
            assertFailsWith<IllegalArgumentException> { store.measurements.record(input(date, type to value)) }.message!!

        assertEquals("Measurement values must be zero or greater.", reject("2026-07-17", "bodyweight", -1.0))
        assertTrue(Regex("between 20 and 400").containsMatchIn(reject("2026-07-17", "bodyweight", 10.0)))
        assertEquals("Measurement date is invalid.", reject("2026-02-30", "bodyweight", 80.0))
        assertEquals("Measurement date cannot be in the future.", reject("9999-12-31", "bodyweight", 80.0))
        assertEquals("Measurement type not found.", reject("2026-07-17", "unknown", 80.0))
    }

    @Test
    fun `recording bodyweight keeps the profile bodyweight snapshot current`() = runBlocking {
        store.profile.completeOnboarding(OnboardingProfile("Jordan", null))

        store.measurements.record(input("2026-07-17", "bodyweight" to 80.5))
        assertEquals(80.5, store.profile.get().bodyweightKg)

        store.measurements.record(input("2026-07-16", "bodyweight" to 79.0))
        assertEquals(80.5, store.profile.get().bodyweightKg)
    }

    @Test
    fun `bodyweight snapshot ignores legacy out-of-range measurements`() = runBlocking {
        store.profile.completeOnboarding(OnboardingProfile("Jordan", null))
        insertLegacyBodyweight()

        store.measurements.record(input("2026-07-17", "bodyweight" to 80.5))

        assertEquals(80.5, store.profile.get().bodyweightKg)
    }

    @Test
    fun `rolls back the entire batch when one value is invalid`() = runBlocking {
        val error = assertFailsWith<IllegalArgumentException> {
            store.measurements.record(input("2026-07-17", "bodyweight" to 80.0, "unknown" to 90.0))
        }
        assertEquals("Measurement type not found.", error.message)

        assertNull(assertNotNull(store.measurements.listCurrent().firstOrNull { it.id == "bodyweight" }).current)
    }
}
