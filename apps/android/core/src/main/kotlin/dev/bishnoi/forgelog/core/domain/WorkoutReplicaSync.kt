package dev.bishnoi.forgelog.core.domain

import dev.bishnoi.forgelog.core.model.ActiveLoggedSet
import dev.bishnoi.forgelog.core.model.ActiveWorkoutBody
import dev.bishnoi.forgelog.core.model.ActiveWorkoutExercise
import dev.bishnoi.forgelog.core.model.ActiveWorkoutFields
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.EntryVersion
import dev.bishnoi.forgelog.core.model.LoggedSetBody
import dev.bishnoi.forgelog.core.model.VersionedValue
import dev.bishnoi.forgelog.core.model.WorkoutBody
import dev.bishnoi.forgelog.core.model.WorkoutExerciseBody
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import dev.bishnoi.forgelog.core.util.compareCodeUnits
import dev.bishnoi.forgelog.core.util.jsNumberToString
import dev.bishnoi.forgelog.core.util.jsToNumber
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/** JS `Number.MAX_SAFE_INTEGER`, used as the sort key for entries without a position. */
private const val MAX_SAFE_INTEGER = 9007199254740991L

/** Canonical UTF-16 code-unit order, matching Kotlin String.compareTo. */
fun compareCanonicalStrings(left: String, right: String): Int = compareCodeUnits(left, right)

/** Sign-only result: negative, zero or positive (the TS version returned the raw difference). */
fun compareEntryVersions(left: EntryVersion, right: EntryVersion): Int {
    if (left.changedAtMs != right.changedAtMs) return left.changedAtMs.compareTo(right.changedAtMs)
    return compareCanonicalStrings(left.writer.wireName, right.writer.wireName)
}

private fun <T> greaterVersioned(left: VersionedValue<T>, right: VersionedValue<T>): VersionedValue<T> =
    if (compareEntryVersions(left.version, right.version) >= 0) left else right

private fun <T> mergeById(
    left: List<T>,
    right: List<T>,
    idOf: (T) -> String,
    merge: (T, T) -> T,
): List<T> {
    val entries = LinkedHashMap<String, T>()
    for (entry in left) entries[idOf(entry)] = entry
    for (entry in right) {
        val existing = entries[idOf(entry)]
        entries[idOf(entry)] = if (existing != null) merge(existing, entry) else entry
    }
    return entries.values.sortedWith { a, b -> compareCanonicalStrings(idOf(a), idOf(b)) }
}

private fun joinSets(left: List<ActiveLoggedSet>, right: List<ActiveLoggedSet>): List<ActiveLoggedSet> =
    mergeById(left, right, { it.id }) { a, b -> if (compareEntryVersions(a.version, b.version) >= 0) a else b }

private fun joinExercises(
    left: List<ActiveWorkoutExercise>,
    right: List<ActiveWorkoutExercise>,
): List<ActiveWorkoutExercise> = mergeById(left, right, { it.id }) { a, b ->
    val winner = if (compareEntryVersions(a.version, b.version) >= 0) a else b
    winner.copy(sets = joinSets(a.sets, b.sets))
}

fun joinActiveWorkoutBodies(left: ActiveWorkoutBody, right: ActiveWorkoutBody): ActiveWorkoutBody =
    ActiveWorkoutBody(
        fields = ActiveWorkoutFields(
            routineId = greaterVersioned(left.fields.routineId, right.fields.routineId),
            routineStructureVersion = greaterVersioned(
                left.fields.routineStructureVersion,
                right.fields.routineStructureVersion,
            ),
            name = greaterVersioned(left.fields.name, right.fields.name),
            notes = greaterVersioned(left.fields.notes, right.fields.notes),
            bodyweightKg = greaterVersioned(left.fields.bodyweightKg, right.fields.bodyweightKg),
        ),
        exercises = joinExercises(left.exercises, right.exercises),
    )

private fun byDisplayPosition(
    positionA: Int?,
    idA: String,
    positionB: Int?,
    idB: String,
): Int {
    val difference = (positionA?.toLong() ?: MAX_SAFE_INTEGER) - (positionB?.toLong() ?: MAX_SAFE_INTEGER)
    if (difference != 0L) return difference.compareTo(0L)
    return compareCanonicalStrings(idA, idB)
}

fun materializeActiveWorkout(body: ActiveWorkoutBody): WorkoutBody = WorkoutBody(
    routineId = body.fields.routineId.value,
    routineStructureVersion = body.fields.routineStructureVersion.value,
    name = body.fields.name.value,
    notes = body.fields.notes.value,
    bodyweightKg = body.fields.bodyweightKg.value,
    exercises = body.exercises
        .filter { !it.deleted && it.position != null && it.value != null }
        .sortedWith { a, b -> byDisplayPosition(a.position, a.id, b.position, b.id) }
        .map { exercise ->
            val value = exercise.value!!
            WorkoutExerciseBody(
                id = exercise.id,
                exerciseId = value.exerciseId,
                exerciseName = value.exerciseName,
                sourceRoutineExerciseId = value.sourceRoutineExerciseId,
                supersetGroupId = value.supersetGroupId,
                exerciseType = value.exerciseType,
                notes = value.notes,
                sets = exercise.sets
                    .filter { !it.deleted && it.position != null && it.value != null }
                    .sortedWith { a, b -> byDisplayPosition(a.position, a.id, b.position, b.id) }
                    .map { set ->
                        val setValue = set.value!!
                        LoggedSetBody(
                            id = set.id,
                            sourceRoutineSetId = setValue.sourceRoutineSetId,
                            setType = setValue.setType,
                            weight = setValue.weight,
                            reps = setValue.reps,
                            durationSeconds = setValue.durationSeconds,
                            distanceMeters = setValue.distanceMeters,
                            rpe = setValue.rpe,
                            completed = setValue.completed,
                            completedAtMs = setValue.completedAtMs,
                        )
                    },
            )
        },
)

private fun lifecycleRank(replica: WorkoutReplica): Int = when (replica.state) {
    is WorkoutReplicaState.Active -> 0
    WorkoutReplicaState.Discarded -> 1
    is WorkoutReplicaState.Finished -> 2
}

private fun compareEnvelopes(left: AuthoredWorkoutReplica, right: AuthoredWorkoutReplica): Int {
    if (left.replica.changedAtMs != right.replica.changedAtMs) {
        return left.replica.changedAtMs.compareTo(right.replica.changedAtMs)
    }
    return compareCanonicalStrings(left.writer.wireName, right.writer.wireName)
}

/**
 * Structural content equality independent of object key order, equal to comparing
 * `JSON.stringify` of the key-sorted trees. Numbers are compared as JS doubles, so
 * `80` and `80.0` are equal (as they are after a JSON.parse round trip in TS).
 */
fun canonicalWorkoutContentEqual(left: JsonElement, right: JsonElement): Boolean =
    canonicalizeJson(left) == canonicalizeJson(right)

/** Typed variant: compares the JSON the two values serialize to. */
fun <T> canonicalWorkoutContentEqual(serializer: KSerializer<T>, left: T, right: T): Boolean =
    canonicalWorkoutContentEqual(
        WorkoutSyncJson.encodeToJsonElement(serializer, left),
        WorkoutSyncJson.encodeToJsonElement(serializer, right),
    )

@OptIn(ExperimentalSerializationApi::class)
private fun canonicalizeJson(value: JsonElement): JsonElement = when (value) {
    is JsonArray -> JsonArray(value.map(::canonicalizeJson))
    is JsonObject -> JsonObject(
        value.entries
            .sortedWith { a, b -> compareCanonicalStrings(a.key, b.key) }
            .associate { it.key to canonicalizeJson(it.value) },
    )
    is JsonNull -> value
    is JsonPrimitive ->
        if (value.isString || value.content == "true" || value.content == "false") {
            value
        } else {
            // JSON.parse gives a double, JSON.stringify prints it with JS number formatting.
            JsonUnquotedLiteral(jsNumberToString(jsToNumber(value.content)))
        }
}

fun activeBodyDominates(left: ActiveWorkoutBody, right: ActiveWorkoutBody): Boolean =
    canonicalWorkoutContentEqual(ActiveWorkoutBody.serializer(), joinActiveWorkoutBodies(left, right), left)

fun resolveSameWorkout(
    stored: AuthoredWorkoutReplica,
    incoming: AuthoredWorkoutReplica,
    localWriter: WorkoutWriter,
    joinedChangedAtMs: Long,
): AuthoredWorkoutReplica {
    require(
        stored.replica.workoutId == incoming.replica.workoutId &&
            stored.replica.startedAtMs == incoming.replica.startedAtMs,
    ) { "Cannot resolve different workout generations" }

    val storedRank = lifecycleRank(stored.replica)
    val incomingRank = lifecycleRank(incoming.replica)
    if (storedRank != incomingRank) return if (storedRank > incomingRank) stored else incoming
    val storedState = stored.replica.state
    val incomingState = incoming.replica.state
    if (storedState !is WorkoutReplicaState.Active || incomingState !is WorkoutReplicaState.Active) {
        return if (compareEnvelopes(stored, incoming) >= 0) stored else incoming
    }

    val joined = joinActiveWorkoutBodies(storedState.workout, incomingState.workout)
    val serializer = ActiveWorkoutBody.serializer()
    val equalsStored = canonicalWorkoutContentEqual(serializer, joined, storedState.workout)
    val equalsIncoming = canonicalWorkoutContentEqual(serializer, joined, incomingState.workout)
    if (equalsStored && equalsIncoming) return if (compareEnvelopes(stored, incoming) >= 0) stored else incoming
    if (equalsStored) return stored
    if (equalsIncoming) return incoming

    return AuthoredWorkoutReplica(
        writer = localWriter,
        replica = WorkoutReplica(
            workoutId = stored.replica.workoutId,
            startedAtMs = stored.replica.startedAtMs,
            changedAtMs = maxOf(
                joinedChangedAtMs,
                stored.replica.changedAtMs + 1,
                incoming.replica.changedAtMs + 1,
            ),
            state = WorkoutReplicaState.Active(joined),
        ),
    )
}

fun selectCurrentGeneration(replicas: List<AuthoredWorkoutReplica>): AuthoredWorkoutReplica? =
    replicas.fold<AuthoredWorkoutReplica, AuthoredWorkoutReplica?>(null) { selected, candidate ->
        if (selected == null) return@fold candidate
        val startComparison = candidate.replica.startedAtMs.compareTo(selected.replica.startedAtMs)
        if (startComparison != 0) {
            if (startComparison > 0) candidate else selected
        } else if (compareCanonicalStrings(candidate.replica.workoutId, selected.replica.workoutId) > 0) {
            candidate
        } else {
            selected
        }
    }

/** TS `{ pending_finished, transport_intent }`. */
data class OutboundState(
    val pendingFinished: List<WorkoutReplica>,
    val transportIntent: WorkoutReplica?,
)

fun selectOutboundCandidate(writer: WorkoutWriter, state: OutboundState): WorkoutReplica? =
    if (writer == WorkoutWriter.WATCH && state.pendingFinished.isNotEmpty()) {
        state.pendingFinished[0]
    } else {
        state.transportIntent
    }
