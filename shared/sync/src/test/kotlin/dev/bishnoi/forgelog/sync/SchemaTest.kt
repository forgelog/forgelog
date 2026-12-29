package dev.bishnoi.forgelog.sync

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.networknt.schema.InputFormat
import com.networknt.schema.JsonSchema
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SchemaTest {
    private val mapper = ObjectMapper()
    private val schemaRoot: JsonNode = mapper.readTree(resourceText("sync-v3.schema.json"))
    private val factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7)

    /** A schema that validates against one named definition of the shared schema file. */
    private fun schemaFor(definition: String): JsonSchema {
        val root = schemaRoot.deepCopy<ObjectNode>()
        root.remove("oneOf")
        root.put("\$ref", "#/definitions/$definition")
        return factory.getSchema(root)
    }

    private fun errors(definition: String, payload: String) =
        schemaFor(definition).validate(payload, InputFormat.JSON).map { it.message }

    @Test
    fun theSchemaItselfIsValidDraft7() {
        val metaSchema = factory.getSchema(com.networknt.schema.SchemaLocation.of("http://json-schema.org/draft-07/schema#"))
        assertEquals(emptyList(), metaSchema.validate(schemaRoot).map { it.message })
    }

    @Test
    fun validFixturesPassAndMalformedOnesFail() {
        val types = mapOf(
            "workout" to "workout",
            "acks" to "acks",
            "routine-list" to "routineList",
            "routine" to "routine",
            "profile" to "profile",
        )
        for ((file, definition) in types) {
            val samples = resourceJson("fixtures/v3/$file-samples.json")
            for (sample in samples.items("valid") + samples.items("unknown_fields")) {
                assertEquals(emptyList(), errors(definition, sample.toString()), "$file ${sample.toString().take(80)}")
            }
            // The schema is looser than the decoder in places (duplicate ids, NaN), but must refuse these.
            val refusedBySchema = setOf(
                "name-is-a-number", "weight-is-a-string", "reps-is-fractional", "blank-workout-id", "blank-exercise-id",
                "blank-set-id", "negative-started-at", "negative-exercise-position", "negative-set-position", "negative-stamp",
                "stamp-with-unknown-writer", "stamp-without-writer", "completed-at-without-completed", "finished-without-ended-at",
                "unknown-lifecycle-state", "missing-lifecycle", "missing-set-position", "missing-exercise-id", "exercises-is-an-object",
                "negative-revision", "blank-id", "revision-is-a-string", "acks-is-a-list", "negative-published-at", "blank-hash",
                "id-is-a-number", "negative-position", "missing-set-type", "record-value-is-a-string", "name-is-null", "height-is-a-string",
                "name-missing", "missing-published-at",
            )
            for (sample in samples.items("malformed")) {
                val name = sample.getValue("name").toString().trim('"')
                if (name !in refusedBySchema) continue
                assertTrue(errors(definition, sample.payloadText()).isNotEmpty(), "$file $name should fail the schema")
            }
            for (sample in samples.items("too_new")) {
                if (sample.containsKey("completely")) continue
                assertTrue(errors(definition, sample.toString()).isNotEmpty(), "$file too new")
            }
        }
    }

    @Test
    fun generatedEncodingsValidate() {
        for (seed in 1..150) {
            val rnd = Random(seed)
            var record = sampleWorkout(startedAtMs = 1_000)
            val phone = Editor(rnd, PHONE, 1_000)
            val watch = Editor(rnd, WATCH, 1_000)
            repeat(rnd.nextInt(0, 25)) { record = if (rnd.nextBoolean()) phone.edit(record) else watch.edit(record) }
            assertEquals(emptyList(), errors("workout", encodeWorkout(record)), "seed $seed")
        }
        val routine = (decodeRoutine(resourceJson("fixtures/v3/routine-samples.json").items("valid").first().toString()) as DecodeResult.Ok).value
        assertEquals(emptyList(), errors("routine", encodeRoutine(routine)))
        assertEquals(emptyList(), errors("routineList", encodeRoutineList(RoutineList(listOf(routine.listEntry()), 10))))
        assertEquals(emptyList(), errors("acks", encodeAcks(Acks(mapOf("a" to 1, "b" to 0)))))
        assertEquals(emptyList(), errors("profile", encodeProfile(ProfilePayload("A", null, null, 170.5, null))))
    }
}
