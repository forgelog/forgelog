package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import dev.bishnoi.forgelog.core.domain.currentWeekDays
import dev.bishnoi.forgelog.core.domain.localDateKey
import dev.bishnoi.forgelog.core.domain.monthLabel
import dev.bishnoi.forgelog.core.model.Workout
import dev.bishnoi.forgelog.mobile.AppServices
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DAY_LABELS = listOf("M", "T", "W", "T", "F", "S", "S")

@Immutable
internal data class WeekDayUi(val key: String, val letter: String, val dayOfMonth: String, val hasWorkout: Boolean, val isToday: Boolean)

/** One lazy-list row. Every string is computed before the row is first composed. */
@Immutable
internal sealed interface HistoryListItem {
    val key: String

    /** [label] is the grouping key ("July 2026"); [display] is what the header shows (upper case). */
    data class MonthHeader(val label: String, val display: String) : HistoryListItem {
        override val key: String get() = "month:$label"
    }

    data class WorkoutRow(val id: String, val name: String, val meta: String) : HistoryListItem {
        override val key: String get() = "workout:$id"
    }
}

@Immutable
internal data class HistoryUiState(
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val weekDays: List<WeekDayUi> = emptyList(),
    /** Month headers and workout rows, in display order. Empty with [loading] false = no workouts. */
    val items: List<HistoryListItem> = emptyList(),
)

@Immutable
internal data class WorkoutSheetState(val workoutId: String, val workoutName: String, val closing: Boolean = false)

/**
 * State of the History tab. It lives in the navigation entry's store, so the list, the week strip
 * and the open sheet survive going forward to a workout and back without a loading flash.
 */
internal class HistoryViewModel(private val services: AppServices) : ViewModel() {
    var state by mutableStateOf(HistoryUiState())
        private set

    var sheet by mutableStateOf<WorkoutSheetState?>(null)
        private set

    /** True once a load produced a list, so later reloads refresh quietly instead of flashing "Loading". */
    private var hasLoaded = false

    /** Port of the `useFocusEffect` body: cancelling it is the RN `current = false` guard. */
    suspend fun load() {
        // RN shows "Loading history..." on every focus; with the list kept, only show it the first time.
        state = state.copy(loading = !hasLoaded, loadFailed = false)
        try {
            val workouts = services.store().workouts.list()
            val next = withContext(Dispatchers.Default) { buildState(workouts) }
            hasLoaded = true
            state = next
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            hasLoaded = false
            state = HistoryUiState(loading = false, loadFailed = true, weekDays = buildWeek(emptySet()))
        }
    }

    fun openOptions(item: HistoryListItem.WorkoutRow) {
        sheet = WorkoutSheetState(item.id, item.name)
    }

    fun closeSheet() {
        sheet = sheet?.let { if (it.closing) it else it.copy(closing = true) }
    }

    fun sheetClosed() {
        sheet = null
    }

    private fun buildState(workouts: List<Workout>): HistoryUiState {
        val formats = ScreenFormats()
        val monthLabels = HashMap<Int, String>()
        val workoutDays = HashSet<String>()
        val items = ArrayList<HistoryListItem>(workouts.size + 12)
        val groups = LinkedHashMap<String, MutableList<HistoryListItem.WorkoutRow>>()

        for (w in workouts) {
            val date = formats.localDate(w.startedAt)
            val month = if (date == null) {
                ScreenFormats.INVALID_DATE
            } else {
                workoutDays.add(localDateKey(date))
                monthLabels.getOrPut(date.year * 12 + date.monthValue) { monthLabel(date) }
            }
            val meta = "${formats.weekdayMonthDay(w.startedAt)} · ${ScreenFormats.duration(w.startedAt, w.endedAt)}"
            groups.getOrPut(month) { ArrayList() }.add(HistoryListItem.WorkoutRow(w.id, w.name, meta))
        }
        val locale = Locale.getDefault()
        for ((month, rows) in groups) {
            // RN `textTransform: 'uppercase'` on the month header.
            items.add(HistoryListItem.MonthHeader(month, month.uppercase(locale)))
            items.addAll(rows)
        }
        return HistoryUiState(loading = false, weekDays = buildWeek(workoutDays), items = items)
    }

    private fun buildWeek(workoutDays: Set<String>): List<WeekDayUi> {
        val today = LocalDate.now()
        val todayKey = localDateKey(today)
        return currentWeekDays(today).mapIndexed { i, day ->
            val key = localDateKey(day)
            WeekDayUi(key, DAY_LABELS[i], day.dayOfMonth.toString(), key in workoutDays, key == todayKey)
        }
    }
}
