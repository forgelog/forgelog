package dev.bishnoi.forgelog.wear.sync

import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.RoutineList
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.decodeProfile
import dev.bishnoi.forgelog.sync.decodeRoutine
import dev.bishnoi.forgelog.sync.decodeRoutineList
import dev.bishnoi.forgelog.sync.listEntry
import dev.bishnoi.forgelog.wear.data.ReferenceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Applies the phone's reference items (routine list, routines, profile) to the [references]. A bad
 * item is logged and skipped; it never stops the others.
 */
class ReferenceSync(
    private val references: ReferenceRepository,
    private val client: DataLayerClient,
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) {
    suspend fun onList(payload: String) {
        val list = when (val result = decodeRoutineList(payload)) {
            is DecodeResult.Ok -> result.value
            is DecodeResult.Rejected -> return log("Ignored an unreadable routine list (${result.reason})", null)
        }
        references.applyList(list)
        fetchMissing(list)
    }

    suspend fun onRoutine(payload: String) {
        when (val result = decodeRoutine(payload)) {
            is DecodeResult.Ok -> references.applyRoutine(result.value)
            is DecodeResult.Rejected -> log("Ignored an unreadable routine (${result.reason})", null)
        }
    }

    suspend fun onRoutineRemoved(path: String) {
        references.removeRoutine(path.removePrefix(SyncPaths.ROUTINE_PREFIX))
    }

    suspend fun onProfile(payload: String) {
        when (val result = decodeProfile(payload)) {
            is DecodeResult.Ok -> references.applyProfile(result.value)
            is DecodeResult.Rejected -> log("Ignored an unreadable profile (${result.reason})", null)
        }
    }

    /** Reads every reference item the Data Layer holds, so an event missed while the app was stopped is only a delay. */
    suspend fun readAll() {
        guarded("Could not read the routine list") {
            client.items(SyncPaths.ROUTINES).firstOrNull { it.path == SyncPaths.ROUTINES }?.text()?.let { onList(it) }
        }
        guarded("Could not read the routines") {
            for (item in client.items(SyncPaths.ROUTINE_PREFIX)) {
                guarded("Could not apply routine ${item.path}") { item.text()?.let { onRoutine(it) } }
            }
        }
        guarded("Could not read the profile") {
            client.items(SyncPaths.PROFILE).firstOrNull { it.path == SyncPaths.PROFILE }?.text()?.let { onProfile(it) }
        }
    }

    // A routine event may have been missed: read any listed routine the watch lacks or holds in an older version.
    private suspend fun fetchMissing(list: RoutineList) {
        val held = references.state.first().routines
        for (entry in list.routines) {
            if (held[entry.id]?.listEntry()?.hash == entry.hash) continue
            guarded("Could not fetch routine ${entry.id}") {
                val path = SyncPaths.routine(entry.id)
                client.items(path).firstOrNull { it.path == path }?.text()?.let { onRoutine(it) }
            }
        }
    }

    private fun RemoteItem.text(): String? = payload?.let {
        try {
            PayloadCodec.decode(it)
        } catch (e: java.io.IOException) {
            log("Unreadable payload at $path", e)
            null
        }
    }

    private suspend fun guarded(message: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log(message, e)
        }
    }
}
