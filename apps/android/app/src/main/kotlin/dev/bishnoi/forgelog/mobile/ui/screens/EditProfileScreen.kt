package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.core.db.Sex
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.Chip
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.HeaderLeading
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import java.time.LocalDate

private val SEX_OPTIONS = listOf(
    Sex.MALE to "Male",
    Sex.FEMALE to "Female",
    Sex.PREFER_NOT_TO_SAY to "Prefer not to say",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditProfileScreen(
    onBack: () -> Unit,
) {
    val c = ForgeTheme.colors
    val services = LocalAppServices.current
    val vm = viewModel { EditProfileViewModel(services) }
    val currentOnBack by rememberUpdatedState(onBack)
    FocusEffect(vm) { vm.load() }
    LaunchedEffect(vm) { vm.savedEvents.collect { currentOnBack() } }

    Column(Modifier.fillMaxSize().background(c.bg).imePadding()) {
        ScreenHeader(
            title = "Edit Profile",
            leading = HeaderLeading.Close,
            onLeadingPress = onBack,
            trailing = {
                HeaderIconButton(
                    icon = IconName.CHECK,
                    label = "Save profile",
                    onClick = vm::save,
                    iconSize = 24.dp,
                )
            },
        )
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            vm.generalError?.let { EditProfileError(it) }

            EditProfileLabel("Name")
            BorderedTextField(
                value = vm.name,
                onValueChange = vm::onNameChange,
                textStyle = TextStyle(color = c.fg, fontSize = 15.sp),
                contentDescription = "Profile name",
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Your name",
                placeholderColor = c.sub,
                borderColor = c.sep,
                testTag = "profile-name-input",
            )

            EditProfileLabel("Sex")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in SEX_OPTIONS) {
                    Chip(
                        label = label,
                        selected = vm.sex == value,
                        onPress = { vm.toggleSex(value) },
                        accessibilityLabel = "Select $label sex",
                    )
                }
            }

            EditProfileLabel("Birth date")
            val formats = remember { ScreenFormats() }
            ForgeText(
                text = vm.birthDate?.let(formats::numericDate) ?: "Not set",
                color = if (vm.birthDate != null) c.fg else c.sub,
                // The RN Text has no fontSize of its own (the input style's 15 sits on the Pressable).
                fontSize = 14.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, c.sep, RoundedCornerShape(12.dp))
                    .pressable(onClick = vm::openDatePicker, label = "Birth date")
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
            vm.birthDateError?.let { EditProfileError(it) }
            if (vm.showDatePicker) {
                PlatformDatePickerDialog(
                    initial = vm.birthDate ?: LocalDate.now(),
                    maxDate = LocalDate.now(),
                    onPicked = vm::onBirthDatePicked,
                    onDismiss = vm::dismissDatePicker,
                )
            }

            EditProfileLabel("Height (cm)")
            BorderedTextField(
                value = vm.heightCm,
                onValueChange = vm::onHeightChange,
                textStyle = TextStyle(color = c.fg, fontSize = 15.sp),
                contentDescription = "Height in centimeters",
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Not set",
                placeholderColor = c.sub,
                borderColor = c.sep,
                keyboardType = KeyboardType.Decimal,
                testTag = "profile-height-input",
                onFocusChange = { focused -> if (!focused) vm.validateHeight() },
            )
            vm.heightError?.let { EditProfileError(it) }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

@Composable
private fun EditProfileLabel(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 14.dp),
    )
}

@Composable
private fun EditProfileError(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.danger,
        fontSize = 12.sp,
        modifier = Modifier.padding(top = 2.dp),
    )
}
