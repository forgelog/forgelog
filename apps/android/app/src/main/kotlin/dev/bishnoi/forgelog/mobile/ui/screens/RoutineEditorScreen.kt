package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.core.domain.ExerciseTypeFieldDescriptor
import dev.bishnoi.forgelog.core.domain.RoutineExerciseDraft
import dev.bishnoi.forgelog.core.domain.RoutineSetDraft
import dev.bishnoi.forgelog.core.domain.SetFieldKey
import dev.bishnoi.forgelog.core.domain.fieldsForExerciseType
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.validation.NAME_MAX_LENGTH
import dev.bishnoi.forgelog.core.validation.NOTES_MAX_LENGTH
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlert
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.KeyboardAwareLazyColumn
import dev.bishnoi.forgelog.mobile.ui.components.PillButton
import dev.bishnoi.forgelog.mobile.ui.components.PillButtonVariant
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.SetFieldInputs
import dev.bishnoi.forgelog.mobile.ui.components.borderBottom
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val SetInputShape = RoundedCornerShape(8.dp)

/**
 * Create / edit a routine (port of `RoutineEditorScreen.tsx`). All state is in
 * [RoutineEditorViewModel] so the draft survives the exercise picker being opened on top.
 *
 * [pickedExerciseId] is a one-shot hand-over from the picker: it is passed on to the view model
 * (which appends it exactly once) and then reported through [onPickedExerciseConsumed].
 */
@Composable
fun RoutineEditorScreen(
    routineId: String?,
    templateId: String?,
    sourceWorkoutId: String?,
    pickedExerciseId: String?,
    onBack: () -> Unit,
    onPickExercise: () -> Unit,
    onOpenExerciseDetail: (String) -> Unit,
    onPickedExerciseConsumed: () -> Unit,
) {
    val services = LocalAppServices.current
    val vm = viewModel { RoutineEditorViewModel(services, routineId, templateId, sourceWorkoutId) }
    val c = ForgeTheme.colors
    val currentOnPickedExerciseConsumed by rememberUpdatedState(onPickedExerciseConsumed)

    LaunchedEffect(pickedExerciseId) {
        if (pickedExerciseId != null) {
            vm.onPickedExercise(pickedExerciseId)
            currentOnPickedExerciseConsumed()
        }
    }

    // RN `usePreventRemove(dirty || submitting)`: only then is leaving intercepted.
    BackHandler(enabled = vm.dirty || vm.submitting) { vm.requestClose(onBack) }

    val title = if (vm.isEdit) "Edit Routine" else "Create Routine"
    val ready by remember(vm) { derivedStateOf { vm.draft != null } }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        when {
            vm.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp).semantics { contentDescription = "Loading routine" },
                    color = Color(0xFF999999), // RN ActivityIndicator default on Android
                    strokeWidth = 2.dp,
                )
            }
            vm.loadFailed || !ready -> Column(Modifier.fillMaxSize()) {
                ScreenHeader(title = title, onLeadingPress = { vm.requestClose(onBack) })
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ForgeText(text = "Could not load routine.", color = c.sub, fontSize = 14.sp)
                }
            }
            else -> RoutineDraftContent(
                vm = vm,
                title = title,
                onBack = onBack,
                onPickExercise = onPickExercise,
                onOpenExerciseDetail = onOpenExerciseDetail,
            )
        }
        ForgeAlert(vm.alert, onClosed = vm::dismissAlert)
    }
}

@Composable
private fun RoutineDraftContent(
    vm: RoutineEditorViewModel,
    title: String,
    onBack: () -> Unit,
    onPickExercise: () -> Unit,
    onOpenExerciseDetail: (String) -> Unit,
) {
    // Reading through derived state keeps edits to the name or one set from recomposing the rest.
    val exercises by remember(vm) { derivedStateOf { vm.draft?.exercises.orEmpty() } }
    val submitting = vm.submitting

    // RN scrolls to the new exercise after one is appended; the footer sits right below it.
    LaunchedEffect(vm.appendedExerciseCount) {
        if (vm.takeScrollToAppendedExercise()) {
            vm.listState.animateScrollToItem((vm.draft?.exercises?.size ?: 0) + 1)
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = title,
            onLeadingPress = { vm.requestClose(onBack) },
            trailing = {
                PillButton(
                    label = if (submitting) "Saving..." else "Save",
                    onPress = { vm.save(onSaved = onBack) },
                    variant = PillButtonVariant.Filled,
                    disabled = submitting,
                )
            },
        )
        KeyboardAwareLazyColumn(
            modifier = Modifier.fillMaxSize().testTag("routine-keyboard-aware-scroll-view"),
            state = vm.listState,
        ) {
            item(key = "fields", contentType = "fields") { RoutineDraftFields(vm) }
            items(
                count = exercises.size,
                key = { exercises[it].localId },
                contentType = { "exercise" },
            ) { index ->
                RoutineExerciseItem(
                    item = exercises[index],
                    index = index,
                    submitting = submitting,
                    onOpenDetails = onOpenExerciseDetail,
                    onMove = vm::moveExercise,
                    onAddSet = vm::addSet,
                    onRemoveExercise = vm::removeExercise,
                    onRemoveSet = vm::removeSet,
                    onUpdateSetField = vm::updateSetField,
                )
            }
            item(key = "add-exercise", contentType = "footer") {
                PillButton(
                    label = "+ Add Exercise",
                    onPress = { vm.openExercisePicker(onPickExercise) },
                    variant = PillButtonVariant.Dark,
                    disabled = submitting,
                    accessibilityLabel = "Add Exercise",
                    testTag = "routine-add-exercise",
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun RoutineDraftFields(vm: RoutineEditorViewModel) {
    val c = ForgeTheme.colors
    val name by remember(vm) { derivedStateOf { vm.draft?.name.orEmpty() } }
    val notes by remember(vm) { derivedStateOf { vm.draft?.notes.orEmpty() } }
    val nameError = vm.nameError
    val notesError = vm.notesError
    val enabled = !vm.submitting

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val nameStyle = TextStyle(color = c.fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        BasicTextField(
            value = name,
            onValueChange = { vm.updateName(it.take(NAME_MAX_LENGTH)) },
            modifier = Modifier
                .fillMaxWidth()
                .borderBottom(c.accent, 2.dp)
                // Start and top are the built-in padding of an Android EditText, which RN inputs have.
                .padding(start = 4.dp, top = 12.dp, bottom = 6.dp)
                .semantics { contentDescription = "Routine name" }
                .testTag("routine-name-input"),
            enabled = enabled,
            singleLine = true,
            textStyle = nameStyle,
            cursorBrush = SolidColor(c.fg),
            decorationBox = { inner ->
                Box {
                    if (name.isEmpty()) {
                        BasicText("Routine name", style = nameStyle.copy(color = c.sub), maxLines = 1)
                    }
                    inner()
                }
            },
        )
        nameError?.let { FieldError(it) }

        val notesStyle = TextStyle(color = c.sub, fontSize = 14.sp)
        BasicTextField(
            value = notes,
            onValueChange = { vm.updateNotes(it.take(NOTES_MAX_LENGTH)) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 10.dp, bottom = 10.dp)
                .semantics { contentDescription = "Routine notes" }
                .testTag("routine-notes-input"),
            enabled = enabled,
            textStyle = notesStyle,
            cursorBrush = SolidColor(c.fg),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
            ),
            decorationBox = { inner ->
                Box(Modifier.heightIn(min = 20.dp)) {
                    if (notes.isEmpty()) BasicText("Notes", style = notesStyle, maxLines = 1)
                    inner()
                }
            },
        )
        notesError?.let { FieldError(it) }
    }
}

/** RN `marginTop: -4`: pulls the error up so it sits tight under its field. */
@Composable
private fun FieldError(text: String) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.danger,
        fontSize = 12.sp,
        modifier = Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val pull = 4.dp.roundToPx()
            layout(placeable.width, placeable.height - pull) { placeable.place(0, -pull) }
        },
    )
}

@Composable
private fun RoutineExerciseItem(
    item: RoutineExerciseDraft,
    index: Int,
    submitting: Boolean,
    onOpenDetails: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onAddSet: (String) -> Unit,
    onRemoveExercise: (String) -> Unit,
    onRemoveSet: (String, String) -> Unit,
    onUpdateSetField: (String, String, ExerciseTypeFieldDescriptor, String) -> Unit,
) {
    val c = ForgeTheme.colors
    val fields = remember(item.exerciseType) { fieldsForExerciseType(requireExerciseType(item.exerciseType)) }
    val name = item.exercise.name

    Column(
        Modifier
            .fillMaxWidth()
            .borderTop(c.sep, 1.dp)
            .padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .pressable(
                        onClick = { onOpenDetails(item.exercise.id) },
                        label = "View $name details",
                        enabled = !submitting,
                    ),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ForgeText(
                    text = name,
                    color = c.fg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(IconName.INFORMATION_OUTLINE, size = 18.dp, variant = IconVariant.Sub)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .testTag("routine-exercise-$index-move-up")
                        .pressable(onClick = { onMove(index, -1) }, label = "Move $name up", enabled = !submitting),
                ) { Icon(IconName.CHEVRON_UP, size = 20.dp, variant = IconVariant.Sub) }
                Box(
                    Modifier
                        .testTag("routine-exercise-$index-move-down")
                        .pressable(onClick = { onMove(index, 1) }, label = "Move $name down", enabled = !submitting),
                ) { Icon(IconName.CHEVRON_DOWN, size = 20.dp, variant = IconVariant.Sub) }
            }
        }
        for ((setIndex, set) in item.sets.withIndex()) {
            key(set.localId) {
                RoutineSetRow(
                    set = set,
                    setIndex = setIndex,
                    exerciseIndex = index,
                    exerciseLocalId = item.localId,
                    exerciseName = name,
                    fields = fields,
                    disabled = submitting,
                    onRemoveSet = onRemoveSet,
                    onUpdateSetField = onUpdateSetField,
                )
            }
        }
        ForgeText(
            text = "+ Add set",
            color = c.accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(top = 10.dp)
                .testTag("routine-exercise-$index-add-set")
                .pressable(onClick = { onAddSet(item.localId) }, label = "Add set to $name", enabled = !submitting),
        )
        ForgeText(
            text = "Remove exercise",
            color = c.danger,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(top = 8.dp)
                .testTag("routine-exercise-$index-remove")
                .pressable(onClick = { onRemoveExercise(item.localId) }, label = "Remove $name", enabled = !submitting),
        )
    }
}

@Composable
private fun RoutineSetRow(
    set: RoutineSetDraft,
    setIndex: Int,
    exerciseIndex: Int,
    exerciseLocalId: String,
    exerciseName: String,
    fields: List<ExerciseTypeFieldDescriptor>,
    disabled: Boolean,
    onRemoveSet: (String, String) -> Unit,
    onUpdateSetField: (String, String, ExerciseTypeFieldDescriptor, String) -> Unit,
) {
    val c = ForgeTheme.colors
    Row(
        modifier = Modifier.padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ForgeText(text = "${setIndex + 1}", color = c.sub, fontSize = 13.sp, modifier = Modifier.width(20.dp))
        SetFieldInputs(
            fields = fields,
            inputModifier = Modifier.width(72.dp).height(36.dp),
            inputTextStyle = TextStyle(fontSize = 15.sp, textAlign = TextAlign.Center),
            inputShape = SetInputShape,
            valueForField = { key -> set.valueFor(key) },
            onChangeField = { field, text -> onUpdateSetField(exerciseLocalId, set.localId, field, text) },
            contentDescriptionForField = { "Routine set ${setIndex + 1} ${it.inputLabel} for $exerciseName" },
            testTagForField = { "routine-set-$exerciseIndex-$setIndex-${it.name.lowercase()}" },
            editable = !disabled,
        )
        Box(
            Modifier
                .testTag("routine-set-$exerciseIndex-$setIndex-remove")
                .pressable(
                    onClick = { onRemoveSet(exerciseLocalId, set.localId) },
                    label = "Remove set ${setIndex + 1} from $exerciseName",
                    enabled = !disabled,
                ),
        ) { Icon(IconName.CLOSE, size = 18.dp, variant = IconVariant.Sub) }
    }
}

private fun RoutineSetDraft.valueFor(key: SetFieldKey): Double? = when (key) {
    SetFieldKey.WEIGHT -> targetWeight
    SetFieldKey.REPS -> targetReps?.toDouble()
    SetFieldKey.DURATION -> targetDurationSeconds?.toDouble()
    SetFieldKey.DISTANCE -> targetDistanceMeters
}
