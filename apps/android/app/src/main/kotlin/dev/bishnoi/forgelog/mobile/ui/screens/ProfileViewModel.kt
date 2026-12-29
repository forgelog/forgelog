package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bishnoi.forgelog.core.db.ExerciseRecordRow
import dev.bishnoi.forgelog.core.db.Profile
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.core.domain.computeAge
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.sanitizeText
import dev.bishnoi.forgelog.mobile.AppServices
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.launch

private const val NOT_SET = "Not set"

@Immutable
internal data class RecordRowUi(val key: String, val label: String, val value: String)

@Immutable
internal data class RecordGroupUi(val exerciseId: String, val name: String, val rows: List<RecordRowUi>)

/** The four "Body" rows, already formatted. */
@Immutable
internal data class BodyUi(
    val sex: String = NOT_SET,
    val age: String = NOT_SET,
    val height: String = NOT_SET,
    val weight: String = NOT_SET,
)

internal class ProfileViewModel(private val services: AppServices) : ViewModel() {
    /** The display-name field. Synchronous state: typing never waits on the database. */
    var name by mutableStateOf("")
        private set

    var groups by mutableStateOf<List<RecordGroupUi>>(emptyList())
        private set

    var body by mutableStateOf(BodyUi())
        private set

    /** Edited since the last save or load; a reload must not overwrite it. */
    private var nameDirty = false

    /** Port of the `useFocusEffect` body: refreshes records and profile each time the tab shows. */
    suspend fun load() {
        // The two reads are independent, and a failure in one leaves the other's result in place.
        supervisorScope {
            val records = async { services.store().records.listAll() }
            val profile = async { services.store().profile.get() }
            ignoringFailure { groups = groupByExercise(records.await()) }
            ignoringFailure {
                val loaded = profile.await()
                if (!nameDirty) name = loaded.name
                body = bodyUi(loaded)
            }
        }
    }

    fun onNameChange(value: String) {
        name = value.take(NAME_MAX_LENGTH)
        nameDirty = true
    }

    /** RN `onBlur`: sanitize what was typed, show the sanitized text, persist it. */
    fun saveName() {
        val sanitized = sanitizeText(name)
        name = sanitized
        nameDirty = false
        viewModelScope.launch {
            ignoringFailure { services.store().profile.setName(sanitized) }
        }
    }

    /** Leaving the tab with an edit that never blurred must not lose it. */
    fun flushName() {
        if (nameDirty) saveName()
    }

    private fun bodyUi(profile: Profile) = BodyUi(
        sex = profile.sex?.let(::sexLabel) ?: NOT_SET,
        age = profile.birthDate?.takeIf { it.isNotEmpty() }?.let { computeAge(it).toString() } ?: NOT_SET,
        // RN truthiness: 0 counts as "not set".
        height = profile.heightCm?.takeIf { it != 0.0 }?.let { "${jsNumberToString(it)} cm" } ?: NOT_SET,
        weight = profile.bodyweightKg?.takeIf { it != 0.0 }?.let { "${jsNumberToString(it)} kg" } ?: NOT_SET,
    )

    private fun sexLabel(sex: Sex) = when (sex) {
        Sex.MALE -> "Male"
        Sex.FEMALE -> "Female"
        Sex.PREFER_NOT_TO_SAY -> "Prefer not to say"
    }

    private fun groupByExercise(rows: List<ExerciseRecordRow>): List<RecordGroupUi> {
        val byExercise = LinkedHashMap<String, Pair<String, MutableList<RecordRowUi>>>()
        for (row in rows) {
            val record = row.record
            val group = byExercise.getOrPut(record.exerciseId) { row.exerciseName to ArrayList() }
            group.second.add(
                RecordRowUi(record.id, recordLabel(record.recordType), ScreenFormats.roundToTenth(record.value)),
            )
        }
        return byExercise.map { (id, group) -> RecordGroupUi(id, group.first, group.second) }
    }

    private fun recordLabel(type: RecordType) = when (type) {
        RecordType.MAX_WEIGHT -> "Max weight"
        RecordType.MAX_REPS -> "Max reps"
        RecordType.MAX_VOLUME -> "Max volume"
        RecordType.EST_1RM -> "Est. 1RM"
    }
}
