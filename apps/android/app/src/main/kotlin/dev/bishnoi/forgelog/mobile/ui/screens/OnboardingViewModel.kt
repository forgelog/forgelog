package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.db.OnboardingProfile
import dev.bishnoi.forgelog.core.util.jsToNumber
import dev.bishnoi.forgelog.core.validation.BODYWEIGHT_MAX_KG
import dev.bishnoi.forgelog.core.validation.BODYWEIGHT_MIN_KG
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.ValidateNumberOptions
import dev.bishnoi.forgelog.core.validation.ValidateNumberResult
import dev.bishnoi.forgelog.core.validation.ValidateTextOptions
import dev.bishnoi.forgelog.core.validation.validateNumber
import dev.bishnoi.forgelog.core.validation.validateText
import dev.bishnoi.forgelog.mobile.AppServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Immutable
data class OnboardingErrors(
    val name: String? = null,
    val bodyweight: String? = null,
    val general: String? = null,
)

/**
 * State of [OnboardingScreen]. Text fields live in Compose snapshot state so typing never waits
 * on a flow hop (a delayed echo makes the cursor jump); nothing here touches the database until
 * Continue.
 */
class OnboardingViewModel(private val services: AppServices) : ViewModel() {
    var name by mutableStateOf("")
        private set
    var bodyweight by mutableStateOf("")
        private set
    var errors by mutableStateOf(OnboardingErrors())
        private set
    var saving by mutableStateOf(false)
        private set

    fun updateName(value: String) {
        name = value
    }

    fun updateBodyweight(value: String) {
        bodyweight = value
    }

    fun submit(onComplete: () -> Unit) {
        if (saving) return
        val nameResult = validateText(
            name,
            ValidateTextOptions(maxLength = NAME_MAX_LENGTH, fieldLabel = "Name", required = true),
        )
        val bodyweightResult = validateBodyweight(bodyweight)
        val next = OnboardingErrors(name = nameResult.error, bodyweight = bodyweightResult.error)
        errors = next
        if (next.name != null || next.bodyweight != null) return

        saving = true
        viewModelScope.launch {
            try {
                services.profile().completeOnboarding(
                    OnboardingProfile(name = nameResult.value, bodyweightKg = bodyweightResult.value),
                )
                onComplete()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errors = errors.copy(general = e.message ?: "Could not save your profile.")
            } finally {
                saving = false
            }
        }
    }
}

private fun validateBodyweight(text: String): ValidateNumberResult {
    val trimmed = text.trim()
    if (trimmed == "") return ValidateNumberResult(null, null)
    return validateNumber(
        jsToNumber(trimmed.replaceFirst(',', '.')),
        ValidateNumberOptions(BODYWEIGHT_MIN_KG, BODYWEIGHT_MAX_KG, "Bodyweight"),
    )
}
