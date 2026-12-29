package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val FormShape = RoundedCornerShape(20.dp)
private val InputShape = RoundedCornerShape(12.dp)

/** Port of `OnboardingScreen.tsx`: name (required) and bodyweight (optional) before the app opens. */
@Composable
fun OnboardingScreen(onComplete: () -> Unit) {
    val services = LocalAppServices.current
    val vm = viewModel { OnboardingViewModel(services) }
    val c = ForgeTheme.colors
    val errors = vm.errors
    val saving = vm.saving
    val nameFocus = remember { FocusRequester() }

    // RN `autoFocus` on the name field.
    LaunchedEffect(Unit) { nameFocus.requestFocus() }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText(
                    text = "FORGELOG",
                    style = TextStyle(
                        color = c.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.4.sp,
                    ),
                )
                BasicText(
                    text = "Let’s set up your profile.",
                    style = TextStyle(
                        color = c.fg,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.8).sp,
                    ),
                )
                ForgeText(
                    text = "You can add bodyweight now or whenever you start logging bodyweight exercises.",
                    color = c.sub,
                    fontSize = 16.sp,
                    lineHeight = 23.sp,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.card, FormShape)
                    .border(1.dp, c.sep, FormShape)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                errors.general?.takeIf { it.isNotEmpty() }?.let { ErrorText(it) }

                FieldLabel("What should we call you?")
                OnboardingField(
                    value = vm.name,
                    onValueChange = { vm.updateName(it.take(NAME_MAX_LENGTH)) },
                    placeholder = "Your name",
                    description = "Your name",
                    testTag = "onboarding-name-input",
                    enabled = !saving,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.focusRequester(nameFocus),
                )
                errors.name?.let { ErrorText(it) }

                FieldLabel("Current bodyweight (kg) · optional")
                OnboardingField(
                    value = vm.bodyweight,
                    onValueChange = vm::updateBodyweight,
                    placeholder = "For example, 72.5",
                    description = "Current bodyweight in kilograms",
                    testTag = "onboarding-bodyweight-input",
                    enabled = !saving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.submit(onComplete) }),
                )
                errors.bodyweight?.let { ErrorText(it) }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp)
                        .testTag("onboarding-continue")
                        .alpha(if (saving) 0.6f else 1f)
                        .background(c.accent, InputShape)
                        .pressable(onClick = { vm.submit(onComplete) }, label = "Continue", enabled = !saving)
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ForgeText(
                        text = if (saving) "Saving…" else "Continue",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.fg,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun ErrorText(text: String) {
    SelectionContainer {
        ForgeText(text = text, color = ForgeTheme.colors.danger, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun OnboardingField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    description: String,
    testTag: String,
    enabled: Boolean,
    keyboardOptions: KeyboardOptions,
    modifier: Modifier = Modifier,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val c = ForgeTheme.colors
    val style = TextStyle(color = c.fg, fontSize = 16.sp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, c.sep, InputShape)
            .semantics { contentDescription = description }
            .testTag(testTag),
        enabled = enabled,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(c.fg),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 14.dp, vertical = 13.dp)) {
                if (value.isEmpty()) BasicText(text = placeholder, style = style.copy(color = c.sub), maxLines = 1)
                inner()
            }
        },
    )
}
