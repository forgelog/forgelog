package dev.bishnoi.forgelog.sync

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MergePropertyTest {
    private val iterations = 400

    /** Three diverged copies of one workout: each device edits from a common start with its own clock. */
    private fun diverged(seed: Int): Triple<WorkoutRecord, WorkoutRecord, WorkoutRecord> {
        val rnd = Random(seed)
        var base = sampleWorkout(startedAtMs = 1_000)
        val shared = Editor(rnd, PHONE, 1_000, "base")
        repeat(rnd.nextInt(0, 5)) { base = shared.edit(base) }
        var forks = 0
        fun fork(writer: Writer, skew: Long): WorkoutRecord {
            val editor = Editor(rnd, writer, 1_000, "f${forks++}")
            var r = base
            repeat(rnd.nextInt(0, 12)) { r = editor.edit(r, skew) }
            return r
        }
        // The third copy is a second fork by the phone, so equal stamps with different values occur too.
        return Triple(fork(PHONE, rnd.nextLong(-500, 500)), fork(WATCH, rnd.nextLong(-500, 500)), fork(PHONE, rnd.nextLong(-500, 500)))
    }

    @Test
    fun mergeIsCommutative() {
        for (seed in 1..iterations) {
            val (a, b, _) = diverged(seed)
            assertEquals(merge(a, b), merge(b, a), "seed $seed")
        }
    }

    @Test
    fun mergeIsAssociative() {
        for (seed in 1..iterations) {
            val (a, b, c) = diverged(seed)
            assertEquals(merge(merge(a, b), c), merge(a, merge(b, c)), "seed $seed")
            assertEquals(merge(merge(a, b), c), merge(merge(c, a), b), "seed $seed")
        }
    }

    @Test
    fun mergeIsIdempotent() {
        for (seed in 1..iterations) {
            val (a, b, _) = diverged(seed)
            val m = merge(a, b)
            assertEquals(a, merge(a, a), "seed $seed")
            assertEquals(m, merge(m, m), "seed $seed")
            assertEquals(m, merge(m, a), "seed $seed")
            assertEquals(m, merge(b, m), "seed $seed")
        }
    }

    @Test
    fun mergedRecordKeepsTheInvariants() {
        for (seed in 1..iterations) {
            val (a, b, _) = diverged(seed)
            val m = merge(a, b)
            // A merge never invents a stamp, but can drop some (the stamps inside a deleted exercise).
            for (writer in Writer.entries) {
                val highest = listOfNotNull(a.revision(writer), b.revision(writer)).maxOrNull()
                assertTrue((m.revision(writer) ?: -1) <= (highest ?: -1), "seed $seed")
            }
            val setIds = m.liveExercises().flatMap { e -> e.sets.map { it.id } }
            assertEquals(setIds.size, setIds.toSet().size, "seed $seed")
            assertEquals(m.exercises.map { it.id }, m.exercises.map { it.id }.sorted())
        }
    }

    @Test
    fun encodingRoundTripsAndIsCanonical() {
        for (seed in 1..iterations) {
            val (a, b, c) = diverged(seed)
            for (record in listOf(a, b, c, merge(a, b), merge(merge(a, b), c))) {
                val text = encodeWorkout(record)
                val decoded = decodeOk(text)
                assertEquals(record, decoded, "seed $seed")
                assertEquals(text, encodeWorkout(decoded), "seed $seed")
            }
            // Equal states encode identically whichever way they were reached.
            assertEquals(encodeWorkout(merge(a, b)), encodeWorkout(merge(b, a)), "seed $seed")
        }
    }

    @Test
    fun decoderSortsUnsortedInput() {
        val record = sampleWorkout(exercises = 4, sets = 3)
        val shuffled = encodeWorkout(record)
            .let { decodeOk(it) }
            .let { it.copy(exercises = it.exercises.reversed().map { e -> if (e is ExerciseEntry.Live) e.copy(sets = e.sets.reversed()) else e }) }
        assertEquals(record, decodeOk(encodeWorkout(shuffled)))
    }

    /**
     * Two devices edit offline with skewed clocks, then trade copies in random order with drops,
     * duplicates and stale copies. Once the last copy from each side lands, both hold the same record.
     */
    @Test
    fun devicesAlwaysConverge() {
        var finishedOnBoth = 0
        for (seed in 1..iterations) {
            val rnd = Random(seed * 7919)
            val start = sampleWorkout(startedAtMs = 1_000, writer = PHONE)
            val phoneEditor = Editor(rnd, PHONE, 1_000, "p")
            val watchEditor = Editor(rnd, WATCH, 1_000, "w")
            val skew = mapOf(PHONE to rnd.nextLong(-2_000, 2_000), WATCH to rnd.nextLong(-2_000, 2_000))
            var phone = start
            var watch = start
            val phoneSent = mutableListOf(phone)
            val watchSent = mutableListOf(watch)
            repeat(rnd.nextInt(10, 40)) {
                when (rnd.nextInt(4)) {
                    0 -> { phone = phoneEditor.edit(phone, skew.getValue(PHONE)); phoneSent += phone }
                    1 -> { watch = watchEditor.edit(watch, skew.getValue(WATCH)); watchSent += watch }
                    2 -> if (rnd.nextInt(3) != 0) { // delivery to the watch: dropped, stale or duplicated
                        watch = merge(watch, phoneSent.random(rnd))
                        if (rnd.nextBoolean()) watch = merge(watch, phoneSent.random(rnd))
                        if (rnd.nextBoolean()) watchSent += watch
                    }
                    else -> if (rnd.nextInt(3) != 0) {
                        phone = merge(phone, watchSent.random(rnd))
                        if (rnd.nextBoolean()) phone = merge(phone, watchSent.random(rnd))
                        if (rnd.nextBoolean()) phoneSent += phone
                    }
                }
            }
            // Eventually the newest copy of each gets through, in either order, once or twice.
            val phoneFinal = phone
            val watchFinal = watch
            if (rnd.nextBoolean()) {
                watch = merge(watch, phoneFinal); phone = merge(phone, watchFinal)
            } else {
                phone = merge(phone, watchFinal); watch = merge(watch, phone)
                phone = merge(phone, watch)
            }
            assertEquals(phone, watch, "seed $seed")
            assertEquals(merge(phoneFinal, watchFinal), phone, "seed $seed")
            if (phone.lifecycle.value is Lifecycle.Finished) finishedOnBoth++
        }
        assertTrue(finishedOnBoth > 20, "the generator should exercise finishing too ($finishedOnBoth)")
    }
}
