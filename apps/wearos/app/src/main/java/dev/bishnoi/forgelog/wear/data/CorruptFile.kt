package dev.bishnoi.forgelog.wear.data

import java.io.File

/**
 * Keeps one copy of a state file that could not be read (the first, so a later failure does not
 * replace it) next to it, so its workouts can be recovered. Never throws.
 */
internal fun preserveUnreadableFile(file: File, log: (String, Throwable?) -> Unit) {
    val copy = File(file.parentFile, file.nameWithoutExtension + ".corrupt." + file.extension)
    try {
        if (!file.exists()) return
        if (copy.exists()) return log("Unreadable ${file.name}; ${copy.name} already holds an earlier copy", null)
        file.copyTo(copy)
        log("Unreadable ${file.name} was copied to ${copy.name}", null)
    } catch (e: Exception) {
        log("Could not copy the unreadable ${file.name} aside", e)
    }
}
