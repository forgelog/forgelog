package dev.bishnoi.forgelog.core.support

import dev.bishnoi.forgelog.sync.NewExercise
import dev.bishnoi.forgelog.sync.NewSet
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.sync.setSetCompleted
import dev.bishnoi.forgelog.sync.startWorkout
import dev.bishnoi.forgelog.sync.updateSetValues
import dev.bishnoi.forgelog.sync.SetValuesPatch
import dev.bishnoi.forgelog.sync.Patch

/** A workout with one exercise ("e-<id>") and [sets] open sets ("s-<id>-0", ...) of 100 x 5. */
fun record(
    id: String = "w1",
    startedAtMs: Long = 1_000,
    writer: Writer = Writer.WATCH,
    exerciseId: String = "ex1",
    exerciseType: String = "weight_reps",
    sets: Int = 1,
): WorkoutRecord = startWorkout(
    workoutId = id,
    startedAtMs = startedAtMs,
    writer = writer,
    name = "Workout $id",
    exercises = listOf(
        NewExercise(
            id = "e-$id",
            exerciseId = exerciseId,
            exerciseName = "Exercise $exerciseId",
            exerciseType = exerciseType,
            sets = (0 until sets).map { NewSet(id = "s-$id-$it", weight = 100.0, reps = 5) },
        ),
    ),
)

fun WorkoutRecord.complete(setId: String, atMs: Long, writer: Writer): WorkoutRecord = setSetCompleted(atMs, writer, setId, true)

fun WorkoutRecord.withWeight(setId: String, weight: Double, atMs: Long, writer: Writer): WorkoutRecord =
    updateSetValues(atMs, writer, setId, SetValuesPatch(weight = Patch.To(weight)))
