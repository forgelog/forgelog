package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp

/**
 * Exposes `Modifier.testTag` values as accessibility resource ids (what React Native's `testID`
 * does). Every separate window (dialog, bottom sheet) is its own semantics root, so each one
 * needs this at its top, not only the activity root.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.testTagsAsResourceIds(): Modifier = semantics { testTagsAsResourceId = true }

/** Wrap the content of a `Dialog` / `ModalBottomSheet` so its tags are visible to UI automation. */
@Composable
fun TaggedWindowRoot(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.testTagsAsResourceIds()) { content() }
}

/** RN `borderTopWidth` on a pressable row: a line drawn along the top edge. */
fun Modifier.borderTop(color: Color, width: Dp): Modifier = drawBehind {
    val w = width.toPx()
    drawLine(color, Offset(0f, w / 2f), Offset(size.width, w / 2f), strokeWidth = w)
}

/** RN `borderBottomWidth`: a line drawn along the bottom edge, inside the bounds. */
fun Modifier.borderBottom(color: Color, width: Dp): Modifier = drawBehind {
    val w = width.toPx()
    drawLine(color, Offset(0f, size.height - w / 2f), Offset(size.width, size.height - w / 2f), strokeWidth = w)
}

/**
 * RN `Pressable` with no `android_ripple`/pressed style: tap target, button semantics and an
 * accessibility label, but no indication. Pass [label] as the RN `accessibilityLabel`.
 */
fun Modifier.pressable(
    onClick: () -> Unit,
    label: String? = null,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
): Modifier {
    val base = this.clickable(
        interactionSource = null,
        indication = null,
        enabled = enabled,
        onClickLabel = onClickLabel,
        role = role,
        onClick = onClick,
    )
    return if (label != null) base.semantics { contentDescription = label } else base
}
