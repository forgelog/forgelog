package dev.bishnoi.forgelog.wear.data

import dev.bishnoi.forgelog.sync.NewExercise
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.startWorkout

/** A workout as the phone starts it: its own ids, one exercise with two sets. */
fun phoneStartedWorkout(id: String, startedAtMs: Long = 1_000): WorkoutRecord = startWorkout(
    workoutId = id,
    startedAtMs = startedAtMs,
    writer = Writer.PHONE,
    name = "Phone workout",
    routineId = "r1",
    routineStructureVersion = 1,
    exercises = listOf(
        NewExercise(
            id = "$id-e1",
            exerciseId = "ex1",
            exerciseName = "Bench Press",
            exerciseType = "weight_reps",
            sets = listOf(NewSet("$id-s1", weight = 60.0, reps = 5), NewSet("$id-s2", weight = 60.0, reps = 5)),
        ),
    ),
)
