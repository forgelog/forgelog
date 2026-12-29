package dev.bishnoi.forgelog.mobile.ui.screens

import android.app.DatePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.util.parseIsoMillis
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.keyboardInputBottomOffset
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/*
 * Support for the History / Profile / Measurements group of screens: JS-compatible formatting
 * and the few widgets they share (header icon actions, bordered text input, date dialog).
 */

/**
 * The date and number formats the React Native screens produce with `toLocaleDateString`,
 * `Math.round` and string interpolation. Build one per load; it is not thread-safe to share a
 * formatter across locales, but it is immutable and safe to use from any thread.
 */
internal class ScreenFormats(
    private val locale: Locale = Locale.getDefault(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    // `toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric' })`
    private val weekdayMonthDayFormat = formatterFor("EEEMMMd", FormatStyle.MEDIUM)

    // `toLocaleDateString()` with no options: numeric year, month, day.
    private val numericDateFormat = formatterFor("yMd", FormatStyle.SHORT)

    private fun formatterFor(skeleton: String, fallbackStyle: FormatStyle): DateTimeFormatter =
        try {
            DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        } catch (_: Exception) {
            DateTimeFormatter.ofLocalizedDate(fallbackStyle).withLocale(locale)
        }

    /** Local calendar day of an ISO instant, or null when it does not parse (JS `Invalid Date`). */
    fun localDate(iso: String): LocalDate? =
        parseIsoMillis(iso)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

    fun weekdayMonthDay(iso: String): String =
        localDate(iso)?.let(weekdayMonthDayFormat::format) ?: INVALID_DATE

    fun numericDate(date: LocalDate): String = numericDateFormat.format(date)

    /** `YYYY-MM-DD` read as a local calendar date, like `new Date(y, m - 1, d)`. */
    fun numericDate(isoDate: String): String {
        val parts = isoDate.split('-').map { it.toIntOrNull() }
        val date = runCatching { LocalDate.of(parts[0]!!, parts[1]!!, parts[2]!!) }.getOrNull()
        return date?.let(numericDateFormat::format) ?: INVALID_DATE
    }

    companion object {
        const val INVALID_DATE = "Invalid Date"

        /** JS `Math.round`: halves round toward positive infinity. */
        fun jsRound(value: Double): Double = Math.floor(value + 0.5)

        /** `Math.round(value * 10) / 10` printed like a JS number. */
        fun roundToTenth(value: Double): String = jsNumberToString(jsRound(value * 10) / 10)

        /** `Math.round(value * 100) / 100` printed like a JS number. */
        fun roundToHundredth(value: Double): String = jsNumberToString(jsRound(value * 100) / 100)

        /** "in progress", "45 min" or "1h 5m" (the RN `formatDuration`). */
        fun duration(startIso: String, endIso: String?): String {
            if (endIso == null) return "in progress"
            val start = parseIsoMillis(startIso)
            val end = parseIsoMillis(endIso)
            if (start == null || end == null) return "NaNh NaNm"
            val mins = jsRound((end - start) / 60000.0).toLong()
            if (mins < 60) return "$mins min"
            return "${Math.floorDiv(mins, 60L)}h ${mins % 60}m"
        }
    }
}

/** Alert title shared by the screens that save through a view model. */
internal const val SAVE_FAILED_TITLE = "Save failed"

/** Run [block], swallowing everything except cancellation (RN's unhandled promise rejections). */
internal inline fun ignoringFailure(block: () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Best effort: the caller does not depend on this block succeeding.
    }
}

/**
 * Icon-only action for [ScreenHeader] `trailing`. RN gives these `hitSlop={8}`: the touch target
 * is the icon plus 8dp each side. The box is shifted 8dp towards the screen edge so the icon sits
 * where RN draws it.
 */
@Composable
internal fun HeaderIconButton(
    icon: IconName,
    label: String,
    onClick: () -> Unit,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    variant: IconVariant = IconVariant.Accent,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .offset(x = 8.dp)
            .size(iconSize + 16.dp)
            .pressable(onClick = onClick, label = label, enabled = enabled),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, size = iconSize, variant = variant)
    }
}

/** Indeterminate spinner, 20dp, grey like the RN `ActivityIndicator` default on Android. */
@Composable
internal fun ScreenSpinner(
    contentDescription: String,
    modifier: Modifier = Modifier,
    color: Color = Color(0xFF999999),
) {
    CircularProgressIndicator(
        modifier = modifier.size(20.dp).semantics { this.contentDescription = contentDescription },
        color = color,
        strokeWidth = 2.dp,
    )
}

/**
 * Port of the bordered RN `TextInput` look (`borderWidth: 1`, radius, padding) over a
 * [BasicTextField]. [value] must come from synchronous state so typing never waits on anything.
 */
@Composable
internal fun BorderedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    textStyle: TextStyle,
    contentDescription: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    placeholderColor: Color = Color.Unspecified,
    borderColor: Color = Color.Transparent,
    borderWidth: Dp = 1.dp,
    shape: Shape = RoundedCornerShape(12.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    keyboardType: KeyboardType = KeyboardType.Text,
    textAlign: TextAlign = TextAlign.Start,
    testTag: String? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
    focusRequester: FocusRequester? = null,
) {
    var wasFocused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .then(if (borderWidth > 0.dp) Modifier.border(borderWidth, borderColor, shape) else Modifier)
            .padding(contentPadding),
        contentAlignment = Alignment.CenterStart,
        propagateMinConstraints = true,
    ) {
        if (value.isEmpty() && placeholder != null) {
            BasicText(
                text = placeholder,
                style = textStyle.copy(color = placeholderColor, textAlign = textAlign),
                maxLines = 1,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .keyboardInputBottomOffset()
                .onFocusChanged { state ->
                    if (state.isFocused != wasFocused) {
                        wasFocused = state.isFocused
                        onFocusChange?.invoke(state.isFocused)
                    }
                }
                .semantics { this.contentDescription = contentDescription }
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
            singleLine = true,
            textStyle = textStyle.copy(textAlign = textAlign),
            cursorBrush = SolidColor(textStyle.color),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        )
    }
}

/**
 * The platform date dialog, which is what `@react-native-community/datetimepicker` shows on
 * Android. It works in whole calendar days (year, month, day), so no time zone can shift the day.
 * [maxDate] is inclusive. Calls [onPicked] for OK; [onDismiss] fires every time the dialog closes
 * (after [onPicked] when OK was pressed), so it must hide the dialog.
 */
@Composable
internal fun PlatformDatePickerDialog(
    initial: LocalDate,
    maxDate: LocalDate?,
    onPicked: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val currentOnPicked by rememberUpdatedState(onPicked)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    DisposableEffect(Unit) {
        val dialog = DatePickerDialog(
            context,
            { _, year, month, day -> currentOnPicked(LocalDate.of(year, month + 1, day)) },
            initial.year,
            initial.monthValue - 1,
            initial.dayOfMonth,
        )
        if (maxDate != null) {
            // End of the last selectable day, in local time.
            dialog.datePicker.maxDate =
                maxDate.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
        }
        dialog.setOnDismissListener { currentOnDismiss() }
        dialog.show()
        onDispose {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
    }
}
