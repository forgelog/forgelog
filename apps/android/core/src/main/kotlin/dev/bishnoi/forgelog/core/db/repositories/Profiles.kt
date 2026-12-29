package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.db.Profile
import dev.bishnoi.forgelog.core.db.ProfileUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.ThemeMode
import dev.bishnoi.forgelog.core.util.jsTrim
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.core.validation.BODYWEIGHT_MAX_KG
import dev.bishnoi.forgelog.core.validation.BODYWEIGHT_MIN_KG
import dev.bishnoi.forgelog.core.validation.HEIGHT_MAX_CM
import dev.bishnoi.forgelog.core.validation.HEIGHT_MIN_CM
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.ValidateNumberOptions
import dev.bishnoi.forgelog.core.validation.ValidateTextOptions
import dev.bishnoi.forgelog.core.validation.validateBirthDateIso
import dev.bishnoi.forgelog.core.validation.validateNumber
import dev.bishnoi.forgelog.core.validation.validateText

object Profiles {
    suspend fun hasCompletedOnboarding(db: DatabaseExecutor): Boolean {
        val name = db.first("SELECT name FROM profile WHERE id = 0") { it.text(0) } ?: return false
        return jsTrim(name).isNotEmpty()
    }

    suspend fun completeOnboarding(db: DatabaseExecutor, input: OnboardingProfile) {
        val name = validateText(
            input.name,
            ValidateTextOptions(maxLength = NAME_MAX_LENGTH, required = true, fieldLabel = "Name"),
        )
        if (name.error != null) throw IllegalArgumentException(name.error)

        val bodyweightValue: Double?
        if (input.bodyweightKg == null) {
            bodyweightValue = null
        } else {
            val bodyweight = validateNumber(
                input.bodyweightKg,
                ValidateNumberOptions(BODYWEIGHT_MIN_KG, BODYWEIGHT_MAX_KG, "Bodyweight"),
            )
            if (bodyweight.error != null) throw IllegalArgumentException(bodyweight.error)
            bodyweightValue = bodyweight.value
        }

        db.run(
            """INSERT INTO profile (id, name, bodyweight_kg)
               VALUES (0, ?, ?)
               ON CONFLICT(id) DO UPDATE SET name = excluded.name, bodyweight_kg = excluded.bodyweight_kg""",
            name.value,
            bodyweightValue,
        )
    }

    suspend fun getProfile(db: DatabaseExecutor): Profile {
        val row = db.first(
            "SELECT name, theme_mode, sex, birth_date, height_cm, bodyweight_kg FROM profile WHERE id = 0",
        ) {
            Profile(
                name = it.text(0),
                themeMode = ThemeMode.fromWire(it.text(1)) ?: ThemeMode.SYSTEM,
                sex = it.textOrNull(2)?.let(Sex::fromWire),
                birthDate = it.textOrNull(3),
                heightCm = it.doubleOrNull(4),
                bodyweightKg = it.doubleOrNull(5),
            )
        }
        return row ?: Profile("", ThemeMode.SYSTEM, null, null, null, null)
    }

    suspend fun updateProfile(db: DatabaseExecutor, patch: ProfileUpdate) {
        val sets = ArrayList<String>()
        val args = ArrayList<Any?>()

        val name = patch.name
        if (name is Opt.Of) {
            val (value, error) = validateText(
                name.value,
                ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Name"),
            )
            if (error != null) throw IllegalArgumentException(error)
            sets.add("name = ?")
            args.add(value)
        }

        val sex = patch.sex
        if (sex is Opt.Of) {
            sets.add("sex = ?")
            args.add(sex.value?.wire)
        }

        val birthDate = patch.birthDate
        if (birthDate is Opt.Of) {
            val (value, error) = validateBirthDateIso(birthDate.value)
            if (error != null) throw IllegalArgumentException(error)
            sets.add("birth_date = ?")
            args.add(value)
        }

        val heightCm = patch.heightCm
        if (heightCm is Opt.Of) {
            val (value, error) = validateNumber(
                heightCm.value,
                ValidateNumberOptions(HEIGHT_MIN_CM, HEIGHT_MAX_CM, "Height"),
            )
            if (error != null) throw IllegalArgumentException(error)
            sets.add("height_cm = ?")
            args.add(value)
        }

        if (sets.isEmpty()) return

        db.run("UPDATE profile SET ${sets.joinToString(", ")} WHERE id = 0", *args.toTypedArray())
    }

    suspend fun setProfileName(db: DatabaseExecutor, name: String) {
        val (value, error) = validateText(name, ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Name"))
        if (error != null) throw IllegalArgumentException(error)
        db.run("UPDATE profile SET name = ? WHERE id = 0", value)
    }

    suspend fun getThemeMode(db: DatabaseExecutor): ThemeMode =
        db.first("SELECT theme_mode FROM profile WHERE id = 0") { ThemeMode.fromWire(it.text(0)) ?: ThemeMode.SYSTEM }
            ?: ThemeMode.SYSTEM

    suspend fun setThemeMode(db: DatabaseExecutor, mode: ThemeMode) {
        db.run("UPDATE profile SET theme_mode = ? WHERE id = 0", mode.wire)
    }
}
