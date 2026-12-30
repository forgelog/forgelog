package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.core.domain.ExerciseTypeFieldDescriptor
import dev.bishnoi.forgelog.core.domain.formatElapsed
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.FinishWorkoutSheet
import dev.bishnoi.forgelog.mobile.ui.components.ForgeAlert
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.KeyboardAwareLazyColumn
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheet
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheetAction
import dev.bishnoi.forgelog.mobile.ui.components.OptionsSheetCancel
import dev.bishnoi.forgelog.mobile.ui.components.PillButton
import dev.bishnoi.forgelog.mobile.ui.components.PillButtonVariant
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.SetFieldInputs
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val CompletedRowShape = RoundedCornerShape(10.dp)
private val InputShape = RoundedCornerShape(8.dp)
private val CheckShape = RoundedCornerShape(8.dp)
private val ToastShape = RoundedCornerShape(14.dp)

private const val TOAST_VISIBLE_MS = 3000L
private const val TOAST_ANIMATION_MS = 180

/**
 * [pickedExerciseId] is the exercise handed back by the library in pick mode; call [onPickedExerciseConsumed] after adding it (RN `setParams({ pickedExerciseId: undefined })`). [onPopToTop] is RN `popToTop()` (back to the tabs).
 *
 * Port of `ActiveWorkoutScreen.tsx`. All state lives in [ActiveWorkoutViewModel], so leaving for
 * the library or an exercise page and coming back shows the same workout without a reload flash.
 */
@Composable
fun ActiveWorkoutScreen(
    workoutId: String,
    pickedExerciseId: String?,
    onBack: () -> Unit,
    onPopToTop: () -> Unit,
    onPickExercise: () -> Unit,
    onOpenExerciseDetail: (String) -> Unit,
    onPickedExerciseConsumed: () -> Unit,
) {
    val services = LocalAppServices.current
    val vm = viewModel { ActiveWorkoutViewModel(services, workoutId) }
    val ui by vm.ui.collectAsState()
    val c = ForgeTheme.colors

    val currentOnBack = rememberUpdatedState(onBack)
    val currentOnPopToTop = rememberUpdatedState(onPopToTop)
    val currentOnOpenDetail = rememberUpdatedState(onOpenExerciseDetail)
    val currentOnPicked = rememberUpdatedState(onPickedExerciseConsumed)

    FocusEffect(vm) { vm.onFocused(pickedExercisePending = pickedExerciseId != null) }

    // The pick is handed to the view model and cleared from the route in the same step, so it is
    // added exactly once, also if the screen is recreated while the add is still running.
    LaunchedEffect(pickedExerciseId) {
        val picked = pickedExerciseId ?: return@LaunchedEffect
        vm.addPickedExercise(picked)
        currentOnPicked.value()
    }

    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                ActiveWorkoutEvent.GoBack -> currentOnBack.value()
                ActiveWorkoutEvent.PopToTop -> currentOnPopToTop.value()
            }
        }
    }

    val actions = remember(vm) {
        object : WorkoutActions {
            override fun openExercise(exerciseId: String) = currentOnOpenDetail.value(exerciseId)
            override fun moveExercise(workoutExerciseId: String, delta: Int) = vm.moveExercise(workoutExerciseId, delta)
            override fun showOptions(workoutExerciseId: String) = vm.showExerciseOptions(workoutExerciseId)
            override fun editField(
                workoutExerciseId: String,
                exerciseId: String,
                setId: String,
                field: ExerciseTypeFieldDescriptor,
                raw: String,
            ) = vm.editSetField(workoutExerciseId, exerciseId, setId, field, raw)

            override fun toggleComplete(workoutExerciseId: String, setId: String, completed: Boolean) =
                vm.toggleComplete(workoutExerciseId, setId, completed)

            override fun removeSet(workoutExerciseId: String, setId: String) = vm.removeSet(workoutExerciseId, setId)
            override fun addSet(workoutExerciseId: String) = vm.addSet(workoutExerciseId)
        }
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        val title = ui.title
        when {
            ui.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Message("Loading workout...")
            }
            ui.loadError != null || title == null -> Column(Modifier.fillMaxSize()) {
                ScreenHeader(title = "Workout", onLeadingPress = onBack)
                Message(ui.loadError ?: "Workout not found.", Modifier.padding(top = 24.dp))
            }
            else -> WorkoutContent(
                vm = vm,
                title = title,
                actions = actions,
                onBack = onBack,
                onAddExercise = onPickExercise,
            )
        }
        ForgeAlert(state = ui.alerts.firstOrNull(), onClosed = vm::alertClosed)
    }
}

@Composable
private fun Message(text: String, modifier: Modifier = Modifier) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
}

@Composable
private fun WorkoutContent(
    vm: ActiveWorkoutViewModel,
    title: String,
    actions: WorkoutActions,
    onBack: () -> Unit,
    onAddExercise: () -> Unit,
) {
    val ui by vm.ui.collectAsState()
    var toastTop by remember { mutableIntStateOf(-1) }
    val density = LocalDensity.current

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(
                title = title,
                onLeadingPress = onBack,
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(28.dp).pressable(onClick = vm::discard, label = "Discard workout"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(IconName.TRASH_CAN_OUTLINE, size = 20.dp, variant = IconVariant.Sub)
                        }
                        PillButton(
                            label = if (ui.preparingFinish) "Loading..." else "Finish",
                            onPress = vm::finish,
                            variant = PillButtonVariant.Filled,
                            disabled = ui.preparingFinish,
                        )
                    }
                },
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .onPlaced { toastTop = (it.positionInParent().y + it.size.height + with(density) { 8.dp.toPx() }).toInt() }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                ElapsedTimer(startedAtMs = ui.startedAtMs)
            }
            ExerciseList(vm = vm, actions = actions, onAddExercise = onAddExercise)
        }

        ui.notice?.let { notice ->
            WorkoutToast(
                notice = notice,
                top = { if (toastTop < 0) with(density) { 128.dp.roundToPx() } else toastTop },
                onHidden = vm::noticeHidden,
            )
        }

        ExerciseOptionsSheet(
            state = ui.exerciseOptions,
            onClose = vm::closeExerciseOptions,
            onClosed = vm::exerciseOptionsClosed,
            onRemove = vm::confirmRemoveExercise,
        )
        FinishWorkoutSheet(
            state = ui.finishSheet,
            onClose = vm::closeFinishSheet,
            onClosed = vm::finishSheetClosed,
            onNameChange = vm::finishRoutineNameChanged,
            onFinish = vm::finishWithAction,
        )
    }
}

/**
 * The only thing that ticks: it owns the clock state, so every second only this text is redrawn,
 * not the header or the list.
 */
@Composable
private fun ElapsedTimer(startedAtMs: Long) {
    var seconds by remember(startedAtMs) { mutableLongStateOf(elapsedSeconds(startedAtMs)) }
    LaunchedEffect(startedAtMs) {
        while (true) {
            seconds = elapsedSeconds(startedAtMs)
            // Wake up just after the next whole second since the start.
            delay(1000L - (System.currentTimeMillis() - startedAtMs).mod(1000L))
        }
    }
    ForgeText(
        text = formatElapsed(seconds),
        color = ForgeTheme.colors.accent,
        fontSize = 28.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        tabularNums = true,
    )
}

private fun elapsedSeconds(startedAtMs: Long): Long = maxOf(0L, (System.currentTimeMillis() - startedAtMs) / 1000)

@Composable
private fun ExerciseList(vm: ActiveWorkoutViewModel, actions: WorkoutActions, onAddExercise: () -> Unit) {
    val exercises by vm.exercises.collectAsState()
    val listState: LazyListState = rememberLazyListState()

    // Bring a newly added exercise into view (RN `scrollToIndex` after the count grows).
    LaunchedEffect(exercises.size) {
        val count = exercises.size
        val previous = vm.lastExerciseCount
        vm.lastExerciseCount = count
        if (previous != null && count > previous) listState.animateScrollToItem(count - 1)
    }

    KeyboardAwareLazyColumn(
        modifier = Modifier.fillMaxSize().testTag("workout-keyboard-aware-scroll-view"),
        state = listState,
        contentPadding = PaddingValues(
            bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        ),
    ) {
        itemsIndexed(exercises, key = { _, item -> item.id }, contentType = { _, _ -> "exercise" }) { index, item ->
            ExerciseItem(item = item, index = index, actions = actions)
        }
        item(key = "add-exercise", contentType = "footer") {
            PillButton(
                label = "Add Exercise",
                onPress = onAddExercise,
                variant = PillButtonVariant.Outlined,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun ExerciseItem(item: ExerciseView, index: Int, actions: WorkoutActions) {
    val c = ForgeTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .borderTop(c.sep, 1.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    // RN tags the name Text; test tags never merge into a parent, so the tag sits
                    // on this row, which is what carries the name for accessibility anyway.
                    .testTag("workout-exercise-$index-name")
                    .pressable(onClick = { actions.openExercise(item.exerciseId) }, label = "View ${item.name} details"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ForgeText(
                    text = item.name,
                    color = c.fg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(IconName.INFORMATION_OUTLINE, size = 18.dp, variant = IconVariant.Sub)
            }
            // Touch targets are 28dp (RN hitSlop 8 around a 20dp icon); the row is shifted so the
            // icons sit where RN draws them.
            Row(Modifier.offset(x = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(IconName.CHEVRON_UP, "Move ${item.name} up", "workout-exercise-$index-move-up") {
                    actions.moveExercise(item.id, -1)
                }
                IconButton(IconName.CHEVRON_DOWN, "Move ${item.name} down", "workout-exercise-$index-move-down") {
                    actions.moveExercise(item.id, 1)
                }
                IconButton(IconName.DOTS_VERTICAL, "Exercise options ${item.name}", "workout-exercise-$index-options") {
                    actions.showOptions(item.id)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ColumnLabel("SET", Modifier.width(26.dp))
            ColumnLabel("PREV", Modifier.width(52.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (field in item.fields) ColumnLabel(field.columnLabel.uppercase(), Modifier.weight(1f))
            }
            Box(Modifier.width(60.dp))
        }
        for (set in item.sets) {
            key(set.id) {
                SetRow(
                    set = set,
                    exerciseIndex = index,
                    workoutExerciseId = item.id,
                    exerciseId = item.exerciseId,
                    exerciseName = item.name,
                    fields = item.fields,
                    actions = actions,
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
                .testTag("workout-exercise-$index-add-set")
                .pressable(onClick = { actions.addSet(item.id) }, label = "Add set to ${item.name}"),
        )
    }
}

@Composable
private fun IconButton(icon: IconName, label: String, tag: String, onPress: () -> Unit) {
    Box(
        Modifier.size(28.dp).testTag(tag).pressable(onClick = onPress, label = label),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, size = 20.dp, variant = IconVariant.Sub)
    }
}

@Composable
private fun ColumnLabel(text: String, modifier: Modifier) {
    ForgeText(
        text = text,
        color = ForgeTheme.colors.sub,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

@Composable
private fun SetRow(
    set: SetView,
    exerciseIndex: Int,
    workoutExerciseId: String,
    exerciseId: String,
    exerciseName: String,
    fields: List<ExerciseTypeFieldDescriptor>,
    actions: WorkoutActions,
) {
    val c = ForgeTheme.colors
    val setIndex = set.number - 1
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .then(if (set.completed) Modifier.background(c.asoft, CompletedRowShape) else Modifier)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ForgeText(text = set.number.toString(), color = c.sub, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.width(26.dp))
        ForgeText(text = set.previous, color = c.sub, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.width(52.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SetFieldInputs(
                fields = fields,
                inputModifier = Modifier.weight(1f).height(36.dp),
                inputTextStyle = TextStyle(fontSize = 15.sp, textAlign = TextAlign.Center),
                inputShape = InputShape,
                valueForField = set::valueFor,
                onChangeField = { field, raw -> actions.editField(workoutExerciseId, exerciseId, set.id, field, raw) },
                contentDescriptionForField = { field -> "Workout set ${set.number} ${field.inputLabel} for $exerciseName" },
                testTagForField = { key -> "workout-set-$exerciseIndex-$setIndex-${key.name.lowercase()}" },
                resetKey = set.rollbackCount,
            )
        }
        if (set.isRecord) {
            // RN renders this with the platform default text colour; the theme foreground keeps it readable.
            ForgeText(text = "PR", color = c.fg, fontSize = 16.sp)
        }
        Box(
            Modifier
                .size(36.dp)
                .testTag("workout-set-$exerciseIndex-$setIndex-complete")
                .background(if (set.completed) c.accent else Color.Transparent, CheckShape)
                .border(1.dp, if (set.completed) c.accent else c.chipbd, CheckShape)
                .pressable(
                    onClick = { actions.toggleComplete(workoutExerciseId, set.id, !set.completed) },
                    label = "${if (set.completed) "Uncomplete" else "Complete"} set ${set.number} for $exerciseName",
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(IconName.CHECK, size = 18.dp, color = if (set.completed) Color.White else c.sub)
        }
        Box(
            Modifier
                .size(24.dp)
                .testTag("workout-set-$exerciseIndex-$setIndex-remove")
                .pressable(
                    onClick = { actions.removeSet(workoutExerciseId, set.id) },
                    label = "Remove set ${set.number} from $exerciseName",
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(IconName.CLOSE, size = 16.dp, variant = IconVariant.Sub)
        }
    }
}

@Composable
private fun ExerciseOptionsSheet(
    state: ExerciseOptionsState?,
    onClose: () -> Unit,
    onClosed: () -> Unit,
    onRemove: () -> Unit,
) {
    if (state == null) return
    OptionsSheet(
        title = state.name,
        testTag = "workout-exercise-options-sheet",
        onClosed = onClosed,
        closing = state.closing,
    ) {
        OptionsSheetAction(
            label = "Remove exercise",
            icon = IconName.TRASH_CAN_OUTLINE,
            onPress = onRemove,
            testTag = "workout-exercise-action-remove",
            destructive = true,
            accessibilityLabel = "Remove ${state.name} from workout",
        )
        OptionsSheetCancel(onPress = onClose, accessibilityLabel = "Cancel exercise options")
    }
}

/**
 * Slides/fades in for 180 ms, stays 3 s, then fades out and reports itself hidden. A new notice
 * (new id) restarts the whole thing. Animated in the draw phase only: nothing recomposes.
 */
@Composable
private fun WorkoutToast(notice: WorkoutNotice, top: () -> Int, onHidden: (Int) -> Unit) {
    val c = ForgeTheme.colors
    val density = LocalDensity.current
    val opacity = remember { Animatable(0f) }
    val translateY = remember { Animatable(-12f) }
    val currentOnHidden = rememberUpdatedState(onHidden)
    val isRecord = notice.kind == WorkoutNoticeKind.PersonalRecord

    LaunchedEffect(notice.id) {
        opacity.snapTo(0f)
        translateY.snapTo(-12f)
        // Enter, in parallel.
        coroutineScope {
            launch { opacity.animateTo(1f, tween(TOAST_ANIMATION_MS)) }
            launch { translateY.animateTo(0f, tween(TOAST_ANIMATION_MS)) }
        }
        delay(TOAST_VISIBLE_MS)
        coroutineScope {
            launch { opacity.animateTo(0f, tween(TOAST_ANIMATION_MS)) }
            launch { translateY.animateTo(-8f, tween(TOAST_ANIMATION_MS)) }
        }
        currentOnHidden.value(notice.id)
    }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .offset { IntOffset(0, top()) },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .graphicsLayer {
                    alpha = opacity.value
                    translationY = translateY.value * density.density
                }
                .background(c.card, ToastShape)
                .border(1.dp, c.accent, ToastShape)
                .semantics {
                    contentDescription = "${notice.title}. ${notice.detail}"
                    liveRegion = LiveRegionMode.Polite
                }
                .testTag(if (isRecord) "personal-record-toast" else "other-workout-toast")
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(34.dp).background(c.accent, CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (isRecord) IconName.TROPHY_OUTLINE else IconName.DUMBBELL, size = 18.dp, color = c.bg)
            }
            Column(Modifier.weight(1f)) {
                ForgeText(text = notice.title, color = c.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                ForgeText(text = notice.detail, color = c.sub, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
