package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.ScreenHeader
import dev.bishnoi.forgelog.mobile.ui.components.Select
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryMode
import dev.bishnoi.forgelog.mobile.ui.navigation.ExerciseLibraryReturn
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

private val SearchShape = RoundedCornerShape(12.dp)
private val ThumbShape = RoundedCornerShape(8.dp)

/** In [ExerciseLibraryMode.Pick] a tap calls [onPickExercise]; in Browse it calls [onOpenExerciseDetail]. [returnTo] only labels where the pick goes (the nav graph pops to the caller). */
@Composable
fun ExerciseLibraryScreen(
    mode: ExerciseLibraryMode,
    returnTo: ExerciseLibraryReturn?,
    onBack: () -> Unit,
    onPickExercise: (String) -> Unit,
    onOpenExerciseDetail: (String) -> Unit,
) {
    val services = LocalAppServices.current
    val vm = viewModel { ExerciseLibraryViewModel(services, mode) }
    val state by vm.state.collectAsState()
    val c = ForgeTheme.colors

    // Stable lambdas: rows skip recomposition while the list is unchanged.
    val currentReturnTo by rememberUpdatedState(returnTo)
    val currentOnPick by rememberUpdatedState(onPickExercise)
    val currentOnDetail by rememberUpdatedState(onOpenExerciseDetail)
    val onRowPress = remember(mode) {
        { id: String ->
            if (mode == ExerciseLibraryMode.Pick &&
                (currentReturnTo == ExerciseLibraryReturn.ActiveWorkout || currentReturnTo == ExerciseLibraryReturn.RoutineEditor)
            ) {
                currentOnPick(id)
            } else {
                currentOnDetail(id)
            }
        }
    }
    val onInfoPress = remember { { id: String -> currentOnDetail(id) } }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        ScreenHeader(
            title = if (mode == ExerciseLibraryMode.Pick) "Add exercise" else "Exercises",
            onLeadingPress = onBack,
        )
        SearchField(vm)
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Select(
                label = "Muscle group",
                value = state.muscleGroup,
                options = state.muscleGroups,
                onChange = vm::onMuscleGroupChange,
                modifier = Modifier.weight(1f),
            )
            Select(
                label = "Equipment",
                value = state.equipment,
                options = state.equipmentList,
                onChange = vm::onEquipmentChange,
                modifier = Modifier.weight(1f),
            )
        }
        if (state.loading) {
            Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp).semantics { contentDescription = "Loading exercises" },
                    color = Color(0xFF999999), // RN ActivityIndicator default on Android
                    strokeWidth = 2.dp,
                )
            }
        } else {
            val listState = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                item(key = "count", contentType = "count") {
                    ForgeText(
                        text = "${state.rows.size} exercises",
                        color = c.sub,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    )
                }
                if (state.rows.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        ForgeText(
                            text = if (state.error) "Could not load exercises." else "No exercises match your filters.",
                            color = c.sub,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 24.dp, start = 16.dp, end = 16.dp),
                        )
                    }
                }
                items(state.rows, key = { it.id }, contentType = { "row" }) { row ->
                    ExerciseRow(
                        row = row,
                        pick = mode == ExerciseLibraryMode.Pick,
                        onPress = onRowPress,
                        onInfo = onInfoPress,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchField(vm: ExerciseLibraryViewModel) {
    // Read here, not in the screen, so a keystroke recomposes only this field.
    val value = vm.search
    val onValueChange = vm::onSearchChange
    val c = ForgeTheme.colors
    val textStyle = TextStyle(color = c.fg, fontSize = 16.sp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(12.dp)
            .height(44.dp)
            .background(c.fill, SearchShape)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(IconName.MAGNIFY, size = 20.dp, variant = IconVariant.Sub)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(c.fg),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = "Search exercises" }
                .testTag("exercise-search-input"),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        BasicText("Search exercises", style = textStyle.copy(color = c.sub), maxLines = 1)
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
private fun ExerciseRow(
    row: ExerciseRowUi,
    pick: Boolean,
    onPress: (String) -> Unit,
    onInfo: (String) -> Unit,
) {
    val c = ForgeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("exercise-row-${row.id}")
            .pressable(onClick = { onPress(row.id) }, label = row.label)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Only the row's own label is exposed (RN accessibilityLabel replaces the inner text).
        Row(
            Modifier.weight(1f).clearAndSetSemantics { },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (row.imageUrl != null) {
                ExerciseImage(url = row.imageUrl, targetPx = 168, shape = ThumbShape, modifier = Modifier.size(56.dp))
            } else {
                Box(Modifier.size(56.dp).background(c.fill, ThumbShape))
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                ForgeText(text = row.name, color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                ForgeText(text = row.meta, color = c.sub, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (pick) {
            Box(
                Modifier.size(28.dp).pressable(onClick = { onInfo(row.id) }),
                contentAlignment = Alignment.Center,
            ) {
                Icon(IconName.INFORMATION_OUTLINE, size = 20.dp, variant = IconVariant.Sub)
            }
        } else {
            Icon(IconName.CHEVRON_RIGHT, size = 20.dp, variant = IconVariant.Sub)
        }
    }
}
