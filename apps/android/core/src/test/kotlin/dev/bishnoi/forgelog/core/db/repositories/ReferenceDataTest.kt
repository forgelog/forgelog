package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.ProfileUpdate
import dev.bishnoi.forgelog.core.db.SaveRoutineDraftInput
import dev.bishnoi.forgelog.core.db.SaveRoutineExerciseInput
import dev.bishnoi.forgelog.core.db.SaveRoutineSetInput
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.support.StoreRule
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.ProfilePayload
import dev.bishnoi.forgelog.sync.RoutineRecord
import dev.bishnoi.forgelog.sync.decodeRoutine
import dev.bishnoi.forgelog.sync.encodeRoutine
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What the phone publishes for the watch, read from the database. */
class ReferenceDataTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store

    private fun draft(name: String, exerciseIds: List<String>, sets: Int = 5) = SaveRoutineDraftInput(
        name = name,
        notes = null,
        exercises = exerciseIds.map { id ->
            SaveRoutineExerciseInput(
                exerciseId = id,
                exerciseType = "weight_reps",
                notes = "note",
                sets = (0 until sets).map { SaveRoutineSetInput(SetType.NORMAL, 60.0 + it, 8, null, null) },
            )
        },
    )

    @Test
    fun `routines carry their targets and the records of their exercises, and the profile only what the watch uses`() = runBlocking<Unit> {
        store.profile.completeOnboarding(OnboardingProfile("Jordan", 80.0))
        store.profile.update(ProfileUpdate(sex = Opt.Of(Sex.MALE), birthDate = Opt.Of("1990-03-14"), heightCm = Opt.Of(180.0)))
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        store.routines.saveDraft(draft("Watch Push", listOf(bench.id), sets = 1))
        rule.db.run(
            """INSERT INTO personal_records (id, exercise_id, record_type, value, logged_set_id, achieved_at)
               VALUES ('manual-pr', ?, 'max_weight', 62.5, NULL, '2026-01-01T00:00:00.000Z')""",
            bench.id,
        )

        val snapshot = store.referenceData()

        assertEquals(ProfilePayload("Jordan", "male", "1990-03-14", 180.0, 80.0), snapshot.profile)
        val routine = snapshot.routines.single()
        assertEquals("Watch Push", routine.name)
        assertEquals(listOf(RoutineRecord(bench.id, "max_weight", 62.5)), routine.records)
        val set = routine.exercises.single().sets.single()
        assertEquals(listOf(60.0, 8), listOf(set.targetWeight, set.targetReps))
        assertIs<DecodeResult.Ok<*>>(decodeRoutine(encodeRoutine(routine)))
    }

    @Test
    fun `sixty large routines are sixty small items`() = runBlocking<Unit> {
        val exercises = store.exercises.list().take(12).map { it.id }
        repeat(60) { store.routines.saveDraft(draft("Routine $it", exercises, sets = 6)) }

        val routines = store.referenceData().routines

        assertEquals(60, routines.size)
        val sizes = routines.map { encodeRoutine(it).toByteArray().size }
        assertTrue(sizes.max() < 50_000, "largest item is ${sizes.max()} bytes")
    }
}
