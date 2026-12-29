package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.ProfileUpdate
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.util.jsToNumber
import dev.bishnoi.forgelog.core.util.jsTrim
import dev.bishnoi.forgelog.core.validation.HEIGHT_MAX_CM
import dev.bishnoi.forgelog.core.validation.HEIGHT_MIN_CM
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.ValidateNumberOptions
import dev.bishnoi.forgelog.core.validation.ValidateNumberResult
import dev.bishnoi.forgelog.core.validation.parseIsoDate
import dev.bishnoi.forgelog.core.validation.toIsoDate
import dev.bishnoi.forgelog.core.validation.validateBirthDate
import dev.bishnoi.forgelog.core.validation.validateNumber
import dev.bishnoi.forgelog.mobile.AppServices
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal class EditProfileViewModel(private val services: AppServices) : ViewModel() {
    var loaded by mutableStateOf(false)
        private set
    var name by mutableStateOf("")
        private set
    var sex by mutableStateOf<Sex?>(null)
        private set
    var birthDate by mutableStateOf<LocalDate?>(null)
        private set
    var heightCm by mutableStateOf("")
        private set
    var showDatePicker by mutableStateOf(false)
        private set
    var generalError by mutableStateOf<String?>(null)
        private set
    var heightError by mutableStateOf<String?>(null)
        private set
    var birthDateError by mutableStateOf<String?>(null)
        private set

    private val saved = Channel<Unit>(Channel.BUFFERED)

    /** Fires once after a successful save; the screen then goes back. */
    val savedEvents = saved.receiveAsFlow()

    private var populated = false

    /**
     * Port of the `useFocusEffect` body. RN reloads on every focus, but nothing is pushed above
     * this screen (the date picker is a dialog), so focus happens once. Here STARTED also happens
     * when the app returns from the background, which must not overwrite the user's edits.
     */
    suspend fun load() {
        if (populated) return
        loaded = false
        try {
            val profile = services.store().profile.get()
            name = profile.name
            sex = profile.sex
            birthDate = profile.birthDate?.takeIf { it.isNotEmpty() }?.let(::parseIsoDate)
            heightCm = profile.heightCm?.let(::jsNumberToString) ?: ""
            generalError = null
            heightError = null
            birthDateError = null
            loaded = true
            populated = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // RN leaves the rejection unhandled and the form unloaded (Save does nothing).
        }
    }

    fun onNameChange(value: String) {
        name = value.take(NAME_MAX_LENGTH)
    }

    fun onHeightChange(value: String) {
        heightCm = value
    }

    fun toggleSex(option: Sex) {
        sex = if (sex == option) null else option
    }

    fun openDatePicker() {
        showDatePicker = true
    }

    fun dismissDatePicker() {
        showDatePicker = false
    }

    /** RN `handleDateChange` for a confirmed pick. */
    fun onBirthDatePicked(date: LocalDate) {
        showDatePicker = false
        val result = validateBirthDate(date)
        birthDateError = result.error
        if (result.error == null) birthDate = date
    }

    fun validateHeight(): ValidateNumberResult {
        val result = validateNumber(
            parseOptionalNumber(heightCm),
            ValidateNumberOptions(HEIGHT_MIN_CM, HEIGHT_MAX_CM, "Height"),
        )
        heightError = result.error
        return result
    }

    fun save() {
        if (!loaded) return
        val heightResult = validateHeight()
        if (heightResult.error != null) return

        val patch = ProfileUpdate(
            name = Opt.Of(name),
            sex = Opt.Of(sex),
            birthDate = Opt.Of(birthDate?.let(::toIsoDate)),
            heightCm = Opt.Of(heightResult.value),
        )
        viewModelScope.launch {
            try {
                services.store().profile.update(patch)
                saved.send(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                generalError = e.message ?: "Could not save."
            }
        }
    }

    private fun parseOptionalNumber(text: String): Double? {
        val trimmed = jsTrim(text)
        if (trimmed == "") return null
        return jsToNumber(trimmed.replaceFirst(',', '.'))
    }
}
