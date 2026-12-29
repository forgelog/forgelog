package dev.bishnoi.forgelog.sync

/** Where each item lives in a transport that has paths (the Wear Data Layer). See data/contracts/README.md. */
object SyncPaths {
    const val ROOT = "/forgelog/v3"
    const val ROUTINES = "$ROOT/routines"
    const val PROFILE = "$ROOT/profile"
    const val REQUEST_SYNC = "$ROOT/request-sync"
    const val ROUTINE_PREFIX = "$ROOT/routine/"

    fun workout(writer: Writer, workoutId: String) = "$ROOT/workout/${writer.wire}/$workoutId"
    fun workoutPrefix(writer: Writer) = "$ROOT/workout/${writer.wire}/"
    fun acks(writer: Writer) = "$ROOT/acks/${writer.wire}"
    fun routine(routineId: String) = "$ROUTINE_PREFIX$routineId"
}
