package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.support.Resources
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RoutineTemplatesTest {
    private fun exercise(id: String, exerciseType: String = "weight_reps"): DraftExercise = DraftExercise(
        id = id,
        name = id.replace("_", " "),
        muscleGroup = "full_body",
        equipment = "barbell",
        exerciseType = exerciseType,
        isCustom = false,
        instructions = emptyList(),
        images = emptyList(),
        secondaryMuscles = emptyList(),
        createdAt = "2026-01-01T00:00:00.000Z",
    )

    private val template = RoutineTemplate(
        id = "test-strength",
        name = "Test Strength",
        description = "A test template.",
        exercises = listOf(
            RoutineTemplateExercise(
                exerciseId = "Barbell_Full_Squat",
                exerciseName = "Barbell Full Squat",
                sets = listOf(
                    RoutineTemplateSet(setType = SetType.WARMUP, targetReps = 10),
                    RoutineTemplateSet(setType = SetType.NORMAL, targetWeight = 60.0, targetReps = 8),
                ),
            ),
            RoutineTemplateExercise(
                exerciseId = "Plank",
                exerciseName = "Plank",
                sets = listOf(RoutineTemplateSet(setType = SetType.NORMAL, targetDurationSeconds = 30)),
            ),
        ),
    )

    @Test
    fun `finds a built-in routine template by its stable id`() {
        val found = assertNotNull(getRoutineTemplate("beginner-full-body"))
        assertEquals("beginner-full-body", found.id)
        assertEquals("Beginner Full Body", found.name)
        assertNull(getRoutineTemplate("missing-template"))
    }

    @Test
    fun `every template references a matching exercise from the seeded catalog`() {
        val seed = Resources.json("exercises.seed.json") as JsonArray
        val seededNamesById = seed.associate {
            val obj = it as JsonObject
            obj.getValue("id").jsonPrimitive.content to obj.getValue("name").jsonPrimitive.content
        }

        for (template in ROUTINE_TEMPLATES) {
            for (exercise in template.exercises) {
                assertEquals(seededNamesById[exercise.exerciseId], exercise.exerciseName)
            }
        }
    }

    @Test
    fun `builds a new editable routine draft from a template`() {
        var localId = 0
        val draft = routineTemplateToDraft(
            template,
            listOf(exercise("Barbell_Full_Squat"), exercise("Plank", "duration")),
        ) { "local-${localId++}" }

        assertEquals(
            RoutineDraft(
                name = "Test Strength",
                notes = "",
                exercises = listOf(
                    RoutineExerciseDraft(
                        localId = "local-0",
                        exerciseId = "Barbell_Full_Squat",
                        supersetGroupId = null,
                        exercise = exercise("Barbell_Full_Squat"),
                        exerciseType = "weight_reps",
                        notes = null,
                        sets = listOf(
                            RoutineSetDraft(
                                localId = "local-1",
                                setType = SetType.WARMUP,
                                targetWeight = null,
                                targetReps = 10,
                                targetDurationSeconds = null,
                                targetDistanceMeters = null,
                            ),
                            RoutineSetDraft(
                                localId = "local-2",
                                setType = SetType.NORMAL,
                                targetWeight = 60.0,
                                targetReps = 8,
                                targetDurationSeconds = null,
                                targetDistanceMeters = null,
                            ),
                        ),
                    ),
                    RoutineExerciseDraft(
                        localId = "local-3",
                        exerciseId = "Plank",
                        supersetGroupId = null,
                        exercise = exercise("Plank", "duration"),
                        exerciseType = "duration",
                        notes = null,
                        sets = listOf(
                            RoutineSetDraft(
                                localId = "local-4",
                                setType = SetType.NORMAL,
                                targetWeight = null,
                                targetReps = null,
                                targetDurationSeconds = 30,
                                targetDistanceMeters = null,
                            ),
                        ),
                    ),
                ),
            ),
            draft,
        )
        // TS: expect(draft).not.toHaveProperty('routineId'); a new draft has no routine id.
        assertNull(draft.routineId)
    }

    @Test
    fun `rejects a template when a seeded exercise is unavailable`() {
        val error = assertFailsWith<IllegalArgumentException> {
            routineTemplateToDraft(template, listOf(exercise("Barbell_Full_Squat"))) { "local" }
        }
        assertEquals("Template exercise not found: Plank", error.message)
    }
}
