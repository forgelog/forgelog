package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.db.Profile
import dev.bishnoi.forgelog.core.db.ProfileUpdate
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.core.db.ThemeMode
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Port of db/repositories/__tests__/profile.test.ts. The TS file drives the repository through a
 * fake executor and asserts on the SQL it issued; here the same scenarios run against a real
 * database and assert the persisted outcome instead.
 */
class ProfileRepositoryTest {
    @get:Rule val rule = StoreRule()
    private val db get() = rule.db
    private val profile get() = rule.store.profile

    private suspend fun setRow(name: String, themeMode: String = "system", sex: String? = null, birth: String? = null, height: Double? = null, weight: Double? = null) {
        db.run("DELETE FROM profile")
        db.run(
            "INSERT INTO profile (id, name, theme_mode, sex, birth_date, height_cm, bodyweight_kg) VALUES (0, ?, ?, ?, ?, ?, ?)",
            name, themeMode, sex, birth, height, weight,
        )
    }

    // getProfile
    @Test
    fun `getProfile maps a full row to a Profile`() = runBlocking {
        setRow("Jamie Lee", "dark", "female", "1990-06-15", 170.0, 65.0)
        assertEquals(Profile("Jamie Lee", ThemeMode.DARK, Sex.FEMALE, "1990-06-15", 170.0, 65.0), profile.get())
    }

    @Test
    fun `getProfile defaults unset fields when the row has nulls`() = runBlocking {
        setRow("", "system")
        assertEquals(Profile("", ThemeMode.SYSTEM, null, null, null, null), profile.get())
    }

    // onboarding
    @Test
    fun `onboarding requires a populated name but allows bodyweight to be skipped`() = runBlocking {
        val blank = assertFailsWith<IllegalArgumentException> { profile.completeOnboarding(OnboardingProfile(" ", 70.0)) }
        assertEquals("Name is required.", blank.message)
        val light = assertFailsWith<IllegalArgumentException> { profile.completeOnboarding(OnboardingProfile("Jamie", 10.0)) }
        assertTrue(Regex("between 20 and 400").containsMatchIn(light.message!!))
        profile.completeOnboarding(OnboardingProfile("Jamie", null))
        assertEquals(null, profile.get().bodyweightKg)
    }

    @Test
    fun `onboarding upserts the onboarding profile`() = runBlocking {
        profile.completeOnboarding(OnboardingProfile("  Jamie Lee  ", 65.0))
        assertEquals("Jamie Lee", profile.get().name)
        assertEquals(65.0, profile.get().bodyweightKg)
        // Second call updates the same row (ON CONFLICT(id) DO UPDATE).
        profile.completeOnboarding(OnboardingProfile("Jamie L", 66.0))
        assertEquals(1, db.first("SELECT COUNT(*) FROM profile") { it.int(0) })
        assertEquals(Profile("Jamie L", ThemeMode.SYSTEM, null, null, null, 66.0), profile.get())
    }

    @Test
    fun `onboarding treats a populated profile row as onboarded`() = runBlocking {
        setRow("Jamie Lee", weight = 65.0)
        assertTrue(profile.hasCompletedOnboarding())
        setRow("Jamie Lee", weight = null)
        assertTrue(profile.hasCompletedOnboarding())
        setRow("", weight = null)
        assertFalse(profile.hasCompletedOnboarding())
        db.run("DELETE FROM profile")
        assertFalse(profile.hasCompletedOnboarding())
    }

    // updateProfile
    @Test
    fun `updateProfile allows clearing the name to empty`() = runBlocking {
        setRow("Jamie")
        profile.update(ProfileUpdate(name = Opt.Of("   ")))
        assertEquals("", profile.get().name)
    }

    @Test
    fun `updateProfile rejects a name over the max length`() = runBlocking {
        setRow("Jamie")
        val error = assertFailsWith<IllegalArgumentException> { profile.update(ProfileUpdate(name = Opt.Of("a".repeat(101)))) }
        assertTrue(Regex("characters or fewer").containsMatchIn(error.message!!))
    }

    @Test
    fun `updateProfile rejects an out-of-range height`() = runBlocking {
        setRow("Jamie")
        val error = assertFailsWith<IllegalArgumentException> { profile.update(ProfileUpdate(heightCm = Opt.Of(10.0))) }
        assertTrue(Regex("between 50 and 250").containsMatchIn(error.message!!))
    }

    @Test
    fun `updateProfile writes only the patched fields`() = runBlocking {
        setRow("Jamie", "dark", "male", "1990-06-15", 170.0, 65.0)
        profile.update(ProfileUpdate(sex = Opt.Of(Sex.PREFER_NOT_TO_SAY), heightCm = Opt.Of(180.0)))
        assertEquals(Profile("Jamie", ThemeMode.DARK, Sex.PREFER_NOT_TO_SAY, "1990-06-15", 180.0, 65.0), profile.get())
    }

    @Test
    fun `updateProfile allows clearing a nullable field back to null`() = runBlocking {
        setRow("Jamie", birth = "1990-06-15")
        profile.update(ProfileUpdate(birthDate = Opt.Of(null)))
        assertEquals(null, profile.get().birthDate)
    }

    @Test
    fun `updateProfile rejects a birth date before 1900, even bypassing client-side validation`() = runBlocking {
        setRow("Jamie")
        val error = assertFailsWith<IllegalArgumentException> { profile.update(ProfileUpdate(birthDate = Opt.Of("1899-12-31"))) }
        assertTrue(Regex("after 1900").containsMatchIn(error.message!!))
    }

    @Test
    fun `updateProfile rejects a malformed birth date string`() = runBlocking {
        setRow("Jamie")
        val error = assertFailsWith<IllegalArgumentException> { profile.update(ProfileUpdate(birthDate = Opt.Of("not-a-date"))) }
        assertEquals("Birth date is invalid.", error.message)
    }
}
