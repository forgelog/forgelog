package dev.bishnoi.forgelog.mobile.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

/**
 * Shared bottom-sheet behaviour behind the RN `@expo/ui` `BottomSheet` usages:
 *  - opens on composition (RN `index = 0`); setting [closing] animates it away (`index = -1`);
 *  - [onClosed] fires exactly when the sheet has finished closing, however that happened
 *    (swipe, scrim tap, back, or [closing]);
 *  - with [enablePanDownToClose] false the user cannot dismiss it (swipe, scrim, back).
 *
 * The content runs in the sheet's own window, so it is wrapped in a [TaggedWindowRoot] to keep
 * `testTag` ids visible to UI automation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForgeBottomSheet(
    closing: Boolean,
    enablePanDownToClose: Boolean,
    onClosed: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = ForgeTheme.colors
    val userMayDismiss by rememberUpdatedState(enablePanDownToClose || closing)
    val currentOnClosed by rememberUpdatedState(onClosed)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = remember { { target: SheetValue -> target != SheetValue.Hidden || userMayDismiss } },
    )

    LaunchedEffect(closing) {
        if (closing) {
            sheetState.hide()
            currentOnClosed()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (userMayDismiss) currentOnClosed() },
        sheetState = sheetState,
        containerColor = c.card,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = enablePanDownToClose),
    ) {
        TaggedWindowRoot {
            Column(content = content)
        }
    }
}
