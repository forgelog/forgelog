package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** Distance kept between a focused input and the keyboard (RN `bottomOffset`). */
val KEYBOARD_INPUT_BOTTOM_OFFSET = 16.dp

/**
 * Port of `KeyboardAwareListScrollView`: a lazy list that shrinks with the keyboard
 * (`imePadding`, with `adjustResize` in the manifest) so the focused input scrolls into view.
 * Inputs add the extra [KEYBOARD_INPUT_BOTTOM_OFFSET] with [keyboardInputBottomOffset].
 */
@Composable
fun KeyboardAwareLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(
        modifier = modifier.imePadding(),
        state = state,
        contentPadding = contentPadding,
        content = content,
    )
}

/**
 * Asks enclosing scrollables to reveal [KEYBOARD_INPUT_BOTTOM_OFFSET] of space below this
 * element when it is brought into view (e.g. a text field gaining focus).
 */
@Suppress("DEPRECATION") // BringIntoViewResponder: the node replacement is not usable for a plain offset yet
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.keyboardInputBottomOffset(): Modifier {
    val offsetPx = with(LocalDensity.current) { KEYBOARD_INPUT_BOTTOM_OFFSET.toPx() }
    val responder = androidx.compose.runtime.remember(offsetPx) {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect =
                localRect.copy(bottom = localRect.bottom + offsetPx)

            override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
        }
    }
    return this.bringIntoViewResponder(responder)
}
