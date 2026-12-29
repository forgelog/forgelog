package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.SetType

data class RoutineTemplateSet(
    val setType: SetType,
    val targetWeight: Double? = null,
    val targetReps: Int? = null,
    val targetDurationSeconds: Int? = null,
    val targetDistanceMeters: Double? = null,
)

data class RoutineTemplateExercise(
    val exerciseId: String,
    val exerciseName: String,
    val sets: List<RoutineTemplateSet>,
)

data class RoutineTemplate(
    val id: String,
    val name: String,
    val description: String,
    val exercises: List<RoutineTemplateExercise>,
)

private fun normalSets(count: Int, targetReps: Int): List<RoutineTemplateSet> =
    List(count) { RoutineTemplateSet(setType = SetType.NORMAL, targetReps = targetReps) }

val ROUTINE_TEMPLATES: List<RoutineTemplate> = listOf(
    RoutineTemplate(
        id = "beginner-full-body",
        name = "Beginner Full Body",
        description = "A balanced full-body session built around five foundational movements.",
        exercises = listOf(
            RoutineTemplateExercise("Barbell_Full_Squat", "Barbell Full Squat", normalSets(3, 8)),
            RoutineTemplateExercise(
                "Barbell_Bench_Press_-_Medium_Grip",
                "Barbell Bench Press - Medium Grip",
                normalSets(3, 8),
            ),
            RoutineTemplateExercise("Bent_Over_Barbell_Row", "Bent Over Barbell Row", normalSets(3, 10)),
            RoutineTemplateExercise("Dumbbell_Shoulder_Press", "Dumbbell Shoulder Press", normalSets(2, 10)),
            RoutineTemplateExercise("Romanian_Deadlift", "Romanian Deadlift", normalSets(3, 8)),
        ),
    ),
    RoutineTemplate(
        id = "push-day",
        name = "Push Day",
        description = "Chest, shoulders, and triceps with straightforward working sets.",
        exercises = listOf(
            RoutineTemplateExercise(
                "Barbell_Bench_Press_-_Medium_Grip",
                "Barbell Bench Press - Medium Grip",
                normalSets(3, 8),
            ),
            RoutineTemplateExercise("Dumbbell_Shoulder_Press", "Dumbbell Shoulder Press", normalSets(3, 10)),
            RoutineTemplateExercise("Side_Lateral_Raise", "Side Lateral Raise", normalSets(3, 12)),
            RoutineTemplateExercise("Triceps_Pushdown", "Triceps Pushdown", normalSets(3, 12)),
        ),
    ),
    RoutineTemplate(
        id = "pull-day",
        name = "Pull Day",
        description = "Back and biceps with a mix of vertical and horizontal pulling.",
        exercises = listOf(
            RoutineTemplateExercise("Barbell_Deadlift", "Barbell Deadlift", normalSets(3, 5)),
            RoutineTemplateExercise("Bent_Over_Barbell_Row", "Bent Over Barbell Row", normalSets(3, 8)),
            RoutineTemplateExercise("Wide-Grip_Lat_Pulldown", "Wide-Grip Lat Pulldown", normalSets(3, 10)),
            RoutineTemplateExercise("Barbell_Curl", "Barbell Curl", normalSets(3, 12)),
        ),
    ),
    RoutineTemplate(
        id = "leg-day",
        name = "Leg Day",
        description = "Quads, hamstrings, glutes, and calves in one lower-body session.",
        exercises = listOf(
            RoutineTemplateExercise("Barbell_Full_Squat", "Barbell Full Squat", normalSets(3, 8)),
            RoutineTemplateExercise("Romanian_Deadlift", "Romanian Deadlift", normalSets(3, 8)),
            RoutineTemplateExercise("Leg_Press", "Leg Press", normalSets(3, 10)),
            RoutineTemplateExercise(
                "Standing_Barbell_Calf_Raise",
                "Standing Barbell Calf Raise",
                normalSets(3, 12),
            ),
        ),
    ),
)

fun getRoutineTemplate(templateId: String): RoutineTemplate? = ROUTINE_TEMPLATES.firstOrNull { it.id == templateId }

fun routineTemplateToDraft(
    template: RoutineTemplate,
    exercises: List<DraftExercise>,
    makeLocalId: () -> String,
): RoutineDraft {
    val exercisesById = exercises.associateBy { it.id }

    return RoutineDraft(
        name = template.name,
        notes = "",
        exercises = template.exercises.map { templateExercise ->
            val exercise = exercisesById[templateExercise.exerciseId]
                ?: throw IllegalArgumentException("Template exercise not found: ${templateExercise.exerciseId}")

            RoutineExerciseDraft(
                localId = makeLocalId(),
                exerciseId = exercise.id,
                supersetGroupId = null,
                exercise = exercise.copy(),
                exerciseType = exercise.exerciseType,
                notes = null,
                sets = templateExercise.sets.map { set ->
                    RoutineSetDraft(
                        localId = makeLocalId(),
                        setType = set.setType,
                        targetWeight = set.targetWeight,
                        targetReps = set.targetReps,
                        targetDurationSeconds = set.targetDurationSeconds,
                        targetDistanceMeters = set.targetDistanceMeters,
                    )
                },
            )
        },
    )
}
