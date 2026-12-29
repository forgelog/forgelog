package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import dev.bishnoi.forgelog.core.db.CurrentMeasurement
import dev.bishnoi.forgelog.mobile.AppServices
import kotlinx.coroutines.CancellationException

@Immutable
internal data class MeasurementRowUi(
    val id: String,
    val name: String,
    /** "80.5 kg", or "Not recorded". */
    val value: String,
    val recorded: Boolean,
    val date: String?,
)

internal class MeasurementsViewModel(private val services: AppServices) : ViewModel() {
    /** Null until the first successful load. Kept across focus changes, so returning shows no spinner. */
    var rows by mutableStateOf<List<MeasurementRowUi>?>(null)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    /** Port of the `useFocusEffect` body; cancelling it is the RN `cancelled = true` guard. */
    suspend fun load() {
        error = null
        try {
            val formats = ScreenFormats()
            rows = services.store().measurements.listCurrent().map { it.toUi(formats) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Could not load measurements."
        }
    }

    private fun CurrentMeasurement.toUi(formats: ScreenFormats): MeasurementRowUi {
        val value = current
        return if (value == null) {
            MeasurementRowUi(id, name, "Not recorded", recorded = false, date = null)
        } else {
            MeasurementRowUi(
                id,
                name,
                "${ScreenFormats.roundToHundredth(value.canonicalValue)} $canonicalUnit",
                recorded = true,
                date = formats.numericDate(value.measuredAt),
            )
        }
    }
}
