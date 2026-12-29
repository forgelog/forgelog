package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.db.repositories.ReferenceSnapshot
import dev.bishnoi.forgelog.sync.DecodeResult
import dev.bishnoi.forgelog.sync.RoutineList
import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.sync.decodeRoutineList
import dev.bishnoi.forgelog.sync.encodeProfile
import dev.bishnoi.forgelog.sync.encodeRoutine
import dev.bishnoi.forgelog.sync.encodeRoutineList
import dev.bishnoi.forgelog.sync.listEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The phone's own Data Layer items for reference data. Every call may throw; deleting a missing item is not an error. */
interface ReferenceSink {
    suspend fun put(path: String, json: String)

    suspend fun delete(path: String)

    /** The JSON of this device's item at [path], or null if there is none or it cannot be read. */
    suspend fun readOwn(path: String): String?
}

/**
 * Publishes the routines, the routine list and the profile (see data/contracts/README.md) and
 * keeps them current.
 *
 * Each routine is its own item so none comes near the item size limit. Only what changed since the
 * last successful publish in this process goes out, routines before the list that names them. The
 * first publish of a process sends everything (the Data Layer ignores identical items), but keeps
 * the list's `published_at_ms` unless its content changed, by reading back the item written
 * earlier; nothing is persisted. [publish] with `everything` is the answer to a watch's
 * request-sync: it rewrites all items with a new `published_at_ms`.
 */
class ReferencePublisher(
    private val load: suspend () -> ReferenceSnapshot,
    private val sink: ReferenceSink,
    private val clock: () -> Long,
    private val log: (message: String, cause: Throwable?) -> Unit = { _, _ -> },
) {
    private val lock = Mutex()
    private var started = false
    private var published = HashMap<String, String>() // routine id to the hash last sent
    private var list: RoutineList? = null // what the Data Layer holds, once known
    private var listSent = false
    private var profile: String? = null
    private val stale = LinkedHashSet<String>() // routine ids whose items still have to be deleted

    /** Republishes after database writes once they settle (finishing a set or saving a routine commits in bursts). */
    fun start(scope: CoroutineScope, databaseChanges: Flow<Unit>, settle: Duration = 1.seconds) {
        scope.launch {
            try {
                databaseChanges.collectLatest {
                    delay(settle)
                    publish()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                log("Could not watch the database for reference data changes", error)
            }
        }
    }

    /** Returns true when everything that needed sending was sent. Failures are logged and retried by the next call. */
    suspend fun publish(everything: Boolean = false): Boolean = lock.withLock {
        try {
            publishLocked(everything)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log("Could not publish reference data", error)
            false
        }
    }

    private suspend fun publishLocked(everything: Boolean): Boolean {
        val snapshot = load()
        if (!started) {
            list = readBackList()
            started = true
        }
        val entries = snapshot.routines.map { it.listEntry() }
        val previous = list
        val unchanged = previous != null && previous.routines == entries
        val publishedAtMs = when {
            unchanged && !everything -> previous!!.publishedAtMs
            else -> maxOf(clock(), (previous?.publishedAtMs ?: -1L) + 1)
        }
        val current = snapshot.routines.map { it.id }.toSet()
        stale += (previous?.routines?.map { it.id }.orEmpty() + published.keys).filter { it !in current }

        for ((routine, entry) in snapshot.routines.zip(entries)) {
            if (!everything && published[routine.id] == entry.hash) continue
            if (!guarded("Could not publish routine ${routine.id}") { sink.put(SyncPaths.routine(routine.id), encodeRoutine(routine)) }) return false
            published[routine.id] = entry.hash
        }
        if (everything || !unchanged || !listSent) {
            val next = RoutineList(entries, publishedAtMs)
            if (!guarded("Could not publish the routine list") { sink.put(SyncPaths.ROUTINES, encodeRoutineList(next)) }) return false
            list = next
            listSent = true
        }
        val profileJson = encodeProfile(snapshot.profile)
        if (everything || profileJson != profile) {
            if (!guarded("Could not publish the profile") { sink.put(SyncPaths.PROFILE, profileJson) }) return false
            profile = profileJson
        }
        var ok = true
        for (id in stale.toList()) {
            if (guarded("Could not remove routine $id") { sink.delete(SyncPaths.routine(id)) }) {
                stale -= id
                published.remove(id)
            } else {
                ok = false
            }
        }
        return ok
    }

    private suspend fun readBackList(): RoutineList? {
        val json = sink.readOwn(SyncPaths.ROUTINES) ?: return null
        return (decodeRoutineList(json) as? DecodeResult.Ok)?.value
    }

    private suspend fun guarded(message: String, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        log(message, error)
        false
    }
}
