package dev.bishnoi.forgelog.core.sync

import dev.bishnoi.forgelog.core.domain.canonicalWorkoutContentEqual
import dev.bishnoi.forgelog.core.domain.compareCanonicalStrings
import dev.bishnoi.forgelog.core.model.ActiveLoggedSet
import dev.bishnoi.forgelog.core.model.ActiveWorkoutBody
import dev.bishnoi.forgelog.core.model.ActiveWorkoutExercise
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.EntryVersion
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutReceipt
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

object WorkoutMailboxValidator {
    private fun isCanonicalById(ids: List<String>): Boolean =
        ids.indices.all { index -> index == 0 || compareCanonicalStrings(ids[index - 1], ids[index]) < 0 }

    private fun versionIsWithinEnvelope(version: EntryVersion, envelopeChangedAtMs: Long): Boolean =
        version.changedAtMs <= envelopeChangedAtMs

    private fun isValidSet(set: ActiveLoggedSet, envelopeChangedAtMs: Long): Boolean {
        if (!versionIsWithinEnvelope(set.version, envelopeChangedAtMs)) return false
        if (set.deleted) return set.position == null && set.value == null
        val value = set.value
        if (set.position == null || set.position < 0 || value == null) return false
        return value.completed || value.completedAtMs == null
    }

    private fun isValidExercise(exercise: ActiveWorkoutExercise, envelopeChangedAtMs: Long): Boolean {
        if (!versionIsWithinEnvelope(exercise.version, envelopeChangedAtMs)) return false
        if (!isCanonicalById(exercise.sets.map { it.id })) return false
        if (!exercise.sets.all { isValidSet(it, envelopeChangedAtMs) }) return false
        if (exercise.deleted) return exercise.position == null && exercise.value == null
        return exercise.position != null && exercise.position >= 0 && exercise.value != null
    }

    private fun isValidActiveBody(body: ActiveWorkoutBody, envelopeChangedAtMs: Long): Boolean {
        val fields = body.fields
        val fieldVersions = listOf(
            fields.routineId.version,
            fields.routineStructureVersion.version,
            fields.name.version,
            fields.notes.version,
            fields.bodyweightKg.version,
        )
        if (!fieldVersions.all { versionIsWithinEnvelope(it, envelopeChangedAtMs) }) return false
        if (!isCanonicalById(body.exercises.map { it.id })) return false
        if (!body.exercises.all { isValidExercise(it, envelopeChangedAtMs) }) return false
        val setIds = body.exercises.flatMap { exercise -> exercise.sets.map { it.id } }
        return setIds.toSet().size == setIds.size
    }

    private fun hasValidFinishedCompletion(replica: WorkoutReplica): Boolean {
        val state = replica.state as? WorkoutReplicaState.Finished ?: return true
        return state.workout.exercises.all { exercise ->
            exercise.sets.all { it.completed || it.completedAtMs == null }
        }
    }

    private fun versionsEqual(left: EntryVersion, right: EntryVersion): Boolean =
        left.changedAtMs == right.changedAtMs && left.writer == right.writer

    private inline fun <reified T> json(value: T): JsonElement =
        WorkoutSyncJson.encodeToJsonElement(kotlinx.serialization.serializer<T>(), value)

    private fun contentEqual(left: JsonElement, right: JsonElement): Boolean = canonicalWorkoutContentEqual(left, right)

    private fun entryReusesVersion(incomingVersion: EntryVersion, knownVersion: EntryVersion?, incoming: JsonElement, known: JsonElement?): Boolean =
        known != null && knownVersion != null && versionsEqual(incomingVersion, knownVersion) && !contentEqual(incoming, known)

    private fun fieldsDoNotReuseVersion(incoming: ActiveWorkoutBody, known: ActiveWorkoutBody): Boolean {
        val incomingFields = json(incoming.fields) as JsonObject
        val knownFields = json(known.fields) as JsonObject
        val versions = listOf(
            "routine_id" to (incoming.fields.routineId.version to known.fields.routineId.version),
            "routine_structure_version" to (incoming.fields.routineStructureVersion.version to known.fields.routineStructureVersion.version),
            "name" to (incoming.fields.name.version to known.fields.name.version),
            "notes" to (incoming.fields.notes.version to known.fields.notes.version),
            "bodyweight_kg" to (incoming.fields.bodyweightKg.version to known.fields.bodyweightKg.version),
        )
        return versions.all { (key, pair) ->
            !entryReusesVersion(pair.first, pair.second, incomingFields.getValue(key), knownFields[key])
        }
    }

    private fun exerciseReusesVersion(incoming: ActiveWorkoutExercise, known: ActiveWorkoutExercise?): Boolean {
        if (known == null || !versionsEqual(incoming.version, known.version)) return false
        // Compare the entries without their sets (`{ ...entry, sets: undefined }` in TS).
        val incomingJson = JsonObject((json(incoming) as JsonObject) - "sets")
        val knownJson = JsonObject((json(known) as JsonObject) - "sets")
        return !contentEqual(incomingJson, knownJson)
    }

    private fun exerciseSetsDoNotReuseVersion(
        incoming: ActiveWorkoutExercise,
        known: ActiveWorkoutExercise?,
        knownSetParents: Map<String, String>,
    ): Boolean {
        val knownSets = known?.sets?.associateBy { it.id } ?: emptyMap()
        return incoming.sets.all { set ->
            val knownParent = knownSetParents[set.id]
            if (knownParent != null && knownParent != incoming.id) return@all false
            val knownSet = knownSets[set.id]
            !entryReusesVersion(set.version, knownSet?.version, json(set), knownSet?.let { json(it) })
        }
    }

    private fun entriesDoNotReuseVersion(incoming: ActiveWorkoutBody, known: ActiveWorkoutBody): Boolean {
        if (!fieldsDoNotReuseVersion(incoming, known)) return false

        val knownExercises = known.exercises.associateBy { it.id }
        val knownSetParents = HashMap<String, String>()
        for (exercise in known.exercises) {
            for (set in exercise.sets) knownSetParents[set.id] = exercise.id
        }
        for (exercise in incoming.exercises) {
            val knownExercise = knownExercises[exercise.id]
            if (exerciseReusesVersion(exercise, knownExercise)) return false
            if (!exerciseSetsDoNotReuseVersion(exercise, knownExercise, knownSetParents)) return false
        }
        return true
    }

    private fun isCompatibleWithKnownReplica(
        pathWriter: WorkoutWriter,
        replica: WorkoutReplica,
        known: AuthoredWorkoutReplica,
    ): Boolean {
        if (known.replica.workoutId != replica.workoutId) return true
        if (known.replica.startedAtMs != replica.startedAtMs) return false
        if (known.writer == pathWriter &&
            known.replica.changedAtMs == replica.changedAtMs &&
            !contentEqual(json(known.replica), json(replica))
        ) {
            return false
        }
        val knownState = known.replica.state
        val state = replica.state
        if (knownState !is WorkoutReplicaState.Active || state !is WorkoutReplicaState.Active) return true
        return entriesDoNotReuseVersion(state.workout, knownState.workout)
    }

    private fun isSemanticallyValidReplica(
        pathWriter: WorkoutWriter,
        replica: WorkoutReplica,
        knownState: List<AuthoredWorkoutReplica>,
    ): Boolean {
        val state = replica.state
        if (state is WorkoutReplicaState.Finished && state.endedAtMs < replica.startedAtMs) return false
        if (state is WorkoutReplicaState.Active && !isValidActiveBody(state.workout, replica.changedAtMs)) return false
        if (!hasValidFinishedCompletion(replica)) return false

        return knownState.all { isCompatibleWithKnownReplica(pathWriter, replica, it) }
    }

    /**
     * Validates a raw mailbox: outer shape and version, the candidate against the contract schema
     * and the semantic rules, and compatibility with the replicas already [knownState]. An invalid
     * candidate degrades to a receipt-only mailbox when a valid receipt came with it; returns null
     * when nothing usable remains.
     */
    fun validateWorkoutMailbox(
        pathWriter: WorkoutWriter,
        value: JsonElement?,
        knownState: List<AuthoredWorkoutReplica>,
    ): WorkoutMailbox? {
        if (!isOuterMailbox(value)) return null
        val outer = value as JsonObject
        val rawCandidate = outer.getValue("candidate")
        val rawReceipt = outer.getValue("watch_receipt")
        if (pathWriter == WorkoutWriter.WATCH && rawReceipt !is JsonNull) return null
        val receipt = ContractShapes.parseWorkoutReceipt(rawReceipt)
        if (rawCandidate is JsonNull) {
            return WorkoutMailbox(protocolVersion = 1, candidate = null, watchReceipt = receipt)
        }
        val candidate = ContractShapes.parseWorkoutReplica(rawCandidate)
        if (candidate == null) {
            return if (receipt != null) WorkoutMailbox(1, null, receipt) else null
        }
        if (!isSemanticallyValidReplica(pathWriter, candidate, knownState)) {
            return if (receipt != null) WorkoutMailbox(1, null, receipt) else null
        }
        return WorkoutMailbox(protocolVersion = 1, candidate = candidate, watchReceipt = receipt)
    }

    private fun isOuterMailbox(value: JsonElement?): Boolean {
        if (value !is JsonObject) return false
        val keys = value.keys.sortedWith { a, b -> compareCanonicalStrings(a, b) }
        if (keys != listOf("candidate", "protocol_version", "watch_receipt")) return false
        val version = value.getValue("protocol_version")
        return version is kotlinx.serialization.json.JsonPrimitive &&
            !version.isString &&
            version.content.toDoubleOrNull() == 1.0
    }

    fun receiptMatchesPendingFinish(receipt: WorkoutReceipt, pending: WorkoutReplica): Boolean =
        pending.state is WorkoutReplicaState.Finished &&
            receipt.workoutId == pending.workoutId &&
            receipt.watchStartedAtMs == pending.startedAtMs &&
            receipt.watchChangedAtMs == pending.changedAtMs
}
