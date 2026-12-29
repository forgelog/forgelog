package dev.bishnoi.forgelog.wear.sync

import dev.bishnoi.forgelog.sync.SyncPaths
import dev.bishnoi.forgelog.wear.data.ReferenceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asks the phone to send everything. It succeeds only when a routine list newer than the one held
 * when asked arrives; the phone always rewrites the list with a new `published_at_ms` when asked.
 */
class SyncRequester(
    private val client: DataLayerClient,
    private val references: ReferenceRepository,
    private val timeoutMs: Long = SYNC_TIMEOUT_MS,
    /** Retries workouts that could not be sent or saved earlier. */
    private val refreshWorkouts: () -> Unit = {},
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) {
    suspend fun requestSync(): Boolean {
        refreshWorkouts()
        val before = references.state.first().list?.publishedAtMs ?: -1L
        return try {
            withTimeoutOrNull(timeoutMs) {
                if (client.send(SyncPaths.REQUEST_SYNC) == 0) return@withTimeoutOrNull false
                references.state.first { (it.list?.publishedAtMs ?: -1L) > before }
                true
            } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Sync request failed", e)
            false
        }
    }

    companion object {
        const val SYNC_TIMEOUT_MS = 15_000L
    }
}
