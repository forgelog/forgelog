package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.db.MeasurementValueInput
import dev.bishnoi.forgelog.core.db.RecordMeasurementsInput
import dev.bishnoi.forgelog.core.util.jsToNumber
import dev.bishnoi.forgelog.core.util.jsTrim
import dev.bishnoi.forgelog.core.validation.toIsoDate
import dev.bishnoi.forgelog.mobile.AppServices
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

@Immutable
internal data class MeasurementFieldUi(
    val id: String,
    val name: String,
    val unit: String,
    val contentDescription: String,
    val testTag: String,
)

internal class RecordMeasurementsViewModel(private val services: AppServices) : ViewModel() {
    var types by mutableStateOf<List<MeasurementFieldUi>>(emptyList())
        private set

    /** Typed text per measurement type id; each row reads only its own entry. */
    val values = mutableStateMapOf<String, String>()

    /** Validation message per measurement type id. */
    val errors = mutableStateMapOf<String, String>()

    var date by mutableStateOf(LocalDate.now())
        private set
    var showDatePicker by mutableStateOf(false)
        private set
    var generalError by mutableStateOf<String?>(null)
        private set
    var saving by mutableStateOf(false)
        private set

    private val saved = Channel<Unit>(Channel.BUFFERED)

    /** Fires once after a successful save; the screen then goes back. */
    val savedEvents = saved.receiveAsFlow()

    val canSave: Boolean get() = !saving && types.isNotEmpty()

    /** Port of the `useFocusEffect` body: refreshes the list of types, keeping what was typed. */
    suspend fun load() {
        try {
            types = services.store().measurements.listCurrent().map {
                MeasurementFieldUi(
                    id = it.id,
                    name = it.name,
                    unit = it.canonicalUnit,
                    contentDescription = "${it.name} in ${it.canonicalUnit}",
                    testTag = "measurement-${it.id.replace('_', '-')}-input",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            generalError = "Could not load measurement types."
        }
    }

    fun updateValue(typeId: String, value: String) {
        values[typeId] = value
        errors.remove(typeId)
        generalError = null
    }

    fun openDatePicker() {
        showDatePicker = true
    }

    fun dismissDatePicker() {
        showDatePicker = false
    }

    fun onDatePicked(picked: LocalDate) {
        showDatePicker = false
        date = picked
    }

    fun save() {
        if (!canSave) return

        val nextErrors = LinkedHashMap<String, String>()
        val entries = ArrayList<MeasurementValueInput>()
        for (type in types) {
            val text = jsTrim(values[type.id] ?: "")
            if (text.isEmpty()) continue
            // JS `replace(',', '.')` only touches the first comma.
            val parsed = jsToNumber(text.replaceFirst(',', '.'))
            if (!parsed.isFinite()) {
                nextErrors[type.id] = "${type.name} must be a number."
            } else if (parsed < 0) {
                nextErrors[type.id] = "${type.name} must be zero or greater."
            } else {
                entries.add(MeasurementValueInput(type.id, parsed))
            }
        }

        errors.clear()
        errors.putAll(nextErrors)
        if (nextErrors.isNotEmpty()) return
        if (entries.isEmpty()) {
            generalError = "Enter at least one measurement."
            return
        }

        saving = true
        generalError = null
        val input = RecordMeasurementsInput(measuredAt = toIsoDate(date), values = entries)
        viewModelScope.launch {
            try {
                services.store().measurements.record(input)
                saved.send(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                generalError = e.message ?: "Could not save measurements."
                saving = false
            }
        }
    }
}
