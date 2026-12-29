package dev.bishnoi.forgelog.wear.sync

import com.google.android.gms.tasks.Task
import java.io.IOException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Waits for a Play Services task without blocking a thread. A result that arrives after the caller
 * was cancelled goes to [dispose].
 */
internal suspend fun <T> Task<T>.await(dispose: (T) -> Unit = {}): T = suspendCancellableCoroutine { continuation ->
    // Runs on the completing thread, so a result is never stuck behind a busy main thread.
    addOnCompleteListener(Runnable::run) { task ->
        when {
            // Not a CancellationException: the sync engine would take that for its own shutdown.
            task.isCanceled -> continuation.resumeWithException(IOException("Data Layer call cancelled"))
            task.isSuccessful -> continuation.resume(task.result) { _, result, _ -> dispose(result) }
            else -> continuation.resumeWithException(task.exception ?: IOException("Data Layer call failed"))
        }
    }
}
