package dev.bishnoi.forgelog.core.application

import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Port of application/__tests__/profile.test.ts. */
class ProfileUseCasesTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store
    private val useCases by lazy { ProfileUseCases(store) }

    @Test
    fun `completeOnboarding seeds bodyweight as a measurement when provided`() = runBlocking {
        useCases.completeOnboarding(OnboardingProfile("Jordan", 75.0))

        val profile = store.profile.get()
        assertEquals("Jordan", profile.name)
        assertEquals(75.0, profile.bodyweightKg)
        assertEquals(75.0, store.measurements.listCurrent().first { it.id == "bodyweight" }.current?.canonicalValue)
    }

    @Test
    fun `completeOnboarding does not seed a bodyweight measurement when skipped`() = runBlocking {
        useCases.completeOnboarding(OnboardingProfile("Jordan", null))

        val profile = store.profile.get()
        assertEquals("Jordan", profile.name)
        assertNull(profile.bodyweightKg)
        assertNull(store.measurements.listCurrent().first { it.id == "bodyweight" }.current)
    }
}
