package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.nowMs
import dev.bishnoi.forgelog.core.domain.activeBodyDominates
import dev.bishnoi.forgelog.core.domain.canonicalWorkoutContentEqual
import dev.bishnoi.forgelog.core.domain.compareCanonicalStrings
import dev.bishnoi.forgelog.core.domain.resolveSameWorkout
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutReceipt
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import dev.bishnoi.forgelog.core.sync.WorkoutMailboxValidator
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.util.jsToNumber
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

object WorkoutReconciliation {
    private fun exactWatchReceipt(replica: WorkoutReplica) = WorkoutReceipt(
        workoutId = replica.workoutId,
        watchStartedAtMs = replica.startedAtMs,
        watchChangedAtMs = replica.changedAtMs,
    )

    private fun receiptMatchesCandidate(receipt: WorkoutReceipt, candidate: WorkoutReplica?): Boolean =
        candidate != null &&
            candidate.state is WorkoutReplicaState.Finished &&
            receipt.workoutId == candidate.workoutId &&
            receipt.watchStartedAtMs == candidate.startedAtMs &&
            receipt.watchChangedAtMs == candidate.changedAtMs

    private fun generationIsAtLeast(candidate: WorkoutReplica, current: WorkoutReplica): Boolean {
        if (candidate.startedAtMs != current.startedAtMs) return candidate.startedAtMs > current.startedAtMs
        return compareCanonicalStrings(candidate.workoutId, current.workoutId) >= 0
    }

    private suspend fun loadPendingReceipt(db: DatabaseExecutor): WorkoutReceipt? {
        val json = db.first("SELECT pending_watch_receipt_json FROM workout_mailbox_state WHERE id = 0") {
            it.textOrNull(0)
        }
        return if (!json.isNullOrEmpty()) WorkoutSyncJson.decodeFromString(WorkoutReceipt.serializer(), json) else null
    }

    private suspend fun storePendingReceipt(db: DatabaseExecutor, receipt: WorkoutReceipt?) {
        db.run(
            "UPDATE workout_mailbox_state SET pending_watch_receipt_json = ? WHERE id = 0",
            receipt?.let { WorkoutSyncJson.encodeToString(WorkoutReceipt.serializer(), it) },
        )
    }

    private fun isRawExplicitlyEmpty(mailbox: JsonElement?): Boolean =
        mailbox is JsonObject && mailbox["candidate"] is JsonNull

    private fun discardStaleReceipt(receipt: WorkoutReceipt?, mailbox: WorkoutMailbox, rawMailbox: JsonElement?): WorkoutReceipt? {
        if (receipt == null || (mailbox.candidate == null && !isRawExplicitlyEmpty(rawMailbox))) return receipt
        return if (receiptMatchesCandidate(receipt, mailbox.candidate)) receipt else null
    }

    private fun contentEqual(left: AuthoredWorkoutReplica, right: AuthoredWorkoutReplica): Boolean =
        canonicalWorkoutContentEqual(
            WorkoutSyncJson.encodeToJsonElement(AuthoredWorkoutReplica.serializer(), left),
            WorkoutSyncJson.encodeToJsonElement(AuthoredWorkoutReplica.serializer(), right),
        )

    private fun shouldSendResolvedReplica(
        existing: AuthoredWorkoutReplica?,
        resolved: AuthoredWorkoutReplica,
        incomingReplica: WorkoutReplica,
        transportIntent: WorkoutReplica?,
    ): Boolean =
        resolved.writer == WorkoutWriter.PHONE &&
            existing != null &&
            !contentEqual(resolved, existing) &&
            (
                transportIntent == null ||
                    transportIntent.workoutId == incomingReplica.workoutId ||
                    generationIsAtLeast(resolved.replica, transportIntent)
                )

    private fun incomingActiveDominatesIntent(incomingReplica: WorkoutReplica, transportIntent: WorkoutReplica?): Boolean {
        val incomingState = incomingReplica.state
        if (incomingState !is WorkoutReplicaState.Active || transportIntent == null) return false
        val intentState = transportIntent.state
        return transportIntent.workoutId == incomingReplica.workoutId &&
            intentState is WorkoutReplicaState.Active &&
            activeBodyDominates(incomingState.workout, intentState.workout)
    }

    private fun nextTransportIntent(
        existing: AuthoredWorkoutReplica?,
        resolved: AuthoredWorkoutReplica,
        incomingReplica: WorkoutReplica,
        transportIntent: WorkoutReplica?,
    ): WorkoutReplica? {
        if (resolved.writer == WorkoutWriter.WATCH && transportIntent?.workoutId == incomingReplica.workoutId) return null
        if (shouldSendResolvedReplica(existing, resolved, incomingReplica, transportIntent)) return resolved.replica
        return if (incomingActiveDominatesIntent(incomingReplica, transportIntent)) null else transportIntent
    }

    private suspend fun persistResolvedCandidate(
        db: DatabaseExecutor,
        existing: AuthoredWorkoutReplica?,
        resolved: AuthoredWorkoutReplica,
    ) {
        if (existing != null && contentEqual(existing, resolved)) return

        WorkoutReplicas.saveAuthoredWorkoutReplica(db, resolved)
        val state = resolved.replica.state
        if (state is WorkoutReplicaState.Active) {
            // The watch may have completed or changed a record set; the PR badges come from here.
            WorkoutReplicas.recomputeActiveRecordOverlay(db, resolved.replica.workoutId)
        } else {
            db.run("DELETE FROM active_workout_overlay WHERE workout_id = ?", resolved.replica.workoutId)
        }
        if (state is WorkoutReplicaState.Finished) {
            WorkoutReplicas.writeFinishedWorkoutTreeInDb(
                db,
                resolved.replica.workoutId,
                resolved.replica.startedAtMs,
                state.workout,
                state.endedAtMs,
            )
        }
    }

    private class Reconciled(val transportIntent: WorkoutReplica?, val receipt: WorkoutReceipt?)

    private suspend fun reconcileCandidate(
        db: DatabaseExecutor,
        known: List<AuthoredWorkoutReplica>,
        incomingReplica: WorkoutReplica,
        transportIntent: WorkoutReplica?,
        receipt: WorkoutReceipt?,
        nowMs: Long,
    ): Reconciled {
        val incoming = AuthoredWorkoutReplica(WorkoutWriter.WATCH, incomingReplica)
        val existing = known.firstOrNull { it.replica.workoutId == incomingReplica.workoutId }
        val resolved = if (existing != null) resolveSameWorkout(existing, incoming, WorkoutWriter.PHONE, nowMs) else incoming
        persistResolvedCandidate(db, existing, resolved)

        val nextReceipt = if (incomingReplica.state is WorkoutReplicaState.Finished &&
            resolved.replica.state is WorkoutReplicaState.Finished
        ) {
            exactWatchReceipt(incomingReplica)
        } else {
            receipt
        }
        return Reconciled(
            receipt = nextReceipt,
            transportIntent = nextTransportIntent(existing, resolved, incomingReplica, transportIntent),
        )
    }

    private class FinishedCandidateIdentity(val workoutId: String, val startedAtMs: Long, val changedAtMs: Long)

    private fun JsonElement?.nonNegativeIntegerOrNull(): Long? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        val value = primitive.content.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value != Math.floor(value) || value < 0) return null
        return value.toLong()
    }

    // Enough of a finished watch candidate to acknowledge it, even when the rest is unusable.
    private fun finishedCandidateIdentity(rawMailbox: JsonElement?): FinishedCandidateIdentity? {
        if (rawMailbox !is JsonObject) return null
        val version = rawMailbox["protocol_version"] as? JsonPrimitive
        if (version == null || version.isString || version.content.toDoubleOrNull() != 1.0) return null
        if (rawMailbox["watch_receipt"] !is JsonNull) return null
        val candidate = rawMailbox["candidate"] as? JsonObject ?: return null
        val workoutIdPrimitive = candidate["workout_id"] as? JsonPrimitive
        if (workoutIdPrimitive == null || !workoutIdPrimitive.isString || workoutIdPrimitive.content.isEmpty()) return null
        val startedAtMs = candidate["started_at_ms"].nonNegativeIntegerOrNull() ?: return null
        val changedAtMs = candidate["changed_at_ms"].nonNegativeIntegerOrNull() ?: return null
        val state = candidate["state"] as? JsonObject ?: return null
        val kind = state["kind"] as? JsonPrimitive
        if (kind == null || !kind.isString || kind.content != "finished") return null
        return FinishedCandidateIdentity(workoutIdPrimitive.content, startedAtMs, changedAtMs)
    }

    /** `JSON.stringify` of a parsed value: JS number formatting, insertion-ordered keys. */
    internal fun jsStringify(element: JsonElement): String = normalizeNumbers(element).toString()

    @OptIn(ExperimentalSerializationApi::class)
    private fun normalizeNumbers(element: JsonElement): JsonElement = when (element) {
        is JsonArray -> JsonArray(element.map(::normalizeNumbers))
        is JsonObject -> JsonObject(element.mapValues { normalizeNumbers(it.value) })
        is JsonNull -> element
        is JsonPrimitive ->
            if (element.isString || element.content == "true" || element.content == "false") {
                element
            } else {
                JsonUnquotedLiteral(jsNumberToString(jsToNumber(element.content)))
            }
    }

    private suspend fun quarantineFinishedCandidate(
        db: DatabaseExecutor,
        rawMailbox: JsonElement?,
        reason: String,
        nowMs: Long,
    ): Boolean {
        val identity = finishedCandidateIdentity(rawMailbox) ?: return false
        db.run(
            """INSERT INTO rejected_watch_workouts
                 (workout_id, started_at_ms, changed_at_ms, received_at_ms, reason, candidate_json)
               VALUES (?, ?, ?, ?, ?, ?)
               ON CONFLICT(workout_id, started_at_ms, changed_at_ms) DO NOTHING""",
            identity.workoutId,
            identity.startedAtMs,
            identity.changedAtMs,
            nowMs,
            reason,
            jsStringify((rawMailbox as JsonObject).getValue("candidate")),
        )
        storePendingReceipt(
            db,
            WorkoutReceipt(
                workoutId = identity.workoutId,
                watchStartedAtMs = identity.startedAtMs,
                watchChangedAtMs = identity.changedAtMs,
            ),
        )
        WorkoutReplicas.setPhoneTransportIntent(db, WorkoutReplicas.getDesiredPhoneMailbox(db).candidate)
        return true
    }

    /** Busy, locked, out of memory, read-only, interrupted, I/O error, disk full, cannot open. */
    private val TEMPORARY_SQLITE_CODES = setOf(5, 6, 7, 8, 9, 10, 13, 14)
    private val SQLITE_CODE = Regex("^Error code: (\\d+)")

    /**
     * androidx.sqlite reports the result code only in the message (and its exception is a different
     * class on Android than on the JVM). The low byte is the primary code.
     */
    internal fun isTemporaryStorageFailure(error: Exception): Boolean {
        val code = SQLITE_CODE.find(error.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: return false
        return (code and 0xff) in TEMPORARY_SQLITE_CODES
    }

    /**
     * Tries the finished watch workouts in `rejected_watch_workouts` again. The watch has already
     * dropped them, so this is how one comes back once an app update can read or write it. Returns
     * how many made it into history; the rest stay for next time.
     */
    suspend fun retryRejectedWatchWorkouts(db: DatabaseExecutor, nowMs: Long = db.nowMs()): Int {
        val rows = db.all(
            "SELECT rowid, candidate_json FROM rejected_watch_workouts ORDER BY started_at_ms, changed_at_ms",
        ) { it.long(0) to it.text(1) }
        return rows.count { (rowId, candidateJson) -> retryRejected(db, rowId, candidateJson, nowMs) }
    }

    private suspend fun retryRejected(db: DatabaseExecutor, rowId: Long, candidateJson: String, nowMs: Long): Boolean {
        val known = WorkoutReplicas.listAuthoredWorkoutReplicas(db)
        val rawMailbox = JsonObject(
            mapOf(
                "protocol_version" to JsonPrimitive(1),
                "candidate" to Json.parseToJsonElement(candidateJson),
                "watch_receipt" to JsonNull,
            ),
        )
        val candidate = WorkoutMailboxValidator.validateWorkoutMailbox(WorkoutWriter.WATCH, rawMailbox, known)?.candidate
            ?: return false
        db.run("SAVEPOINT retry_watch_workout")
        return try {
            val intent = WorkoutReplicas.getDesiredPhoneMailbox(db).candidate
            // The receipt went out when the workout was set aside, so only the phone's own intent changes.
            val reconciled = reconcileCandidate(db, known, candidate, intent, receipt = null, nowMs = nowMs)
            WorkoutReplicas.setPhoneTransportIntent(db, reconciled.transportIntent)
            db.run("DELETE FROM rejected_watch_workouts WHERE rowid = ?", rowId)
            db.run("RELEASE retry_watch_workout")
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            db.run("ROLLBACK TO retry_watch_workout")
            db.run("RELEASE retry_watch_workout")
            false
        }
    }

    /**
     * Reduces a mailbox written by the watch into durable state. Returns false when the mailbox is
     * unusable and cannot even be acknowledged (it is then ignored); an invalid or unwritable
     * *finished* workout is kept in `rejected_watch_workouts` and acknowledged (returns true).
     */
    suspend fun applyWatchWorkoutMailbox(
        db: DatabaseExecutor,
        rawMailbox: JsonElement?,
        nowMs: Long = db.nowMs(),
    ): Boolean {
        val known = WorkoutReplicas.listAuthoredWorkoutReplicas(db)
        val mailbox = WorkoutMailboxValidator.validateWorkoutMailbox(WorkoutWriter.WATCH, rawMailbox, known)
            ?: return quarantineFinishedCandidate(db, rawMailbox, "invalid", nowMs)

        var receipt = discardStaleReceipt(loadPendingReceipt(db), mailbox, rawMailbox)

        val desiredBefore = WorkoutReplicas.getDesiredPhoneMailbox(db)
        var transportIntent = desiredBefore.candidate
        val incomingReplica = mailbox.candidate
        if (incomingReplica != null) {
            db.run("SAVEPOINT apply_watch_candidate")
            try {
                val reconciled = reconcileCandidate(db, known, incomingReplica, transportIntent, receipt, nowMs)
                db.run("RELEASE apply_watch_candidate")
                receipt = reconciled.receipt
                transportIntent = reconciled.transportIntent
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                db.run("ROLLBACK TO apply_watch_candidate")
                db.run("RELEASE apply_watch_candidate")
                // Not the workout's fault: without a receipt the watch keeps it and sends it again.
                if (isTemporaryStorageFailure(error)) throw error
                if (quarantineFinishedCandidate(db, rawMailbox, "unwritable", nowMs)) return true
                throw error
            }
        }

        storePendingReceipt(db, receipt)
        WorkoutReplicas.setPhoneTransportIntent(db, transportIntent)
        return true
    }
}
