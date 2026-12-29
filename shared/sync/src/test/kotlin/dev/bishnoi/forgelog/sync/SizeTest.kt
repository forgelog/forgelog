package dev.bishnoi.forgelog.sync

import kotlin.test.Test
import kotlin.test.assertTrue

class SizeTest {
    @Test
    fun aBigWorkoutWithManyEditsStaysSmall() {
        var record = sampleWorkout(exercises = 10, sets = 20, startedAtMs = 1_000, writer = PHONE)
        var now = 2_000L
        // Half of the 200 sets edited: weight, reps, completion, alternating devices.
        for ((index, set) in record.liveSets().map { it.id }.withIndex()) {
            if (index % 2 == 0) continue
            val writer = if (index % 4 == 1) PHONE else WATCH
            record = record
                .updateSetValues(now++, writer, set, SetValuesPatch(weight = Patch.To(100.0 + index), reps = Patch.To(8)))
                .setSetCompleted(now++, writer, set, true)
        }
        val bytes = encodeWorkout(record).encodeToByteArray().size
        println("SIZE: 10 exercises x 20 sets, 100 sets edited -> $bytes bytes")
        assertTrue(bytes < 100_000, "$bytes bytes")
    }
}
