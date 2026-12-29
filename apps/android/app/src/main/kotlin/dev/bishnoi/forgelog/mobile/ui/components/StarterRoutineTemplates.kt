package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bishnoi.forgelog.core.domain.ROUTINE_TEMPLATES
import dev.bishnoi.forgelog.core.domain.RoutineTemplate
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

@Immutable
data class StarterRoutineSheetState(
    val template: RoutineTemplate,
    val closing: Boolean = false,
)

private val ExerciseListShape = RoundedCornerShape(14.dp)

/** Port of `StarterRoutineGrid`: two-column grid of starter routine cards. */
@Composable
fun StarterRoutineGrid(
    onOpenActions: (RoutineTemplate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = ForgeTheme.colors
    val configuration = LocalConfiguration.current
    // RN: floor((width - 44) / 2) where 44 = 2 * 16 screen padding + 12 gap; the height grows with font scale.
    val cardSize = floor((configuration.screenWidthDp - 44) / 2f).toInt()
    val cardHeight = max(cardSize, ceil(164 * configuration.fontScale).toInt())

    Column(modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            ForgeText(text = "Starter Routines", color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            ForgeText(text = "Customize and save", color = c.sub, fontSize = 13.sp)
        }
        for (rowTemplates in ROUTINE_TEMPLATES.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (template in rowTemplates) {
                    StarterRoutineCard(template, cardSize, cardHeight, onOpenActions)
                }
            }
        }
    }
}

@Composable
private fun StarterRoutineCard(
    template: RoutineTemplate,
    sizeDp: Int,
    heightDp: Int,
    onOpenActions: (RoutineTemplate) -> Unit,
) {
    val c = ForgeTheme.colors
    Box(
        Modifier
            .testTag("starter-routine-card-${template.id}")
            .size(width = sizeDp.dp, height = heightDp.dp),
    ) {
        Card(Modifier.fillMaxWidth().fillMaxHeight(), contentPadding = 0.dp, clip = true) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pressable(
                        onClick = { onOpenActions(template) },
                        label = "Starter routine ${template.name}",
                        // RN accessibilityHint; Compose has no hint, the click label is read by TalkBack.
                        onClickLabel = "${template.description} Opens routine actions.",
                    )
                    .padding(14.dp),
            ) {
                Column {
                    ForgeText(
                        text = template.name,
                        color = c.fg,
                        fontSize = 17.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                    )
                    ForgeText(
                        text = "${template.exercises.size} exercises",
                        color = c.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (exercise in template.exercises.take(2)) {
                        ForgeText(
                            text = exercise.exerciseName,
                            color = c.sub,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            maxLines = 1,
                        )
                    }
                    if (template.exercises.size > 2) {
                        ForgeText(
                            text = "+${template.exercises.size - 2} more",
                            color = c.sub,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Port of `StarterRoutineActionsSheet`. RN snaps at 55% / 85% of the screen; Material's sheet has
 * no custom snap points, so the sheet opens at the content height clamped to that range.
 */
@Composable
fun StarterRoutineActionsSheet(
    state: StarterRoutineSheetState?,
    onClose: () -> Unit,
    onClosed: () -> Unit,
    onCreate: (RoutineTemplate) -> Unit,
) {
    if (state == null) return
    val c = ForgeTheme.colors
    val template = state.template
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp

    ForgeBottomSheet(closing = state.closing, enablePanDownToClose = true, onClosed = onClosed) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = screenHeight * 0.55f, max = screenHeight * 0.85f)
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp)
                .testTag("starter-routine-sheet-scroll-view")
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding(),
        ) {
            Column(Modifier.testTag("starter-routine-actions-sheet")) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ForgeText(
                        text = template.name,
                        color = c.fg,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    ForgeText(
                        text = template.description,
                        color = c.sub,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 360.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .background(c.fill, ExerciseListShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    template.exercises.forEachIndexed { index, exercise ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ForgeText(
                                text = (index + 1).toString(),
                                color = c.sub,
                                fontSize = 13.sp,
                                tabularNums = true,
                                modifier = Modifier.width(16.dp),
                            )
                            ForgeText(
                                text = exercise.exerciseName,
                                color = c.fg,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            ForgeText(
                                text = "${exercise.sets.size} sets",
                                color = c.sub,
                                fontSize = 12.sp,
                                tabularNums = true,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("starter-routine-create")
                        .borderTop(c.sep, 1.dp)
                        .pressable(onClick = { onCreate(template) }, label = "Create routine from ${template.name}")
                        .heightIn(min = 52.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(IconName.PLUS_CIRCLE_OUTLINE, size = 20.dp)
                    ForgeText(text = "Create Routine", color = c.fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                OptionsSheetCancel(onPress = onClose, accessibilityLabel = "Cancel starter routine options")
            }
        }
    }
}
