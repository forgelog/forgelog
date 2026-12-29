package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.ExerciseFilters
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertTrue

/** Port of db/repositories/__tests__/exercises.test.ts. */
class ExercisesRepositoryTest {
    @get:Rule val rule = StoreRule()

    @Test
    fun `searches and filters seeded exercises on real SQL`() = runBlocking {
        val exercises = rule.store.exercises
        val bench = exercises.list(ExerciseFilters(search = "barbell bench press"))
        assertTrue(bench.map { it.name }.contains("Barbell Bench Press - Medium Grip"))

        val chestBarbell = exercises.list(ExerciseFilters(muscleGroup = "chest", equipment = "barbell", search = "bench"))
        assertTrue(chestBarbell.isNotEmpty())
        assertTrue(chestBarbell.all { it.muscleGroup == "chest" })
        assertTrue(chestBarbell.all { it.equipment == "barbell" })

        assertTrue(exercises.listMuscleGroups().contains("chest"))
        assertTrue(exercises.listEquipment().contains("barbell"))
    }
}
