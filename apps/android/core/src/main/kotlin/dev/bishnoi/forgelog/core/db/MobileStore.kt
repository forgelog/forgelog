package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.db.repositories.CompletedWorkoutHistory
import dev.bishnoi.forgelog.core.db.repositories.Exercises
import dev.bishnoi.forgelog.core.db.repositories.Measurements
import dev.bishnoi.forgelog.core.db.repositories.PersonalRecords
import dev.bishnoi.forgelog.core.db.repositories.Profiles
import dev.bishnoi.forgelog.core.db.repositories.RecordOverlayResult
import dev.bishnoi.forgelog.core.db.repositories.Routines
import dev.bishnoi.forgelog.core.db.repositories.SyncSnapshot
import dev.bishnoi.forgelog.core.db.repositories.SyncSnapshots
import dev.bishnoi.forgelog.core.db.repositories.WorkoutReconciliation
import dev.bishnoi.forgelog.core.db.repositories.WorkoutReplicas
import dev.bishnoi.forgelog.core.db.repositories.Workouts
import dev.bishnoi.forgelog.core.model.Exercise
import dev.bishnoi.forgelog.core.model.LoggedSet
import dev.bishnoi.forgelog.core.model.PersonalRecord
import dev.bishnoi.forgelog.core.model.PersonalRecordEvent
import dev.bishnoi.forgelog.core.model.RecordType
import dev.bishnoi.forgelog.core.model.Routine
import dev.bishnoi.forgelog.core.model.RoutineDetail
import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.model.Workout
import dev.bishnoi.forgelog.core.model.WorkoutDetail
import dev.bishnoi.forgelog.core.model.WorkoutExercise
import dev.bishnoi.forgelog.core.model.WorkoutMailbox
import dev.bishnoi.forgelog.core.model.WorkoutReplica
import dev.bishnoi.forgelog.core.sync.SyncStore
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.JsonElement
import java.io.Closeable

/*
 * Public persistence entry point. Keep SQL and row mapping in the repositories; code outside
 * `core.db` depends on this facade instead of calling repositories directly.
 *
 * Two layers, as in the TS `mobileStore` / `runInMobileStoreTransaction` pair:
 *  - [MobileStore] (UI-safe): feature operations bound to the database; a standalone call runs on
 *    its own, operations that must be atomic open their own exclusive transaction.
 *  - [TransactionBoundStore] (application layer only): every primitive, bound to one open
 *    transaction. Obtained from [MobileStore.runInTransaction]; it cannot open another transaction.
 */

/** Runs an operation inside an exclusive transaction, or - when already inside one - directly. */
internal interface TransactionRunner {
    suspend fun <R> inTransaction(operation: suspend (DatabaseExecutor) -> R): R
}

class ExerciseStore internal constructor(private val db: DatabaseExecutor) {
    suspend fun list(filters: ExerciseFilters = ExerciseFilters()): List<Exercise> = Exercises.listExercises(db, filters)

    suspend fun get(exerciseId: String): Exercise? = Exercises.getExercise(db, exerciseId)

    suspend fun listMuscleGroups(): List<String> = Exercises.listMuscleGroups(db)

    suspend fun listEquipment(): List<String> = Exercises.listEquipment(db)
}

class RoutineStore internal constructor(private val db: DatabaseExecutor, private val tx: TransactionRunner) {
    suspend fun list(): List<Routine> = Routines.listRoutines(db)

    suspend fun getDetail(routineId: String): RoutineDetail? = Routines.getRoutineDetail(db, routineId)

    suspend fun getWithSummaries(): List<RoutineSummary> = Routines.getRoutinesWithSummaries(db)

    suspend fun remove(routineId: String) = Routines.deleteRoutine(db, routineId)

    suspend fun saveDraft(input: SaveRoutineDraftInput): RoutineDetail =
        tx.inTransaction { Routines.saveRoutineDraft(it, input) }
}

/** Normalized-table workout primitives. Application layer and tests only. */
class WorkoutStore internal constructor(private val db: DatabaseExecutor, private val tx: TransactionRunner) {
    suspend fun start(routineId: String? = null, name: String? = null): Workout =
        tx.inTransaction { Workouts.startWorkout(it, routineId, name) }

    suspend fun getActive(): Workout? = Workouts.getActiveWorkout(db)

    suspend fun getDetail(workoutId: String): WorkoutDetail? = Workouts.getWorkoutDetail(db, workoutId)

    suspend fun getPreviousExerciseSets(exerciseId: String, excludeWorkoutId: String): List<LoggedSet> =
        Workouts.getPreviousExerciseSets(db, exerciseId, excludeWorkoutId)

    suspend fun listExerciseHistory(exerciseId: String): List<ExerciseHistoryEntry> =
        Workouts.listExerciseHistory(db, exerciseId)

    suspend fun getSetRecordContext(loggedSetId: String): LoggedSetRecordContext? =
        Workouts.getLoggedSetRecordContext(db, loggedSetId)

    suspend fun addExercise(workoutId: String, exerciseId: String): WorkoutExercise =
        Workouts.addExerciseToWorkout(db, workoutId, exerciseId)

    suspend fun moveExercise(workoutExerciseId: String, delta: Int) =
        tx.inTransaction { Workouts.moveWorkoutExercise(it, workoutExerciseId, delta) }

    suspend fun removeExercise(workoutExerciseId: String) = Workouts.deleteWorkoutExercise(db, workoutExerciseId)

    suspend fun addSet(workoutExerciseId: String, setType: SetType = SetType.NORMAL): LoggedSet =
        Workouts.addSet(db, workoutExerciseId, setType)

    suspend fun updateSetValues(loggedSetId: String, fields: LoggedSetValueUpdate) =
        Workouts.updateLoggedSetValues(db, loggedSetId, fields)

    suspend fun setSetCompletion(loggedSetId: String, completed: Boolean) =
        Workouts.setLoggedSetCompletion(db, loggedSetId, completed)

    suspend fun removeSet(loggedSetId: String) = Workouts.deleteLoggedSet(db, loggedSetId)

    suspend fun finish(workoutId: String) = Workouts.finishWorkout(db, workoutId)

    suspend fun updateName(workoutId: String, name: String) =
        tx.inTransaction { Workouts.updateWorkoutName(it, workoutId, name) }

    suspend fun remove(workoutId: String) = Workouts.deleteWorkout(db, workoutId)

    suspend fun list(): List<Workout> = Workouts.listWorkouts(db)

    fun hasCompletedSet(workout: WorkoutDetail): Boolean = Workouts.hasCompletedSet(workout)
}

/** The canonical (replica-backed) active-workout operations. */
class WorkoutReplicaStore internal constructor(private val db: DatabaseExecutor, private val tx: TransactionRunner) {
    suspend fun start(routineId: String? = null, name: String? = null, nowMs: Long? = null): Workout =
        tx.inTransaction { WorkoutReplicas.startActiveWorkoutReplica(it, routineId, name, nowMs) }

    suspend fun getActive(): Workout? = WorkoutReplicas.getActiveWorkoutFromReplica(db)

    suspend fun getDetail(workoutId: String): WorkoutDetail? = WorkoutReplicas.getWorkoutDetailFromReplica(db, workoutId)

    suspend fun addExercise(workoutId: String, exerciseId: String, nowMs: Long? = null): WorkoutExercise =
        tx.inTransaction { WorkoutReplicas.addExerciseToActiveReplica(it, workoutId, exerciseId, nowMs) }

    suspend fun moveExercise(workoutExerciseId: String, delta: Int, nowMs: Long? = null) =
        tx.inTransaction { WorkoutReplicas.moveActiveExercise(it, workoutExerciseId, delta, nowMs) }

    suspend fun addSet(workoutExerciseId: String, setType: SetType = SetType.NORMAL, nowMs: Long? = null): LoggedSet =
        tx.inTransaction { WorkoutReplicas.addSetToActiveReplica(it, workoutExerciseId, setType, nowMs) }

    suspend fun updateSetValues(setId: String, fields: LoggedSetValueUpdate, nowMs: Long? = null) =
        tx.inTransaction { WorkoutReplicas.updateActiveSetValues(it, setId, fields, nowMs) }

    suspend fun setSetCompletion(setId: String, completed: Boolean, nowMs: Long? = null) =
        tx.inTransaction { WorkoutReplicas.setActiveSetCompletion(it, setId, completed, nowMs) }

    suspend fun removeSet(setId: String, nowMs: Long? = null) =
        tx.inTransaction { WorkoutReplicas.deleteActiveSet(it, setId, nowMs) }

    suspend fun removeExercise(workoutExerciseId: String, nowMs: Long? = null) =
        tx.inTransaction { WorkoutReplicas.deleteActiveExercise(it, workoutExerciseId, nowMs) }

    suspend fun finish(workoutId: String, nowMs: Long? = null): WorkoutReplica =
        tx.inTransaction { WorkoutReplicas.finishActiveWorkout(it, workoutId, nowMs) }

    suspend fun discard(workoutId: String, nowMs: Long? = null): WorkoutReplica =
        tx.inTransaction { WorkoutReplicas.discardActiveWorkout(it, workoutId, nowMs) }

    suspend fun updateName(workoutId: String, name: String, nowMs: Long? = null) =
        tx.inTransaction { WorkoutReplicas.updateActiveWorkoutName(it, workoutId, name, nowMs) }

    suspend fun getDesiredMailbox(): WorkoutMailbox = WorkoutReplicas.getDesiredPhoneMailbox(db)

    suspend fun recomputeRecordOverlay(workoutId: String, newlyCompletedSetId: String? = null): RecordOverlayResult =
        tx.inTransaction { WorkoutReplicas.recomputeActiveRecordOverlay(it, workoutId, newlyCompletedSetId) }

    suspend fun getRecordEvents(workoutId: String): List<PersonalRecordEvent> =
        WorkoutReplicas.getActiveWorkoutRecordEvents(db, workoutId)
}

class CompletedWorkoutHistoryStore internal constructor(private val db: DatabaseExecutor) {
    suspend fun saveNameOverride(workoutId: String, name: String) =
        CompletedWorkoutHistory.saveCompletedWorkoutNameOverride(db, workoutId, name)

    suspend fun saveDeletion(workoutId: String) = CompletedWorkoutHistory.saveCompletedWorkoutDeletion(db, workoutId)
}

class RecordStore internal constructor(private val db: DatabaseExecutor) {
    suspend fun getForExercise(exerciseId: String): List<PersonalRecord> =
        PersonalRecords.getRecordsForExercise(db, exerciseId)

    suspend fun getEventsForExercise(exerciseId: String): List<PersonalRecordEvent> =
        PersonalRecords.getRecordEventsForExercise(db, exerciseId)

    suspend fun getEventsForWorkout(workoutId: String): List<PersonalRecordEvent> =
        PersonalRecords.getRecordEventsForWorkout(db, workoutId)

    suspend fun getEventTypesForOccurrence(workoutExerciseId: String): Set<RecordType> =
        PersonalRecords.getRecordEventTypesForOccurrence(db, workoutExerciseId)

    suspend fun listAll(): List<ExerciseRecordRow> = PersonalRecords.listAllRecords(db)

    suspend fun replaceForExercise(exerciseId: String): ReplacedRecordState =
        PersonalRecords.replaceRecordStateForExercise(db, exerciseId)

    suspend fun replaceCurrentForExercise(exerciseId: String): List<PersonalRecord> =
        PersonalRecords.replaceRecordsForExercise(db, exerciseId)

    suspend fun clearSetReference(loggedSetId: String) = PersonalRecords.clearSetReference(db, loggedSetId)

    suspend fun clearSetReferencesForWorkoutExercise(workoutExerciseId: String) =
        PersonalRecords.clearSetReferencesForWorkoutExercise(db, workoutExerciseId)

    suspend fun clearSetReferencesForWorkout(workoutId: String) =
        PersonalRecords.clearSetReferencesForWorkout(db, workoutId)
}

class MeasurementStore internal constructor(private val db: DatabaseExecutor, private val tx: TransactionRunner) {
    suspend fun listCurrent(): List<CurrentMeasurement> = Measurements.listCurrentMeasurements(db)

    suspend fun record(input: RecordMeasurementsInput) = tx.inTransaction { Measurements.recordMeasurements(it, input) }
}

class ProfileStore internal constructor(private val db: DatabaseExecutor) {
    suspend fun hasCompletedOnboarding(): Boolean = Profiles.hasCompletedOnboarding(db)

    suspend fun completeOnboarding(input: OnboardingProfile) = Profiles.completeOnboarding(db, input)

    suspend fun get(): Profile = Profiles.getProfile(db)

    suspend fun update(patch: ProfileUpdate) = Profiles.updateProfile(db, patch)

    suspend fun setName(name: String) = Profiles.setProfileName(db, name)

    suspend fun getThemeMode(): ThemeMode = Profiles.getThemeMode(db)

    suspend fun setThemeMode(mode: ThemeMode) = Profiles.setThemeMode(db, mode)
}

class SyncStoreImpl internal constructor(private val db: DatabaseExecutor, private val tx: TransactionRunner) : SyncStore {
    override suspend fun getSnapshot(): SyncSnapshot = SyncSnapshots.getSyncSnapshot(db)

    override suspend fun applyWatchWorkoutMailbox(rawMailbox: JsonElement): Boolean =
        tx.inTransaction { WorkoutReconciliation.applyWatchWorkoutMailbox(it, rawMailbox) }

    override suspend fun retryRejectedWatchWorkouts(): Int =
        tx.inTransaction { WorkoutReconciliation.retryRejectedWatchWorkouts(it) }

    override suspend fun getDesiredWorkoutMailbox(): WorkoutMailbox = WorkoutReplicas.getDesiredPhoneMailbox(db)
}

/** Every persistence primitive bound to one executor (a transaction handle or the database). */
class TransactionBoundStore internal constructor(executor: DatabaseExecutor, tx: TransactionRunner) {
    val exercises = ExerciseStore(executor)
    val routines = RoutineStore(executor, tx)
    val workouts = WorkoutStore(executor, tx)
    val workoutReplicas = WorkoutReplicaStore(executor, tx)
    val completedWorkoutHistory = CompletedWorkoutHistoryStore(executor)
    val records = RecordStore(executor)
    val measurements = MeasurementStore(executor, tx)
    val profile = ProfileStore(executor)
    val sync = SyncStoreImpl(executor, tx)
}

/** The UI-facing workout operations: canonical replica-backed reads/writes plus history queries. */
class MobileWorkouts internal constructor(private val store: TransactionBoundStore) {
    suspend fun getActive(): Workout? = store.workoutReplicas.getActive()

    suspend fun getDetail(workoutId: String): WorkoutDetail? = store.workoutReplicas.getDetail(workoutId)

    suspend fun getPreviousExerciseSets(exerciseId: String, excludeWorkoutId: String): List<LoggedSet> =
        store.workouts.getPreviousExerciseSets(exerciseId, excludeWorkoutId)

    suspend fun listExerciseHistory(exerciseId: String): List<ExerciseHistoryEntry> =
        store.workouts.listExerciseHistory(exerciseId)

    suspend fun addExercise(workoutId: String, exerciseId: String): WorkoutExercise =
        store.workoutReplicas.addExercise(workoutId, exerciseId)

    suspend fun moveExercise(workoutExerciseId: String, delta: Int) =
        store.workoutReplicas.moveExercise(workoutExerciseId, delta)

    suspend fun addSet(workoutExerciseId: String, setType: SetType = SetType.NORMAL): LoggedSet =
        store.workoutReplicas.addSet(workoutExerciseId, setType)

    suspend fun finish(workoutId: String): WorkoutReplica = store.workoutReplicas.finish(workoutId)

    suspend fun updateName(workoutId: String, name: String) = store.workoutReplicas.updateName(workoutId, name)

    suspend fun list(): List<Workout> = store.workouts.list()

    fun hasCompletedSet(workout: WorkoutDetail): Boolean = store.workouts.hasCompletedSet(workout)
}

class MobileRecords internal constructor(private val store: TransactionBoundStore) {
    suspend fun getForExercise(exerciseId: String): List<PersonalRecord> = store.records.getForExercise(exerciseId)

    suspend fun getEventsForExercise(exerciseId: String): List<PersonalRecordEvent> =
        store.records.getEventsForExercise(exerciseId)

    suspend fun getEventsForWorkout(workoutId: String): List<PersonalRecordEvent> =
        store.records.getEventsForWorkout(workoutId)

    suspend fun listAll(): List<ExerciseRecordRow> = store.records.listAll()
}

/**
 * The database for the app: open one per process with [open] and share it. Construct with a path,
 * so tests and the app create instances the same way.
 */
class MobileStore private constructor(internal val database: ForgeDatabase) : Closeable {
    private val transactions = object : TransactionRunner {
        override suspend fun <R> inTransaction(operation: suspend (DatabaseExecutor) -> R): R =
            database.transaction { operation(it) }
    }

    /** All primitives against the database. Application layer and tests only. */
    internal val primitives = TransactionBoundStore(database, transactions)

    val exercises: ExerciseStore get() = primitives.exercises
    val routines: RoutineStore get() = primitives.routines
    val workouts = MobileWorkouts(primitives)
    val records = MobileRecords(primitives)
    val measurements: MeasurementStore get() = primitives.measurements
    val profile: ProfileStore get() = primitives.profile
    val sync: SyncStoreImpl get() = primitives.sync

    /** Emits after every committed write, so screens can refresh. Conflated: collectors just re-query. */
    val changes: SharedFlow<Unit> get() = database.changes

    /**
     * Application-only entry point for atomic multi-repository use cases. UI and transport code
     * must call an invariant-preserving use case instead. Rolls back on any exception, including
     * cancellation.
     */
    suspend fun <R> runInTransaction(operation: suspend (TransactionBoundStore) -> R): R =
        database.transaction { handle ->
            operation(
                TransactionBoundStore(
                    handle,
                    object : TransactionRunner {
                        override suspend fun <R2> inTransaction(operation: suspend (DatabaseExecutor) -> R2): R2 =
                            operation(handle)
                    },
                ),
            )
        }

    /** Applies any migrations that [DatabaseConfig.migrateTo] held back (upgrade-path tests). */
    internal suspend fun migrateToLatest() = Migrations.runMigrations(database)

    override fun close() = database.close()

    companion object {
        /**
         * Opens (creating, migrating and seeding when needed) the database file at [path]. The RN
         * app's file is `<files dir>/SQLite/forgelog-v1.db`; it opens and upgrades in place.
         * [seedExercises] is invoked only if the catalog has to be seeded.
         */
        suspend fun open(
            path: String,
            seedExercises: ExerciseSeedProvider,
            config: DatabaseConfig = DatabaseConfig(),
        ): MobileStore = MobileStore(ForgeDatabase.open(path, config.copy(seedExercises = seedExercises)))

        /** Opens with a fully custom [config] (tests: partial migrations, fake clocks). */
        suspend fun open(path: String, config: DatabaseConfig): MobileStore = MobileStore(ForgeDatabase.open(path, config))
    }
}
