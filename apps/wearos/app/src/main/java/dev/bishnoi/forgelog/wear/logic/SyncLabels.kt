package dev.bishnoi.forgelog.wear.logic

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS

/** "Routines synced 5 min ago". Only about routines: workouts have their own waiting count. */
fun lastSyncedLabel(nowMs: Long, syncedAtMs: Long): String {
    val age = (nowMs - syncedAtMs).coerceAtLeast(0)
    val relative = when {
        age < MINUTE_MS -> "just now"
        age < HOUR_MS -> "${age / MINUTE_MS} min ago"
        age < DAY_MS -> "${age / HOUR_MS} h ago"
        else -> "${age / DAY_MS} d ago"
    }
    return "Routines synced $relative"
}

fun waitingForPhoneLabel(count: Int): String =
    if (count == 1) "1 workout waiting for phone" else "$count workouts waiting for phone"
