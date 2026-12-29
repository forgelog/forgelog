package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.support.TestSeedProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Port of db/__tests__/seed.test.ts. */
class SeedTest {
    private val sample = RawSeedExercise(
        id = "3_4_Sit-Up",
        name = "3/4 Sit-Up",
        equipment = "body only",
        primaryMuscles = listOf("abdominals"),
        secondaryMuscles = listOf("calves"),
        instructions = listOf("Lie down.", "Sit up."),
        images = listOf("https://example.com/0.jpg", "https://example.com/1.jpg"),
        exercise_type = "reps_only",
    )

    private fun strings(json: String) = Json.parseToJsonElement(json).jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `maps primaryMuscles first to muscle_group`() {
        assertEquals("abdominals", toExerciseRow(sample).muscleGroup)
    }

    @Test
    fun `serialises instructions and images as JSON arrays`() {
        val row = toExerciseRow(sample)
        assertEquals(listOf("Lie down.", "Sit up."), strings(row.instructions))
        assertEquals(listOf("https://example.com/0.jpg", "https://example.com/1.jpg"), strings(row.images))
    }

    @Test
    fun `seeds are non-custom with required exercise_type`() {
        val row = toExerciseRow(sample)
        assertEquals(0, row.isCustom)
        assertEquals("reps_only", row.exerciseType)
    }

    @Test
    fun `falls back to other when equipment is null`() {
        assertEquals("other", toExerciseRow(sample.copy(equipment = null)).equipment)
    }

    @Test
    fun `serialises secondaryMuscles as a JSON array`() {
        assertEquals(listOf("calves"), strings(toExerciseRow(sample).secondaryMuscles))
    }

    @Test
    fun `defaults secondaryMuscles to an empty array when absent`() {
        assertEquals(emptyList(), strings(toExerciseRow(sample.copy(secondaryMuscles = null)).secondaryMuscles))
    }

    @Test
    fun `every bundled exercise transforms into a valid row`() {
        val rows = parseSeedExercises(TestSeedProvider).map(::toExerciseRow)
        assertEquals(873, rows.size)
        for (row in rows) {
            assertTrue(row.id.isNotEmpty())
            assertTrue(row.name.isNotEmpty())
            assertTrue(!row.muscleGroup.isNullOrEmpty())
            assertTrue(row.equipment.isNotEmpty())
            assertEquals(row.exerciseType, requireExerciseType(row.exerciseType).wire)
            strings(row.instructions)
            strings(row.images)
            strings(row.secondaryMuscles)
        }
    }
}
