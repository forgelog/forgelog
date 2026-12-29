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
import dev.bishnoi.forgelog.core.sync.ContractShapes
import dev.bishnoi.forgelog.core.sync.toJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Port of db/repositories/__tests__/sync.test.ts (Ajv is replaced by the hand-written ContractShapes). */
class SyncRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store

    @Test
    fun `reference snapshot matches the shared contract without exposing app-only profile state`() = runBlocking {
        store.profile.completeOnboarding(OnboardingProfile("Jordan", 80.0))
        store.profile.update(ProfileUpdate(sex = Opt.Of(Sex.MALE), birthDate = Opt.Of("1990-03-14"), heightCm = Opt.Of(180.0)))
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")
        store.routines.saveDraft(
            SaveRoutineDraftInput(
                name = "Watch Push",
                notes = null,
                exercises = listOf(
                    SaveRoutineExerciseInput(
                        exerciseId = bench.id,
                        exerciseType = "weight_reps",
                        notes = null,
                        sets = listOf(SaveRoutineSetInput(SetType.NORMAL, 60.0, 8, null, null)),
                    ),
                ),
            ),
        )
        rule.db.run(
            """INSERT INTO personal_records (id, exercise_id, record_type, value, logged_set_id, achieved_at)
               VALUES ('manual-pr', ?, 'max_weight', 62.5, NULL, '2026-01-01T00:00:00.000Z')""",
            bench.id,
        )

        val snapshot = store.sync.getSnapshot()
        val json = snapshot.toJson()

        assertTrue(ContractShapes.isValidSyncSnapshot(json))
        assertEquals(2, snapshot.protocolVersion)
        assertEquals(SyncProfile("Jordan", Sex.MALE, "1990-03-14", 180.0, 80.0), snapshot.profile)
        val profile = json["profile"]!!.jsonObject
        assertEquals("Jordan", profile["name"]!!.jsonPrimitive.content)
        assertEquals("male", profile["sex"]!!.jsonPrimitive.content)
        assertEquals("1990-03-14", profile["birth_date"]!!.jsonPrimitive.content)
        assertFalse(profile.containsKey("themeMode"))
        assertFalse(profile.containsKey("theme_mode"))
    }
}
