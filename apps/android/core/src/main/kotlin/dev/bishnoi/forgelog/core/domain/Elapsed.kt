package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.util.jsNumberToString

/** `hh:mm:ss`; negative input clamps to zero and fractions are floored. */
fun formatElapsed(totalSeconds: Double): String {
    val safeSeconds = maxOf(0.0, Math.floor(totalSeconds))
    val hours = Math.floor(safeSeconds / 3600)
    val minutes = Math.floor((safeSeconds % 3600) / 60)
    val seconds = safeSeconds % 60

    return listOf(hours, minutes, seconds).joinToString(":") { jsNumberToString(it).padStart(2, '0') }
}

fun formatElapsed(totalSeconds: Long): String = formatElapsed(totalSeconds.toDouble())

fun formatElapsed(totalSeconds: Int): String = formatElapsed(totalSeconds.toDouble())
