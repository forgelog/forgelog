package dev.bishnoi.forgelog.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Port of React Navigation's `useFocusEffect` for (re)loading: runs [block] each time the screen
 * comes to the front, and cancels it when the screen leaves. It waits for STARTED, not RESUMED,
 * because a navigation entry only resumes after its transition has finished.
 */
@Composable
fun FocusEffect(key: Any?, block: suspend () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentBlock by rememberUpdatedState(block)
    LaunchedEffect(lifecycle, key) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Compose tests resume effects on whichever thread finished the work; UI state must only
            // change on the main thread. In the app this is already the main thread.
            withContext(Dispatchers.Main.immediate) { currentBlock() }
        }
    }
}
