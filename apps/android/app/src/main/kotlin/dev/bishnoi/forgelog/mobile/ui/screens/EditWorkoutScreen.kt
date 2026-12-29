package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.HeaderLeading
import dev.bishnoi.forgelog.mobile.ui.components.PillButton
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

@Composable
fun EditWorkoutScreen(
    workoutId: String,
    onBack: () -> Unit,
) {
    val c = ForgeTheme.colors
    val services = LocalAppServices.current
    val vm = viewModel(key = "EditWorkout:$workoutId") { EditWorkoutViewModel(services, workoutId) }
    val currentOnBack by rememberUpdatedState(onBack)
    FocusEffect(vm) { vm.load() }
    LaunchedEffect(vm) { vm.savedEvents.collect { currentOnBack() } }

    Column(Modifier.fillMaxSize().background(c.bg).imePadding()) {
        ScreenHeader(
            title = "Edit Workout",
            leading = HeaderLeading.Close,
            onLeadingPress = onBack,
            trailing = {
                PillButton(
                    label = if (vm.saving) "Saving..." else "Save",
                    onPress = vm::save,
                    disabled = !vm.loaded || vm.saving || vm.loadFailed,
                    accessibilityLabel = "Save workout",
                    testTag = "workout-save-button",
                )
            },
        )
        if (vm.loaded) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (vm.loadFailed) {
                    EditWorkoutErrorText("Could not load workout.")
                } else {
                    vm.generalError?.let { EditWorkoutErrorText(it) }
                    ForgeText(
                        text = "Name",
                        color = c.sub,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                    val focusRequester = remember { FocusRequester() }
                    // RN `autoFocus`.
                    LaunchedEffect(Unit) { focusRequester.requestFocus() }
                    BorderedTextField(
                        value = vm.name,
                        onValueChange = vm::updateName,
                        textStyle = TextStyle(color = c.fg, fontSize = 15.sp),
                        contentDescription = "Workout name",
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = "Workout name",
                        placeholderColor = c.sub,
                        borderColor = c.sep,
                        testTag = "workout-name-input",
                        focusRequester = focusRequester,
                    )
                    vm.nameError?.let { EditWorkoutErrorText(it) }
                }
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        } else {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                ScreenSpinner("Loading workout")
            }
        }
    }
}

@Composable
private fun EditWorkoutErrorText(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.danger,
        fontSize = 12.sp,
        modifier = Modifier.padding(top = 2.dp),
    )
}
