package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.core.util.jsTrim
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.application.WorkoutFinishAction
import dev.bishnoi.forgelog.core.application.WorkoutFinishPlan
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

@Immutable
data class FinishWorkoutSheetState(
    val plan: WorkoutFinishPlan,
    val routineName: String,
    val saving: Boolean = false,
    val closing: Boolean = false,
    val error: String? = null,
)

private val NameInputShape = RoundedCornerShape(12.dp)
private val ChangeListShape = RoundedCornerShape(14.dp)

/** Port of `FinishWorkoutSheet.tsx`. Renders nothing while [state] is null. */
@Composable
fun FinishWorkoutSheet(
    state: FinishWorkoutSheetState?,
    onClose: () -> Unit,
    onClosed: () -> Unit,
    onNameChange: (String) -> Unit,
    onFinish: (WorkoutFinishAction) -> Unit,
) {
    if (state == null) return
    val c = ForgeTheme.colors
    val saving = state.saving

    ForgeBottomSheet(closing = state.closing, enablePanDownToClose = !saving, onClosed = onClosed) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)
                .navigationBarsPadding(),
        ) {
            Column(Modifier.testTag("finish-workout-sheet")) {
                ForgeText(
                    text = "Finish workout?",
                    color = c.fg,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                FinishPlanContent(
                    plan = state.plan,
                    routineName = state.routineName,
                    saving = saving,
                    onNameChange = onNameChange,
                    onFinish = onFinish,
                )
                if (state.error != null) {
                    ForgeText(
                        text = state.error,
                        color = c.danger,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .pressable(onClick = onClose, label = "Cancel finishing workout", enabled = !saving)
                        .heightIn(min = 44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ForgeText(text = "Cancel", color = c.sub, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun FinishPlanContent(
    plan: WorkoutFinishPlan,
    routineName: String,
    saving: Boolean,
    onNameChange: (String) -> Unit,
    onFinish: (WorkoutFinishAction) -> Unit,
) {
    when (plan) {
        is WorkoutFinishPlan.Freestyle -> FreestyleFinishContent(routineName, saving, onNameChange, onFinish)
        is WorkoutFinishPlan.RoutineChanged -> ChangedRoutineFinishContent(plan, saving, onFinish)
        is WorkoutFinishPlan.RoutineUnchanged -> RoutineFinishContent(
            message = "No structural changes were made to ${plan.routineName}.",
            saving = saving,
            onFinish = onFinish,
        )
        is WorkoutFinishPlan.RoutineUpdateUnavailable -> RoutineFinishContent(
            message = "${plan.routineName} can’t be updated from this older workout. Finishing won’t change the routine.",
            saving = saving,
            onFinish = onFinish,
        )
    }
}

@Composable
private fun Message(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp),
    )
}

@Composable
private fun FreestyleFinishContent(
    routineName: String,
    saving: Boolean,
    onNameChange: (String) -> Unit,
    onFinish: (WorkoutFinishAction) -> Unit,
) {
    val c = ForgeTheme.colors
    val canSaveRoutine = jsTrim(routineName).isNotEmpty()
    val textStyle = TextStyle(color = c.fg, fontSize = 16.sp)

    Message("Save this workout structure as a reusable routine. Logged values won’t become targets.")
    BasicTextField(
        value = routineName,
        onValueChange = { onNameChange(it.take(NAME_MAX_LENGTH)) },
        enabled = !saving,
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = SolidColor(c.fg),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .height(48.dp)
            .background(c.fill, NameInputShape)
            .border(BorderStroke(1.dp, c.chipbd), NameInputShape)
            .semantics { contentDescription = "New routine name" }
            .testTag("finish-routine-name"),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                if (routineName.isEmpty()) {
                    BasicText("Routine name", style = textStyle.copy(color = c.sub), maxLines = 1)
                }
                inner()
            }
        },
    )
    PillButton(
        label = if (saving) "Saving..." else "Save as routine & finish",
        onPress = { onFinish(WorkoutFinishAction.CreateRoutine(routineName)) },
        disabled = saving || !canSaveRoutine,
        testTag = "finish-save-routine",
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
    )
    PillButton(
        label = "Finish without saving",
        onPress = { onFinish(WorkoutFinishAction.FinishOnly) },
        variant = PillButtonVariant.Outlined,
        disabled = saving,
        testTag = FINISH_WITHOUT_ROUTINE_TAG,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    )
}

@Composable
private fun ChangedRoutineFinishContent(
    plan: WorkoutFinishPlan.RoutineChanged,
    saving: Boolean,
    onFinish: (WorkoutFinishAction) -> Unit,
) {
    val c = ForgeTheme.colors
    Message("Update ${plan.routineName} with these structural changes? Targets and notes will stay unchanged.")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
            .background(c.fill, ChangeListShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (change in plan.changes) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(c.accent, CircleShape))
                ForgeText(
                    text = change.label,
                    color = c.fg,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    PillButton(
        label = if (saving) "Updating..." else "Update routine & finish",
        onPress = { onFinish(WorkoutFinishAction.UpdateRoutine) },
        disabled = saving,
        testTag = "finish-update-routine",
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
    )
    PillButton(
        label = "Keep routine unchanged",
        onPress = { onFinish(WorkoutFinishAction.FinishOnly) },
        variant = PillButtonVariant.Outlined,
        disabled = saving,
        testTag = FINISH_WITHOUT_ROUTINE_TAG,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    )
}

@Composable
private fun RoutineFinishContent(message: String, saving: Boolean, onFinish: (WorkoutFinishAction) -> Unit) {
    Message(message)
    PillButton(
        label = if (saving) "Finishing..." else "Finish workout",
        onPress = { onFinish(WorkoutFinishAction.FinishOnly) },
        disabled = saving,
        testTag = FINISH_WITHOUT_ROUTINE_TAG,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
    )
}

private const val FINISH_WITHOUT_ROUTINE_TAG = "finish-without-routine"
