package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.Card
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.HeaderLeading
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import java.time.LocalDate

@Composable
fun RecordMeasurementsScreen(
    onBack: () -> Unit,
) {
    val c = ForgeTheme.colors
    val services = LocalAppServices.current
    val vm = viewModel { RecordMeasurementsViewModel(services) }
    val currentOnBack by rememberUpdatedState(onBack)
    FocusEffect(vm) { vm.load() }
    LaunchedEffect(vm) { vm.savedEvents.collect { currentOnBack() } }

    val formats = remember { ScreenFormats() }

    Column(Modifier.fillMaxSize().background(c.bg).imePadding()) {
        ScreenHeader(
            title = "Record Measurements",
            leading = HeaderLeading.Close,
            onLeadingPress = onBack,
            trailing = {
                HeaderIconButton(
                    icon = IconName.CHECK,
                    label = "Save measurements",
                    onClick = vm::save,
                    iconSize = 24.dp,
                    enabled = vm.canSave,
                )
            },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            vm.generalError?.let { message ->
                SelectionContainer {
                    ForgeText(text = message, color = c.danger, fontSize = 13.sp)
                }
            }

            SectionLabel("Date")
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(c.card, RoundedCornerShape(16.dp))
                    .pressable(onClick = vm::openDatePicker, label = "Measurement date")
                    .heightIn(min = 50.dp)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ForgeText(
                    text = formats.numericDate(vm.date),
                    color = c.fg,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    tabularNums = true,
                )
                Icon(IconName.CALENDAR_BLANK_OUTLINE, size = 20.dp, variant = IconVariant.Sub)
            }
            if (vm.showDatePicker) {
                PlatformDatePickerDialog(
                    initial = vm.date,
                    maxDate = LocalDate.now(),
                    onPicked = vm::onDatePicked,
                    onDismiss = vm::dismissDatePicker,
                )
            }

            SectionLabel("Measurements")
            Card(Modifier.fillMaxWidth(), contentPadding = 0.dp) {
                vm.types.forEachIndexed { index, type ->
                    MeasurementField(vm, type, showDivider = index > 0)
                }
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

@Composable
private fun MeasurementField(vm: RecordMeasurementsViewModel, type: MeasurementFieldUi, showDivider: Boolean) {
    val c = ForgeTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (showDivider) Modifier.borderTop(c.sep, 1.dp) else Modifier)
                .heightIn(min = 58.dp)
                .padding(top = if (showDivider) 9.dp else 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ForgeText(
                text = type.name,
                color = c.fg,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BorderedTextField(
                    value = vm.values[type.id] ?: "",
                    onValueChange = { vm.updateValue(type.id, it) },
                    textStyle = TextStyle(color = c.fg, fontSize = 15.sp, fontFeatureSettings = "tnum"),
                    contentDescription = type.contentDescription,
                    modifier = Modifier.width(92.dp),
                    placeholder = "—",
                    placeholderColor = c.sub,
                    borderColor = c.sep,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    keyboardType = KeyboardType.Decimal,
                    textAlign = TextAlign.End,
                    testTag = type.testTag,
                )
                ForgeText(text = type.unit, color = c.sub, fontSize = 13.sp, modifier = Modifier.width(22.dp))
            }
        }
        vm.errors[type.id]?.let { message ->
            SelectionContainer {
                ForgeText(
                    text = message,
                    color = c.danger,
                    fontSize = 12.sp,
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp),
    )
}
