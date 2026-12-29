package dev.bishnoi.forgelog.core.application

import dev.bishnoi.forgelog.core.db.MeasurementValueInput
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.db.RecordMeasurementsInput
import java.time.ZoneId

class ProfileUseCases(private val store: MobileStore) {
    /** Saves the profile and, when a bodyweight was given, records it as today's bodyweight measurement. */
    suspend fun completeOnboarding(input: OnboardingProfile) {
        store.runInTransaction { tx ->
            tx.profile.completeOnboarding(input)

            val bodyweight = input.bodyweightKg
            if (bodyweight != null) {
                tx.measurements.record(
                    RecordMeasurementsInput(
                        measuredAt = todayKey(),
                        values = listOf(MeasurementValueInput("bodyweight", bodyweight)),
                    ),
                )
            }
        }
    }

    private fun todayKey(): String {
        val today = store.database.clock.instant().atZone(ZoneId.systemDefault()).toLocalDate()
        return "%04d-%02d-%02d".format(java.util.Locale.ROOT, today.year, today.monthValue, today.dayOfMonth)
    }
}
