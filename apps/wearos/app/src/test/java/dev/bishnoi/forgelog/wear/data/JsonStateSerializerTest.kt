package dev.bishnoi.forgelog.wear.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonStateSerializerTest {
    @Test
    fun `reference state round trips and ignores additive fields`() = runBlocking {
        val state = ReferenceState(receivedAtMs = 123L)
        val output = ByteArrayOutputStream()
        ReferenceStateSerializer.writeTo(state, output)

        val withUnknownField = output.toString(Charsets.UTF_8.name()).dropLast(1) + ",\"future_field\":true}"

        assertEquals(state, ReferenceStateSerializer.readFrom(ByteArrayInputStream(withUnknownField.toByteArray())))
    }

    @Test
    fun `workout state round trips and ignores additive fields`() = runBlocking {
        val state = WorkoutState(
            open = mapOf("p1" to phoneStartedWorkout("p1")),
            acknowledged = mapOf("p1" to 7),
            savedPeerRevisions = mapOf("p1" to 9, "gone" to 3),
            closed = listOf(ClosedWorkout("gone", 5)),
            uiOverlay = mapOf("p1" to WorkoutUiOverlay(initialRecords = mapOf("e" to mapOf("max_weight" to 1.5)))),
        )
        val output = ByteArrayOutputStream()
        WorkoutStateSerializer.writeTo(state, output)
        val text = output.toString(Charsets.UTF_8.name())

        assertTrue(text.contains("\"formatVersion\":1"))
        assertEquals(state, WorkoutStateSerializer.readFrom(ByteArrayInputStream((text.dropLast(1) + ",\"x\":1}").toByteArray())))
    }

    @Test
    fun `an unreadable stored workout makes the file corrupt`() {
        val json = """{"formatVersion":1,"open":["{\"not\":\"a workout\"}"]}"""

        assertThrows(CorruptionException::class.java) {
            runBlocking { WorkoutStateSerializer.readFrom(ByteArrayInputStream(json.toByteArray())) }
        }
    }

    @Test
    fun `unsupported local format versions are corrupt rather than silently accepted`() {
        for (serializer in listOf(ReferenceStateSerializer, WorkoutStateSerializer)) {
            assertThrows(CorruptionException::class.java) {
                runBlocking { serializer.readFrom(ByteArrayInputStream("{\"formatVersion\":99}".toByteArray())) }
            }
        }
    }

    @Test
    fun `corrupt reference file resets while corrupt workout file stays untouched`() = runBlocking {
        val directory = Files.createTempDirectory("wear-corruption").toFile()
        val referenceFile = File(directory, "reference.json").apply { writeText("not-json") }
        val workoutFile = File(directory, "workouts.json").apply { writeText("not-json") }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val referenceStore = DataStoreFactory.create(
                serializer = ReferenceStateSerializer,
                corruptionHandler = ReplaceFileCorruptionHandler { ReferenceState() },
                scope = scope,
                produceFile = { referenceFile },
            )
            val workoutStore = DataStoreFactory.create(serializer = WorkoutStateSerializer, scope = scope, produceFile = { workoutFile })

            assertEquals(ReferenceState(), referenceStore.data.first())
            assertThrows(CorruptionException::class.java) { runBlocking { workoutStore.data.first() } }
            assertEquals("not-json", workoutFile.readText())
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `an unreadable workout file is copied aside before it is replaced`() = runBlocking {
        val directory = Files.createTempDirectory("wear-corrupt-copy").toFile()
        val file = File(directory, "workouts.json").apply { writeText("{broken") }
        val logs = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = DataStoreFactory.create(
                serializer = WorkoutStateSerializer,
                corruptionHandler = ReplaceFileCorruptionHandler {
                    preserveUnreadableFile(file) { message, _ -> logs += message }
                    WorkoutState()
                },
                scope = scope,
                produceFile = { file },
            )

            assertEquals(WorkoutState(), store.data.first())
            assertEquals("{broken", File(directory, "workouts.corrupt.json").readText())
            assertEquals(1, logs.size)
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    }

    @Test
    fun `only the first unreadable copy is kept and a missing file is no error`() {
        val directory = Files.createTempDirectory("wear-corrupt-once").toFile()
        val file = File(directory, "workouts.json")
        val logs = mutableListOf<String>()
        try {
            preserveUnreadableFile(file) { message, _ -> logs += message }
            assertEquals(0, logs.size)

            file.writeText("first")
            preserveUnreadableFile(file) { message, _ -> logs += message }
            file.writeText("second")
            preserveUnreadableFile(file) { message, _ -> logs += message }

            assertEquals("first", File(directory, "workouts.corrupt.json").readText())
            assertEquals(2, logs.size)
        } finally {
            directory.deleteRecursively()
        }
    }
}
