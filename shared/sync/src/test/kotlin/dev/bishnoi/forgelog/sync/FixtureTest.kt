package dev.bishnoi.forgelog.sync

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

private const val DIR = "fixtures/v3"

class FixtureTest {
    @Test
    fun mergeCasesMergeToTheExpectedRecordInBothOrders() {
        val cases = resourceJson("$DIR/merge-cases.json").jsonArray.objects()
        assertTrue(cases.size >= 10, "expected the scenario fixtures")
        for (case in cases) {
            val name = case.getValue("name").toString()
            val a = decodeOk(case.getValue("a").toString())
            val b = decodeOk(case.getValue("b").toString())
            val expected = decodeOk(case.getValue("expected").toString())
            assertEquals(expected, merge(a, b), name)
            assertEquals(expected, merge(b, a), name)
            assertEquals(expected, merge(expected, a), name)
            // The fixtures are written in canonical form.
            assertEquals(case.getValue("expected"), kotlinx.serialization.json.Json.parseToJsonElement(encodeWorkout(expected)), name)
        }
    }

    private fun check(type: String, decode: (String) -> DecodeResult<*>, canonical: (Any) -> String) {
        val file = resourceJson("$DIR/$type-samples.json")
        val valid = file.items("valid")
        assertTrue(valid.isNotEmpty())
        for (sample in valid) {
            val ok = assertIs<DecodeResult.Ok<*>>(decode(sample.toString()), "$type valid sample")
            val text = canonical(ok.value!!)
            // decoding followed by encoding is canonical
            val again = assertIs<DecodeResult.Ok<*>>(decode(text))
            assertEquals(ok.value, again.value)
            assertEquals(text, canonical(again.value!!))
        }
        for (sample in file.items("unknown_fields")) assertIs<DecodeResult.Ok<*>>(decode(sample.toString()), "$type unknown fields")
        for (sample in file.items("too_new")) {
            val rejected = assertIs<DecodeResult.Rejected>(decode(sample.toString()), "$type too new")
            assertTrue(rejected.tooNew, "$type too new")
        }
        for (sample in file.items("malformed")) {
            val name = sample.getValue("name").toString()
            val rejected = decode(sample.payloadText())
            if (rejected !is DecodeResult.Rejected) fail("$type should reject $name")
            assertTrue(!rejected.tooNew, "$type $name is malformed, not too new")
        }
    }

    @Test
    fun workoutSamples() = check("workout", ::decodeWorkout) { encodeWorkout(it as WorkoutRecord) }

    @Test
    fun acksSamples() = check("acks", ::decodeAcks) { encodeAcks(it as Acks) }

    @Test
    fun routineListSamples() = check("routine-list", ::decodeRoutineList) { encodeRoutineList(it as RoutineList) }

    @Test
    fun routineSamples() = check("routine", ::decodeRoutine) { encodeRoutine(it as RoutinePayload) }

    @Test
    fun profileSamples() = check("profile", ::decodeProfile) { encodeProfile(it as ProfilePayload) }

    @Test
    fun unknownFieldsAreIgnoredNotCarried() {
        val file = resourceJson("$DIR/workout-samples.json")
        val withExtras = decodeOk(file.items("unknown_fields").first().toString())
        assertTrue(!encodeWorkout(withExtras).contains("future"))
        val types = decodeOk(file.items("unknown_fields")[1].toString())
        assertEquals("hologram", types.liveExercises().single().exerciseType)
        assertEquals("mystery", types.liveSets().first().setType.value)
        assertTrue(file.jsonObject.containsKey("malformed"))
    }
}
