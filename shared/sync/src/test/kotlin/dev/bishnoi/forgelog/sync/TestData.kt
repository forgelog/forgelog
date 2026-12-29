package dev.bishnoi.forgelog.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.random.Random
import kotlin.test.fail

internal val PHONE = Writer.PHONE
internal val WATCH = Writer.WATCH

/** Reads a shared fixture from data/contracts (on the test classpath). */
internal fun resourceText(path: String): String =
    object {}.javaClass.getResourceAsStream("/$path")?.bufferedReader()?.use { it.readText() }
        ?: fail("Missing test resource $path")

internal fun resourceJson(path: String): JsonElement = Json.parseToJsonElement(resourceText(path))

internal fun decodeOk(payload: String): WorkoutRecord = when (val result = decodeWorkout(payload)) {
    is DecodeResult.Ok -> result.value
    is DecodeResult.Rejected -> fail("Expected a readable workout: ${result.reason}")
}

internal fun roundTrip(record: WorkoutRecord): WorkoutRecord = decodeOk(encodeWorkout(record))

/** A routine-like workout: [exercises] exercises with [sets] sets each, ids e0.., e0s0.. */
internal fun sampleWorkout(
    id: String = "w1",
    startedAtMs: Long = 1_000,
    writer: Writer = WATCH,
    exercises: Int = 2,
    sets: Int = 3,
): WorkoutRecord = startWorkout(
    workoutId = id,
    startedAtMs = startedAtMs,
    writer = writer,
    name = "Push",
    routineId = "r1",
    routineStructureVersion = 1,
    bodyweightKg = 80.0,
    exercises = (0 until exercises).map { e ->
        NewExercise(
            id = "e$e",
            exerciseId = "ex$e",
            exerciseName = "Exercise $e",
            exerciseType = "weight_reps",
            sets = (0 until sets).map { s -> NewSet(id = "e${e}s$s", weight = 60.0 + s, reps = 5) },
        )
    },
)

internal fun WorkoutRecord.liveExercises() = exercises.filterIsInstance<ExerciseEntry.Live>()
internal fun WorkoutRecord.liveSets() = liveExercises().flatMap { it.sets }.filterIsInstance<SetEntry.Live>()
internal fun WorkoutRecord.set(id: String): SetEntry = exercises.filterIsInstance<ExerciseEntry.Live>()
    .flatMap { it.sets }.first { it.id == id }
internal fun WorkoutRecord.liveSet(id: String): SetEntry.Live = set(id) as SetEntry.Live
internal fun WorkoutRecord.completed(id: String): Boolean = liveSet(id).completion.value.completed

/** Random edits as two devices would make them. Never fails: a step that does not apply is skipped. */
internal class Editor(private val rnd: Random, private val writer: Writer, private var clockMs: Long, private val tag: String = "") {
    private var counter = 0

    fun edit(record: WorkoutRecord, skewMs: Long = 0): WorkoutRecord {
        clockMs += rnd.nextLong(0, 40)
        val now = clockMs + skewMs
        if (!record.isActive) return record
        val liveEx = record.liveExercises()
        val liveSets = record.liveSets()
        fun newId(prefix: String) = "$prefix-$tag${writer.wire}-${counter++}"
        return when (rnd.nextInt(14)) {
            0 -> record.addExercise(now, writer, NewExercise(newId("e"), "ex${rnd.nextInt(5)}", "Ex", "weight_reps", sets = listOf(NewSet(newId("s")))))
            1, 2 -> liveEx.randomOrNull(rnd)?.let { record.addSet(now, writer, it.id, NewSet(newId("s"), weight = rnd.nextInt(20, 100).toDouble())) }
            3, 4 -> liveSets.randomOrNull(rnd)?.let {
                record.updateSetValues(now, writer, it.id, SetValuesPatch(weight = Patch.To(rnd.nextInt(20, 120) / 2.0), reps = if (rnd.nextBoolean()) Patch.To(rnd.nextInt(1, 12)) else Patch.Keep))
            }
            5, 6, 7 -> liveSets.randomOrNull(rnd)?.let { record.setSetCompleted(now, writer, it.id, rnd.nextBoolean()) }
            8 -> liveSets.randomOrNull(rnd)?.let { record.setSetType(now, writer, it.id, listOf("normal", "warmup", "dropset", "failure", "future-type").random(rnd)) }
            9 -> if (rnd.nextInt(3) == 0) liveSets.randomOrNull(rnd)?.let { record.deleteSet(now, writer, it.id) } else null
            10 -> if (rnd.nextInt(4) == 0) liveEx.randomOrNull(rnd)?.let { record.deleteExercise(now, writer, it.id) } else null
            11 -> if (liveEx.size > 1) record.reorderExercises(now, writer, liveEx.map { it.id }.shuffled(rnd)) else null
            12 -> record.rename(now, writer, "Workout ${rnd.nextInt(6)}")
            else -> when (rnd.nextInt(12)) {
                0 -> record.finish(now, writer)
                1 -> record.discard(now, writer)
                else -> record
            }
        } ?: record
    }
}

internal fun <T> List<T>.randomOrNull(rnd: Random): T? = if (isEmpty()) null else this[rnd.nextInt(size)]

/** Parses an object out of a fixture and re-serialises it. */
internal fun JsonElement.text(): String = toString()

internal fun JsonElement.items(key: String): List<JsonObject> = jsonObject.getValue(key).jsonArray.map { it.jsonObject }

internal fun JsonObject.payloadText(): String =
    (this["payload_text"] as? JsonPrimitive)?.content ?: getValue("payload").toString()

internal fun JsonArray.objects(): List<JsonObject> = map { it.jsonObject }
