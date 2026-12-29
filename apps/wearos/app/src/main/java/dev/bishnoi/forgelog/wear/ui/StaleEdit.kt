package dev.bishnoi.forgelog.wear.ui

/**
 * Runs an edit from a screen. The phone can finish a workout or delete a set between drawing the
 * screen and the tap; the repository rejects such an edit, and here that means nothing is left to do.
 */
internal suspend fun <T> ignoringStaleEdit(edit: suspend () -> T): T? = try {
    edit()
} catch (_: IllegalArgumentException) {
    null
}
