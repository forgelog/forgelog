package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.Card
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.HeaderLeading
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

@Composable
fun MeasurementsScreen(
    onBack: () -> Unit,
    onRecordMeasurements: () -> Unit,
) {
    val c = ForgeTheme.colors
    val services = LocalAppServices.current
    val vm = viewModel { MeasurementsViewModel(services) }
    FocusEffect(vm) { vm.load() }

    val rows = vm.rows
    val error = vm.error

    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenHeader(
            title = "Measurements",
            leading = HeaderLeading.Back,
            onLeadingPress = onBack,
            trailing = {
                HeaderIconButton(
                    icon = IconName.PLUS,
                    label = "Record measurements",
                    onClick = onRecordMeasurements,
                    iconSize = 26.dp,
                )
            },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
        ) {
            if (error != null) {
                ForgeText(
                    text = error,
                    color = c.danger,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                )
            }
            if (error == null && rows == null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ScreenSpinner("Loading measurements", color = c.accent)
                }
            }
            if (rows != null) {
                SelectionContainer {
                    Card(Modifier.fillMaxWidth(), contentPadding = 0.dp) {
                        rows.forEachIndexed { index, row -> MeasurementRow(row, showDivider = index > 0) }
                    }
                }
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

@Composable
private fun MeasurementRow(row: MeasurementRowUi, showDivider: Boolean) {
    val c = ForgeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (showDivider) Modifier.borderTop(c.sep, 1.dp) else Modifier)
            .heightIn(min = 58.dp)
            .padding(start = 16.dp, end = 16.dp, top = if (showDivider) 11.dp else 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ForgeText(
            text = row.name,
            color = c.fg,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Column(horizontalAlignment = Alignment.End) {
            ForgeText(
                text = row.value,
                color = if (row.recorded) c.fg else c.sub,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                tabularNums = true,
            )
            if (row.date != null) {
                ForgeText(
                    text = row.date,
                    color = c.sub,
                    fontSize = 12.sp,
                    tabularNums = true,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}
