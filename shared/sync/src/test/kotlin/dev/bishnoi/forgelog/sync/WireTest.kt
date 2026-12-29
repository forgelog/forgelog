package dev.bishnoi.forgelog.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireTest {
    private fun rejected(payload: String): DecodeResult.Rejected = assertIs<DecodeResult.Rejected>(decodeWorkout(payload))

    @Test
    fun stampsEncodeAndOrder() {
        assertEquals("1700:phone", Stamp(1700, PHONE).encode())
        assertEquals(Stamp(1700, WATCH), Stamp.parse("1700:watch"))
        assertTrue(Stamp(5, PHONE) < Stamp(5, WATCH))
        assertTrue(Stamp(6, PHONE) > Stamp(5, WATCH))
        for (bad in listOf("", "5", "5:", ":phone", "x:phone", "-1:phone", "5:tablet", "5:phone:x")) assertNull(Stamp.parse(bad), bad)
    }

    @Test
    fun valuesWithTheLowestStampShareTheBaseAndOthersGoToChanges() {
        val base = sampleWorkout(exercises = 1, sets = 1)
        val edited = base.updateSetValues(5_000, PHONE, "e0s0", SetValuesPatch(weight = Patch.To(100.0)))
        val text = encodeWorkout(edited)
        assertTrue(text.contains("\"changes\":{\"weight\":\"5000:phone\"}"), text)
        assertTrue(text.contains("\"at\":\"1000:watch\""), text)
        assertEquals(edited, decodeOk(text))
    }

    @Test
    fun aMissingChangesKeyMeansTheBaseStamp() {
        val record = decodeOk(
            """{"protocol_version":3,"min_reader_version":3,"workout_id":"w","started_at_ms":1,
            "lifecycle":{"state":"active","at":"9:phone"},"fields":{"at":"7:watch","name":"x","changes":{"notes":"8:phone"}},
            "exercises":[{"id":"e","at":"3:phone","exercise_id":"x","exercise_name":"X","exercise_type":"t","position":0,"sets":[
              {"id":"s","at":"2:watch","position":0,"set_type":"normal","completed":false,"changes":{"weight":"4:phone","future":"bogus"}}]}]}""",
        )
        assertEquals(Stamp(7, WATCH), record.fields.name.stamp)
        assertEquals(Stamp(8, PHONE), record.fields.notes.stamp)
        assertEquals(Stamp(3, PHONE), record.liveExercises().single().position.stamp)
        val set = record.liveSet("s")
        assertEquals(Stamp(2, WATCH), set.position.stamp)
        assertEquals(Stamp(4, PHONE), set.weight.stamp)
        assertEquals(Stamp(2, WATCH), set.completion.stamp)
    }

    @Test
    fun unknownTypesStayStrings() {
        val record = sampleWorkout().setSetType(2_000, PHONE, "e0s0", "from-the-future")
        assertEquals("from-the-future", roundTrip(record).liveSet("e0s0").setType.value)
    }

    @Test
    fun tooNewReaderVersionIsRefusedBeforeAnythingElseIsRead() {
        val result = rejected("""{"protocol_version":9,"min_reader_version":4,"shape":"unknown"}""")
        assertTrue(result.tooNew)
        assertTrue(decodeWorkout("""{"protocol_version":3,"min_reader_version":3,"junk":1}""").let { it is DecodeResult.Rejected && !it.tooNew })
    }

    @Test
    fun rejectsPayloadsThatBreakTheRules() {
        val good = encodeWorkout(sampleWorkout(exercises = 1, sets = 1))
        fun mutate(from: String, to: String): String {
            assertTrue(good.contains(from), "$from not in $good")
            return good.replaceFirst(from, to)
        }
        val bad = listOf(
            mutate("\"workout_id\":\"w1\"", "\"workout_id\":\"  \""),
            mutate("\"started_at_ms\":1000", "\"started_at_ms\":-1"),
            mutate("\"position\":0", "\"position\":-1"),
            mutate("\"weight\":60.0", "\"weight\":\"60\""),
            mutate("\"weight\":60.0", "\"weight\":NaN"),
            mutate("\"weight\":60.0", "\"weight\":1e999"),
            mutate("\"completed\":false", "\"completed\":false,\"completed_at_ms\":5"),
            mutate("\"state\":\"active\"", "\"state\":\"finished\",\"ended_at_ms\":10"),
            mutate("\"state\":\"active\"", "\"state\":\"finished\""),
            mutate("\"id\":\"e0s0\"", "\"id\":\"\""),
            "not json",
            "[]",
            "null",
        )
        for (payload in bad) {
            assertIs<DecodeResult.Rejected>(decodeWorkout(payload), payload)
        }
    }

    @Test
    fun rejectsDuplicateIds() {
        val record = sampleWorkout(exercises = 2, sets = 2)
        val dupExercise = record.copy(exercises = record.exercises + record.exercises.first())
        val dupSetAcrossExercises = record.copy(
            exercises = record.liveExercises().let { (first, second) -> listOf(first, second.copy(sets = second.sets + first.sets.first())) },
        )
        for (broken in listOf(dupExercise, dupSetAcrossExercises)) assertIs<DecodeResult.Rejected>(decodeWorkout(encodeWorkout(broken)))
    }

    @Test
    fun acceptsUnsortedInputAndUnknownKeys() {
        val record = sampleWorkout(exercises = 2, sets = 2)
        val reversed = record.copy(exercises = record.exercises.reversed())
        assertEquals(record, decodeOk(encodeWorkout(reversed)))
        val withExtra = encodeWorkout(record).replaceFirst("{", "{\"added_later\":{\"a\":[1,2]},")
        assertEquals(record, decodeOk(withExtra))
    }

    @Test
    fun acksRoundTripAndValidate() {
        val acks = Acks(mapOf("w2" to 5, "w1" to 9))
        assertEquals(acks, (decodeAcks(encodeAcks(acks)) as DecodeResult.Ok).value)
        assertEquals(encodeAcks(acks), encodeAcks(Acks(mapOf("w1" to 9, "w2" to 5))))
        assertIs<DecodeResult.Rejected>(decodeAcks("""{"protocol_version":3,"min_reader_version":3,"acks":{"w":-1}}"""))
        assertTrue((decodeAcks("""{"protocol_version":4,"min_reader_version":4,"acks":{}}""") as DecodeResult.Rejected).tooNew)
    }

    @Test
    fun referencePayloadsRoundTripAndHashIsStable() {
        val routine = RoutinePayload(
            id = "r1",
            name = "Push",
            exercises = listOf(
                RoutineExercise("re2", "ex2", "Row", "weight_reps", 1, null, null, listOf(RoutineSet("rs2", 0, "normal", targetReps = 8))),
                RoutineExercise("re1", "ex1", "Bench", "weight_reps", 0, "g", "pause", listOf(RoutineSet("rs1", 0, "warmup", 40.0, 8))),
            ),
            records = listOf(RoutineRecord("ex2", "max_weight", 70.0), RoutineRecord("ex1", "max_weight", 100.0)),
        )
        val decoded = (decodeRoutine(encodeRoutine(routine)) as DecodeResult.Ok).value
        assertEquals(listOf("re1", "re2"), decoded.exercises.map { it.id })
        assertEquals(encodeRoutine(routine), encodeRoutine(decoded))
        assertEquals(routine.contentHash(), decoded.contentHash())
        assertEquals(16, routine.contentHash().length)
        assertTrue(routine.contentHash() != routine.copy(name = "Pull").contentHash())

        val list = RoutineList(listOf(routine.listEntry()), 5_000)
        assertEquals(list, (decodeRoutineList(encodeRoutineList(list)) as DecodeResult.Ok).value)
        val profile = ProfilePayload("A", "female", "1990-01-01", 170.0, 60.5)
        assertEquals(profile, (decodeProfile(encodeProfile(profile)) as DecodeResult.Ok).value)
    }

    @Test
    fun fnvMatchesPublishedTestVectors() {
        assertEquals("cbf29ce484222325", fnv1a64Hex(""))
        assertEquals("af63dc4c8601ec8c", fnv1a64Hex("a"))
        assertEquals("85944171f73967e8", fnv1a64Hex("foobar"))
    }
}
