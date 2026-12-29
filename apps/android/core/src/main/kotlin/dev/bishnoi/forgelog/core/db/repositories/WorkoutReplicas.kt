package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.LoggedSetValueUpdate
import dev.bishnoi.forgelog.core.db.Opt
import dev.bishnoi.forgelog.core.db.PersonalRecordState
import dev.bishnoi.forgelog.core.db.nowMs
import dev.bishnoi.forgelog.core.db.recordEventsFromJson
import dev.bishnoi.forgelog.core.db.recordEventsToJson
import dev.bishnoi.forgelog.core.db.setTypeOf
import dev.bishnoi.forgelog.core.domain.ExerciseOccurrence
import dev.bishnoi.forgelog.core.domain.RecordSet
import dev.bishnoi.forgelog.core.domain.compareCanonicalStrings
import dev.bishnoi.forgelog.core.domain.computeRecordState
import dev.bishnoi.forgelog.core.domain.materializeActiveWorkout
import dev.bishnoi.forgelog.core.domain.requireExerciseType
import dev.bishnoi.forgelog.core.model.ActiveLoggedSet
import dev.bishnoi.forgelog.core.model.ActiveWorkoutBody
import dev.bishnoi.forgelog.core.model.ActiveWorkoutExercise
import dev.bishnoi.forgelog.core.model.AuthoredWorkoutReplica
import dev.bishnoi.forgelog.core.model.EntryVersion
import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.LoggedSetFields
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.RecordScope
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.SourceRef
import dev.bishnoi.forgelog.core.model.VersionedValue
import dev.bishnoi.forgelog.core.model.Workout
import dev.bishnoi.forgelog.core.model.WorkoutBody
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.model.WorkoutExercise
import dev.bishnoi.forgelog.core.model.WorkoutExerciseBody
import dev.bishnoi.forgelog.core.model.WorkoutExerciseDetail
import dev.bishnoi.forgelog.core.model.WorkoutExerciseFields
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutReceipt
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.model.WorkoutReplicaState
import dev.bishnoi.forgelog.core.model.WorkoutSyncJson
import dev.bishnoi.forgelog.core.model.WorkoutWriter
import dev.bishnoi.forgelog.core.util.toIsoString
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

data class RecordOverlayResult(
    val improvedRecords: List<PersonalRecord>,
    val recordEvents: List<PersonalRecordEvent>,
)

object WorkoutReplicas {
    private val PHONE_WRITER = WorkoutWriter.PHONE
    private val EMPTY_MAILBOX = WorkoutMailbox(protocolVersion = 1, candidate = null, watchReceipt = null)
    private val alertedSerializer = MapSerializer(String.serializer(), ListSerializer(String.serializer()))

    private fun version(changedAtMs: Long) = EntryVersion(changedAtMs, PHONE_WRITER)

    private fun parseRow(writer: String, replicaJson: String): AuthoredWorkoutReplica = AuthoredWorkoutReplica(
        writer = WorkoutWriter.entries.firstOrNull { it.wireName == writer }
            ?: throw IllegalStateException("Unknown writer: $writer"),
        replica = WorkoutSyncJson.decodeFromString(WorkoutReplica.serializer(), replicaJson),
    )

    private suspend fun loadReplicaRow(db: DatabaseExecutor, workoutId: String): AuthoredWorkoutReplica? =
        db.first("SELECT writer, replica_json FROM workout_replica_state WHERE workout_id = ?", workoutId) {
            parseRow(it.text(0), it.text(1))
        }

    private suspend fun loadCurrentGeneration(db: DatabaseExecutor): AuthoredWorkoutReplica? = db.first(
        """SELECT writer, replica_json FROM workout_replica_state
            ORDER BY started_at_ms DESC, workout_id DESC
            LIMIT 1""",
    ) { parseRow(it.text(0), it.text(1)) }

    suspend fun listAuthoredWorkoutReplicas(db: DatabaseExecutor): List<AuthoredWorkoutReplica> = db.all(
        "SELECT writer, replica_json FROM workout_replica_state ORDER BY started_at_ms, workout_id",
    ) { parseRow(it.text(0), it.text(1)) }

    suspend fun saveAuthoredWorkoutReplica(db: DatabaseExecutor, authored: AuthoredWorkoutReplica) {
        val replica = authored.replica
        val state = replica.state
        db.run(
            """INSERT INTO workout_replica_state
                 (workout_id, started_at_ms, state_kind, ended_at_ms,
                  changed_at_ms, writer, replica_json)
               VALUES
                 (?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(workout_id) DO UPDATE SET
                 started_at_ms = excluded.started_at_ms,
                 state_kind = excluded.state_kind,
                 ended_at_ms = excluded.ended_at_ms,
                 changed_at_ms = excluded.changed_at_ms,
                 writer = excluded.writer,
                 replica_json = excluded.replica_json""",
            replica.workoutId,
            replica.startedAtMs,
            when (state) {
                is WorkoutReplicaState.Active -> "active"
                is WorkoutReplicaState.Finished -> "finished"
                WorkoutReplicaState.Discarded -> "discarded"
            },
            (state as? WorkoutReplicaState.Finished)?.endedAtMs,
            replica.changedAtMs,
            authored.writer.wireName,
            WorkoutSyncJson.encodeToString(WorkoutReplica.serializer(), replica),
        )
    }

    suspend fun getDesiredPhoneMailbox(db: DatabaseExecutor): WorkoutMailbox {
        val json = db.first("SELECT desired_mailbox_json FROM workout_mailbox_state WHERE id = 0") { it.text(0) }
        return if (json != null) WorkoutSyncJson.decodeFromString(WorkoutMailbox.serializer(), json) else EMPTY_MAILBOX
    }

    suspend fun setPhoneTransportIntent(db: DatabaseExecutor, replica: WorkoutReplica?) {
        val receiptJson = db.first("SELECT pending_watch_receipt_json FROM workout_mailbox_state WHERE id = 0") {
            it.textOrNull(0)
        }
        val watchReceipt = if (!receiptJson.isNullOrEmpty()) {
            WorkoutSyncJson.decodeFromString(WorkoutReceipt.serializer(), receiptJson)
        } else {
            null
        }
        val mailbox = WorkoutMailbox(protocolVersion = 1, candidate = replica, watchReceipt = watchReceipt)
        db.run(
            """UPDATE workout_mailbox_state SET
                 outbound_workout_id = ?,
                 outbound_changed_at_ms = ?,
                 desired_mailbox_json = ?
               WHERE id = 0""",
            replica?.workoutId,
            replica?.changedAtMs,
            WorkoutSyncJson.encodeToString(WorkoutMailbox.serializer(), mailbox),
        )
    }

    private suspend fun persistLocalCandidate(db: DatabaseExecutor, replica: WorkoutReplica) {
        saveAuthoredWorkoutReplica(db, AuthoredWorkoutReplica(PHONE_WRITER, replica))
        setPhoneTransportIntent(db, replica)
    }

    private fun activeWorkoutRow(replica: WorkoutReplica, body: WorkoutBody): Workout = Workout(
        id = replica.workoutId,
        routineId = body.routineId,
        name = body.name,
        startedAt = toIsoString(replica.startedAtMs),
        endedAt = null,
        notes = body.notes,
        bodyweightKg = body.bodyweightKg,
        routineStructureVersion = body.routineStructureVersion?.toInt(),
    )

    private fun placeholderExercise(exerciseId: String, snapshotName: String, exerciseType: String): Exercise = Exercise(
        id = exerciseId,
        name = snapshotName,
        muscleGroup = "other",
        equipment = "",
        exerciseType = requireExerciseType(exerciseType).wire,
        isCustom = false,
        instructions = emptyList(),
        images = emptyList(),
        secondaryMuscles = emptyList(),
        createdAt = toIsoString(0),
    )

    private suspend fun materializeDetail(
        db: DatabaseExecutor,
        replica: WorkoutReplica,
        active: ActiveWorkoutBody,
    ): WorkoutDetail {
        val body = materializeActiveWorkout(active)
        val catalog = Exercises.getExercisesById(db, body.exercises.map { it.exerciseId })
        val exercises = ArrayList<WorkoutExerciseDetail>(body.exercises.size)
        for ((exercisePosition, exercise) in body.exercises.withIndex()) {
            val sets = exercise.sets.mapIndexed { setPosition, set ->
                LoggedSet(
                    id = set.id,
                    workoutExerciseId = exercise.id,
                    position = setPosition,
                    sourceRoutineSet = SourceRef.of(set.sourceRoutineSetId),
                    setType = setTypeOf(set.setType),
                    weight = set.weight,
                    reps = set.reps,
                    durationSeconds = set.durationSeconds,
                    distanceMeters = set.distanceMeters,
                    rpe = set.rpe,
                    completed = set.completed,
                    completedAt = set.completedAtMs?.let(::toIsoString),
                )
            }
            exercises.add(
                WorkoutExerciseDetail(
                    id = exercise.id,
                    workoutId = replica.workoutId,
                    exerciseId = exercise.exerciseId,
                    position = exercisePosition,
                    sourceRoutineExercise = SourceRef.of(exercise.sourceRoutineExerciseId),
                    supersetGroupId = exercise.supersetGroupId,
                    exerciseType = requireExerciseType(exercise.exerciseType).wire,
                    notes = exercise.notes,
                    exercise = catalog[exercise.exerciseId]
                        ?: placeholderExercise(exercise.exerciseId, exercise.exerciseName, exercise.exerciseType),
                    sets = sets,
                ),
            )
        }
        val row = activeWorkoutRow(replica, body)
        return WorkoutDetail(
            id = row.id,
            routineId = row.routineId,
            name = row.name,
            startedAt = row.startedAt,
            endedAt = row.endedAt,
            notes = row.notes,
            bodyweightKg = row.bodyweightKg,
            routineStructureVersion = row.routineStructureVersion,
            exercises = exercises,
        )
    }

    suspend fun getActiveWorkoutFromReplica(db: DatabaseExecutor): Workout? {
        val current = loadCurrentGeneration(db) ?: return null
        val state = current.replica.state as? WorkoutReplicaState.Active ?: return null
        return activeWorkoutRow(current.replica, materializeActiveWorkout(state.workout))
    }

    suspend fun getWorkoutDetailFromReplica(db: DatabaseExecutor, workoutId: String): WorkoutDetail? {
        val stored = loadReplicaRow(db, workoutId) ?: return Workouts.getWorkoutDetail(db, workoutId)
        return when (val state = stored.replica.state) {
            WorkoutReplicaState.Discarded -> null
            is WorkoutReplicaState.Finished -> Workouts.getWorkoutDetail(db, workoutId)
            is WorkoutReplicaState.Active -> materializeDetail(db, stored.replica, state.workout)
        }
    }

    private fun canonicalBody(body: ActiveWorkoutBody): ActiveWorkoutBody = body.copy(
        exercises = body.exercises
            .sortedWith { a, b -> compareCanonicalStrings(a.id, b.id) }
            .map { exercise ->
                exercise.copy(sets = exercise.sets.sortedWith { a, b -> compareCanonicalStrings(a.id, b.id) })
            },
    )

    private class ActiveReplica(val replica: WorkoutReplica, val body: ActiveWorkoutBody)

    private fun requireActive(stored: AuthoredWorkoutReplica?, workoutId: String? = null): ActiveReplica {
        val state = stored?.replica?.state
        if (state !is WorkoutReplicaState.Active || (workoutId != null && stored.replica.workoutId != workoutId)) {
            throw IllegalStateException("Active workout not found")
        }
        return ActiveReplica(stored.replica, state.workout)
    }

    private fun nextStamp(replica: WorkoutReplica, nowMs: Long): Long = maxOf(nowMs, replica.changedAtMs + 1)

    suspend fun startActiveWorkoutReplica(
        db: DatabaseExecutor,
        routineId: String? = null,
        name: String? = null,
        nowMs: Long? = null,
    ): Workout {
        val current = loadCurrentGeneration(db)
        val currentState = current?.replica?.state
        if (current != null && currentState is WorkoutReplicaState.Active) {
            return activeWorkoutRow(current.replica, materializeActiveWorkout(currentState.workout))
        }
        val newest = db.first("SELECT MAX(started_at_ms) AS newest FROM workout_replica_state") { it.longOrNull(0) }
        val startedAtMs = maxOf(nowMs ?: db.nowMs(), (newest ?: -1L) + 1)
        val stamp = version(startedAtMs)
        val routine = if (!routineId.isNullOrEmpty()) Routines.getRoutineDetail(db, routineId) else null
        val profile = Profiles.getProfile(db)
        val body = canonicalBody(
            ActiveWorkoutBody(
                fields = dev.bishnoi.forgelog.core.model.ActiveWorkoutFields(
                    routineId = VersionedValue(stamp, routineId),
                    routineStructureVersion = VersionedValue(stamp, if (routine != null) 1L else null),
                    name = VersionedValue(stamp, name ?: routine?.name ?: "Workout"),
                    notes = VersionedValue(stamp, null),
                    bodyweightKg = VersionedValue(stamp, profile.bodyweightKg),
                ),
                exercises = routine?.exercises?.map { routineExercise ->
                    ActiveWorkoutExercise(
                        id = db.newId(),
                        version = stamp,
                        deleted = false,
                        position = routineExercise.position,
                        value = WorkoutExerciseFields(
                            exerciseId = routineExercise.exerciseId,
                            exerciseName = routineExercise.exercise.name,
                            sourceRoutineExerciseId = routineExercise.id,
                            supersetGroupId = routineExercise.supersetGroupId,
                            exerciseType = routineExercise.exerciseType,
                            notes = routineExercise.notes,
                        ),
                        sets = routineExercise.sets
                            .map { set ->
                                ActiveLoggedSet(
                                    id = db.newId(),
                                    version = stamp,
                                    deleted = false,
                                    position = set.position,
                                    value = LoggedSetFields(
                                        sourceRoutineSetId = set.id,
                                        setType = set.setType.wire,
                                        weight = set.targetWeight,
                                        reps = set.targetReps,
                                        durationSeconds = set.targetDurationSeconds,
                                        distanceMeters = set.targetDistanceMeters,
                                        rpe = null,
                                        completed = false,
                                        completedAtMs = null,
                                    ),
                                )
                            }
                            .sortedWith { a, b -> compareCanonicalStrings(a.id, b.id) },
                    )
                } ?: emptyList(),
            ),
        )
        val replica = WorkoutReplica(
            workoutId = db.newId(),
            startedAtMs = startedAtMs,
            changedAtMs = startedAtMs,
            state = WorkoutReplicaState.Active(body),
        )
        persistLocalCandidate(db, replica)
        return activeWorkoutRow(replica, materializeActiveWorkout(body))
    }

    private suspend fun updateCurrentActive(
        db: DatabaseExecutor,
        nowMs: Long,
        workoutId: String? = null,
        transform: (ActiveWorkoutBody, EntryVersion) -> ActiveWorkoutBody,
    ): WorkoutReplica {
        val active = requireActive(loadCurrentGeneration(db), workoutId)
        val changedAtMs = nextStamp(active.replica, nowMs)
        val updated = active.replica.copy(
            changedAtMs = changedAtMs,
            state = WorkoutReplicaState.Active(canonicalBody(transform(active.body, version(changedAtMs)))),
        )
        persistLocalCandidate(db, updated)
        return updated
    }

    suspend fun addExerciseToActiveReplica(
        db: DatabaseExecutor,
        workoutId: String,
        exerciseId: String,
        nowMs: Long? = null,
    ): WorkoutExercise {
        val exercise = Exercises.getExercise(db, exerciseId) ?: throw IllegalArgumentException("Exercise not found")
        val exerciseEntryId = db.newId()
        var position = 0
        updateCurrentActive(db, nowMs ?: db.nowMs(), workoutId) { body, stamp ->
            position = (body.exercises.filter { !it.deleted }.maxOfOrNull { it.position ?: -1 }?.coerceAtLeast(-1) ?: -1) + 1
            body.copy(
                exercises = body.exercises + ActiveWorkoutExercise(
                    id = exerciseEntryId,
                    version = stamp,
                    deleted = false,
                    position = position,
                    value = WorkoutExerciseFields(
                        exerciseId = exercise.id,
                        exerciseName = exercise.name,
                        sourceRoutineExerciseId = null,
                        supersetGroupId = null,
                        exerciseType = exercise.exerciseType,
                        notes = null,
                    ),
                    sets = emptyList(),
                ),
            )
        }
        return WorkoutExercise(
            id = exerciseEntryId,
            workoutId = workoutId,
            exerciseId = exercise.id,
            position = position,
            sourceRoutineExercise = SourceRef.None,
            supersetGroupId = null,
            exerciseType = exercise.exerciseType,
            notes = null,
        )
    }

    private fun emptySetFields(setType: SetType) = LoggedSetFields(
        sourceRoutineSetId = null,
        setType = setType.wire,
        weight = null,
        reps = null,
        durationSeconds = null,
        distanceMeters = null,
        rpe = null,
        completed = false,
        completedAtMs = null,
    )

    suspend fun addSetToActiveReplica(
        db: DatabaseExecutor,
        workoutExerciseId: String,
        setType: SetType = SetType.NORMAL,
        nowMs: Long? = null,
    ): LoggedSet {
        val setId = db.newId()
        var position = 0
        updateCurrentActive(db, nowMs ?: db.nowMs()) { body, stamp ->
            var found = false
            val exercises = body.exercises.map { exercise ->
                if (exercise.id != workoutExerciseId || exercise.deleted) return@map exercise
                found = true
                position = (exercise.sets.filter { !it.deleted }.maxOfOrNull { it.position ?: -1 }?.coerceAtLeast(-1) ?: -1) + 1
                exercise.copy(
                    sets = exercise.sets + ActiveLoggedSet(
                        id = setId,
                        version = stamp,
                        deleted = false,
                        position = position,
                        value = emptySetFields(setType),
                    ),
                )
            }
            if (!found) throw IllegalArgumentException("Workout exercise not found")
            body.copy(exercises = exercises)
        }
        return LoggedSet(
            id = setId,
            workoutExerciseId = workoutExerciseId,
            position = position,
            sourceRoutineSet = SourceRef.None,
            setType = setType,
            weight = null,
            reps = null,
            durationSeconds = null,
            distanceMeters = null,
            rpe = null,
            completed = false,
            completedAt = null,
        )
    }

    private fun applyUpdate(value: LoggedSetFields, fields: LoggedSetValueUpdate): LoggedSetFields {
        var result = value
        fields.setType.let { if (it is Opt.Of) result = result.copy(setType = it.value.wire) }
        fields.weight.let { if (it is Opt.Of) result = result.copy(weight = it.value) }
        fields.reps.let { if (it is Opt.Of) result = result.copy(reps = it.value) }
        fields.durationSeconds.let { if (it is Opt.Of) result = result.copy(durationSeconds = it.value) }
        fields.distanceMeters.let { if (it is Opt.Of) result = result.copy(distanceMeters = it.value) }
        fields.rpe.let { if (it is Opt.Of) result = result.copy(rpe = it.value) }
        return result
    }

    /** Applies [change] to the live set [setId] (found anywhere in the body); throws [notFound] if absent. */
    private inline fun mapLiveSet(
        body: ActiveWorkoutBody,
        setId: String,
        notFound: String,
        requireValue: Boolean,
        change: (ActiveLoggedSet) -> ActiveLoggedSet,
    ): ActiveWorkoutBody {
        var found = false
        val exercises = body.exercises.map { exercise ->
            exercise.copy(
                sets = exercise.sets.map { set ->
                    if (set.id != setId || set.deleted || (requireValue && set.value == null)) {
                        set
                    } else {
                        found = true
                        change(set)
                    }
                },
            )
        }
        if (!found) throw IllegalArgumentException(notFound)
        return body.copy(exercises = exercises)
    }

    suspend fun updateActiveSetValues(
        db: DatabaseExecutor,
        setId: String,
        fields: LoggedSetValueUpdate,
        nowMs: Long? = null,
    ) {
        updateCurrentActive(db, nowMs ?: db.nowMs()) { body, stamp ->
            mapLiveSet(body, setId, "Set not found", requireValue = true) { set ->
                set.copy(version = stamp, value = applyUpdate(set.value!!, fields))
            }
        }
    }

    suspend fun setActiveSetCompletion(db: DatabaseExecutor, setId: String, completed: Boolean, nowMs: Long? = null) {
        updateCurrentActive(db, nowMs ?: db.nowMs()) { body, stamp ->
            mapLiveSet(body, setId, "Set not found", requireValue = true) { set ->
                set.copy(
                    version = stamp,
                    value = set.value!!.copy(
                        completed = completed,
                        completedAtMs = if (completed) stamp.changedAtMs else null,
                    ),
                )
            }
        }
    }

    suspend fun deleteActiveSet(db: DatabaseExecutor, setId: String, nowMs: Long? = null) {
        updateCurrentActive(db, nowMs ?: db.nowMs()) { body, stamp ->
            mapLiveSet(body, setId, "Set not found", requireValue = false) { set ->
                set.copy(version = stamp, deleted = true, position = null, value = null)
            }
        }
    }

    suspend fun deleteActiveExercise(db: DatabaseExecutor, workoutExerciseId: String, nowMs: Long? = null) {
        updateCurrentActive(db, nowMs ?: db.nowMs()) { body, stamp ->
            var found = false
            val exercises = body.exercises.map { exercise ->
                if (exercise.id != workoutExerciseId || exercise.deleted) return@map exercise
                found = true
                exercise.copy(version = stamp, deleted = true, position = null, value = null)
            }
            if (!found) throw IllegalArgumentException("Workout exercise not found")
            body.copy(exercises = exercises)
        }
    }

    suspend fun moveActiveExercise(db: DatabaseExecutor, workoutExerciseId: String, delta: Int, nowMs: Long? = null) {
        updateCurrentActive(db, nowMs ?: db.nowMs()) { body, stamp ->
            val live = body.exercises
                .filter { !it.deleted }
                .sortedWith { a, b ->
                    val byPosition = (a.position ?: 0).compareTo(b.position ?: 0)
                    if (byPosition != 0) byPosition else compareCanonicalStrings(a.id, b.id)
                }
            val currentIndex = live.indexOfFirst { it.id == workoutExerciseId }
            val targetIndex = currentIndex + delta
            if (currentIndex < 0) throw IllegalArgumentException("Workout exercise not found")
            if (targetIndex < 0 || targetIndex >= live.size) return@updateCurrentActive body
            val reordered = live.toMutableList()
            val current = reordered.removeAt(currentIndex)
            reordered.add(targetIndex, current)
            val positions = HashMap<String, Int>()
            for ((index, exercise) in reordered.withIndex()) positions[exercise.id] = index
            body.copy(
                exercises = body.exercises.map { exercise ->
                    val position = positions[exercise.id]
                    if (position == null || position == exercise.position) exercise else exercise.copy(version = stamp, position = position)
                },
            )
        }
    }

    suspend fun updateActiveWorkoutName(db: DatabaseExecutor, workoutId: String, name: String, nowMs: Long? = null) {
        updateCurrentActive(db, nowMs ?: db.nowMs(), workoutId) { body, stamp ->
            body.copy(fields = body.fields.copy(name = VersionedValue(stamp, name)))
        }
    }

    /**
     * Rebuilds the active workout's PR overlay from the replica against the finished-history
     * baseline. Returns the records improved by [newlyCompletedSetId] that were not alerted before.
     */
    suspend fun recomputeActiveRecordOverlay(
        db: DatabaseExecutor,
        workoutId: String,
        newlyCompletedSetId: String? = null,
    ): RecordOverlayResult {
        val stored = requireActive(loadReplicaRow(db, workoutId), workoutId)
        val body = materializeActiveWorkout(stored.body)
        val overlay = db.first(
            "SELECT alerted_types_json, record_events_json FROM active_workout_overlay WHERE workout_id = ?",
            workoutId,
        ) { it.text(0) }
        val alerted: LinkedHashMap<String, List<String>> = if (overlay != null) {
            LinkedHashMap(WorkoutSyncJson.decodeFromString(alertedSerializer, overlay))
        } else {
            LinkedHashMap()
        }
        val currentEvents = ArrayList<PersonalRecordEvent>()
        val improvedByType = LinkedHashMap<String, PersonalRecord>()
        val startedAt = toIsoString(stored.replica.startedAtMs)

        for ((position, exercise) in body.exercises.withIndex()) {
            val baseline = PersonalRecords.getRecordsForExercise(db, exercise.exerciseId).associateBy { it.recordType }
            val completedSets = exercise.sets.filter { it.completed }
            if (completedSets.isEmpty()) continue
            val state = computeRecordState(
                listOf(
                    ExerciseOccurrence(
                        id = exercise.id,
                        workoutId = workoutId,
                        exerciseId = exercise.exerciseId,
                        exerciseType = requireExerciseType(exercise.exerciseType),
                        startedAt = startedAt,
                        position = position,
                        bodyweightKg = body.bodyweightKg,
                        sets = completedSets.mapIndexed { setPosition, set ->
                            RecordSet(
                                id = set.id,
                                position = setPosition,
                                setType = setTypeOf(set.setType),
                                weight = set.weight,
                                reps = set.reps,
                                durationSeconds = set.durationSeconds,
                                distanceMeters = set.distanceMeters,
                                completedAt = toIsoString(set.completedAtMs ?: stored.replica.changedAtMs),
                            )
                        },
                    ),
                ),
            )
            for (candidate in state.currentRecords) {
                val previous = baseline[candidate.type]
                if (previous == null || candidate.value <= previous.value) continue
                currentEvents.add(
                    PersonalRecordEvent(
                        id = "active_record_event:${exercise.id}:${candidate.type.wire}",
                        exerciseId = exercise.exerciseId,
                        workoutId = workoutId,
                        workoutExerciseId = exercise.id,
                        loggedSetId = candidate.loggedSetId,
                        recordType = candidate.type,
                        scope = RecordScope.SET,
                        value = candidate.value,
                        achievedAt = candidate.achievedAt,
                        formulaVersion = candidate.formulaVersion,
                        createdAt = candidate.achievedAt,
                    ),
                )
                improvedByType["${exercise.id}:${candidate.type.wire}"] = PersonalRecord(
                    id = "active_record:${exercise.exerciseId}:${candidate.type.wire}",
                    exerciseId = exercise.exerciseId,
                    recordType = candidate.type,
                    value = candidate.value,
                    loggedSetId = candidate.loggedSetId,
                    achievedAt = candidate.achievedAt,
                )
            }
        }

        val newEvents = if (newlyCompletedSetId != null) {
            currentEvents.filter { event ->
                if (event.loggedSetId != newlyCompletedSetId) false else event.recordType.wire !in (alerted[event.workoutExerciseId] ?: emptyList())
            }
        } else {
            emptyList()
        }
        for (event in newEvents) {
            alerted[event.workoutExerciseId] = ((alerted[event.workoutExerciseId] ?: emptyList()) + event.recordType.wire).distinct()
        }
        db.run(
            """INSERT INTO active_workout_overlay
                 (workout_id, alerted_types_json, record_events_json)
               VALUES (?, ?, ?)
               ON CONFLICT(workout_id) DO UPDATE SET
                 alerted_types_json = excluded.alerted_types_json,
                 record_events_json = excluded.record_events_json""",
            workoutId,
            WorkoutSyncJson.encodeToString(alertedSerializer, alerted),
            recordEventsToJson(currentEvents),
        )
        return RecordOverlayResult(
            improvedRecords = newEvents.mapNotNull { improvedByType["${it.workoutExerciseId}:${it.recordType.wire}"] },
            recordEvents = newEvents,
        )
    }

    suspend fun getActiveWorkoutRecordEvents(db: DatabaseExecutor, workoutId: String): List<PersonalRecordEvent> {
        val json = db.first("SELECT record_events_json FROM active_workout_overlay WHERE workout_id = ?", workoutId) {
            it.text(0)
        }
        return if (json != null) recordEventsFromJson(json) else emptyList()
    }

    suspend fun writeFinishedWorkoutTreeInDb(
        db: DatabaseExecutor,
        workoutId: String,
        startedAtMs: Long,
        body: WorkoutBody,
        endedAtMs: Long,
    ) {
        val localState = CompletedWorkoutHistory.getCompletedWorkoutLocalState(db, workoutId)
        if (localState?.deleted == true) return
        val routineId = if (!body.routineId.isNullOrEmpty()) {
            db.first("SELECT id FROM routines WHERE id = ?", body.routineId) { it.text(0) }
        } else {
            null
        }
        val oldExerciseIds = db.all("SELECT exercise_id FROM workout_exercises WHERE workout_id = ?", workoutId) { it.text(0) }
        db.run(
            """UPDATE personal_records SET logged_set_id = NULL
                WHERE logged_set_id IN (
                  SELECT ls.id FROM logged_sets ls
                  JOIN workout_exercises we ON we.id = ls.workout_exercise_id
                  WHERE we.workout_id = ?
                )""",
            workoutId,
        )
        db.run(
            """INSERT INTO workouts
                 (id, routine_id, name, started_at, ended_at, notes, bodyweight_kg, routine_structure_version)
               VALUES
                 (?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(id) DO UPDATE SET
                 routine_id = excluded.routine_id,
                 name = excluded.name,
                 started_at = excluded.started_at,
                 ended_at = excluded.ended_at,
                 notes = excluded.notes,
                 bodyweight_kg = excluded.bodyweight_kg,
                 routine_structure_version = excluded.routine_structure_version""",
            workoutId,
            routineId,
            localState?.nameOverride ?: body.name,
            toIsoString(startedAtMs),
            toIsoString(endedAtMs),
            body.notes,
            body.bodyweightKg,
            body.routineStructureVersion,
        )
        db.run("DELETE FROM workout_exercises WHERE workout_id = ?", workoutId)
        for ((exercisePosition, exercise) in body.exercises.withIndex()) {
            ensureFinishedExerciseReference(db, exercise)
            db.run(
                """INSERT INTO workout_exercises
                     (id, workout_id, exercise_id, position, source_routine_exercise_id,
                      superset_group_id, exercise_type, notes)
                   VALUES
                     (?, ?, ?, ?, ?, ?, ?, ?)""",
                exercise.id,
                workoutId,
                exercise.exerciseId,
                exercisePosition,
                exercise.sourceRoutineExerciseId,
                exercise.supersetGroupId,
                requireExerciseType(exercise.exerciseType).wire,
                exercise.notes,
            )
            for ((setPosition, set) in exercise.sets.withIndex()) {
                db.run(
                    """INSERT INTO logged_sets
                         (id, workout_exercise_id, position, source_routine_set_id, set_type,
                          weight, reps, duration_seconds, distance_meters, rpe, completed, completed_at)
                       VALUES
                         (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    set.id,
                    exercise.id,
                    setPosition,
                    set.sourceRoutineSetId,
                    set.setType,
                    set.weight,
                    set.reps,
                    set.durationSeconds,
                    set.distanceMeters,
                    set.rpe,
                    if (set.completed) 1 else 0,
                    set.completedAtMs?.let(::toIsoString),
                )
            }
        }
        val touched = LinkedHashSet<String>()
        touched.addAll(oldExerciseIds)
        touched.addAll(body.exercises.map { it.exerciseId })
        for (exerciseId in touched) PersonalRecordState.replaceRecordStateForExerciseInDb(db, exerciseId)
    }

    private suspend fun ensureFinishedExerciseReference(db: DatabaseExecutor, exercise: WorkoutExerciseBody) {
        db.run(
            """INSERT INTO exercises
                 (id, name, muscle_group, equipment, exercise_type, is_custom,
                  instructions, images, secondary_muscles, is_history_placeholder)
               VALUES
                 (?, ?, 'other', '', ?, 0, '[]', '[]', '[]', 1)
               ON CONFLICT(id) DO NOTHING""",
            exercise.exerciseId,
            exercise.exerciseName,
            requireExerciseType(exercise.exerciseType).wire,
        )
    }

    suspend fun finishActiveWorkout(db: DatabaseExecutor, workoutId: String, nowMs: Long? = null): WorkoutReplica {
        val active = requireActive(loadCurrentGeneration(db), workoutId)
        val changedAtMs = nextStamp(active.replica, nowMs ?: db.nowMs())
        val body = materializeActiveWorkout(active.body)
        val finished = WorkoutReplica(
            workoutId = active.replica.workoutId,
            startedAtMs = active.replica.startedAtMs,
            changedAtMs = changedAtMs,
            state = WorkoutReplicaState.Finished(endedAtMs = changedAtMs, workout = body),
        )
        writeFinishedWorkoutTreeInDb(db, finished.workoutId, finished.startedAtMs, body, changedAtMs)
        persistLocalCandidate(db, finished)
        db.run("DELETE FROM active_workout_overlay WHERE workout_id = ?", workoutId)
        return finished
    }

    suspend fun discardActiveWorkout(db: DatabaseExecutor, workoutId: String, nowMs: Long? = null): WorkoutReplica {
        val active = requireActive(loadCurrentGeneration(db), workoutId)
        val changedAtMs = nextStamp(active.replica, nowMs ?: db.nowMs())
        val discarded = WorkoutReplica(
            workoutId = active.replica.workoutId,
            startedAtMs = active.replica.startedAtMs,
            changedAtMs = changedAtMs,
            state = WorkoutReplicaState.Discarded,
        )
        persistLocalCandidate(db, discarded)
        db.run("DELETE FROM active_workout_overlay WHERE workout_id = ?", workoutId)
        return discarded
    }
}
