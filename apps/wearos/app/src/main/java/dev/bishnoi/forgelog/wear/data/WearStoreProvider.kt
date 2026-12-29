package dev.bishnoi.forgelog.wear.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import dev.bishnoi.forgelog.sync.WorkoutSyncEngine
import dev.bishnoi.forgelog.sync.Writer
import dev.bishnoi.forgelog.wear.sync.DataLayerTransport
import dev.bishnoi.forgelog.wear.sync.PhoneItemHandler
import dev.bishnoi.forgelog.wear.sync.PlayDataLayerClient
import dev.bishnoi.forgelog.wear.sync.ReferenceSync
import dev.bishnoi.forgelog.wear.sync.SyncRequester
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The watch's long-lived objects: storage, the sync engine and what feeds it. Created once per process. */
class WearStoreProvider private constructor(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val directory = File(context.applicationContext.filesDir, "datastore").apply { mkdirs() }
    private val log: (String, Throwable?) -> Unit = { message, error -> Log.w(TAG, message, error) }

    private val referenceStore = DataStoreFactory.create(
        serializer = ReferenceStateSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler { error ->
            Log.w(TAG, "Resetting corrupt phone-owned reference state", error)
            ReferenceState()
        },
        scope = scope,
        produceFile = { File(directory, "reference.json") },
    )
    private val workoutFile = File(directory, "workouts.json")
    private val workoutStore = DataStoreFactory.create(
        serializer = WorkoutStateSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler { error ->
            Log.w(TAG, "Resetting unreadable workout state", error)
            preserveUnreadableFile(workoutFile, log)
            WorkoutState()
        },
        scope = scope,
        produceFile = { workoutFile },
    )

    private val client = PlayDataLayerClient(context)
    val references = ReferenceRepository(referenceStore)
    private val engine = WorkoutSyncEngine(
        writer = Writer.WATCH,
        scope = scope,
        store = DataStoreWorkoutStore(workoutStore),
        transport = DataLayerTransport(client),
        clock = System::currentTimeMillis,
        log = log,
    )
    val workouts = WorkoutRepository(workoutStore, references, onChanged = engine::onLocalChange)
    private val referenceSync = ReferenceSync(references, client, log)
    val phoneItems = PhoneItemHandler(engine, referenceSync, localNodeId = { client.localNodeId() }, log = log)
    val syncRequester = SyncRequester(client, references, refreshWorkouts = engine::refresh, log = log)

    init {
        engine.start()
        scope.launch {
            referenceSync.readAll()
        }
    }

    companion object {
        private const val TAG = "WearStoreProvider"

        @Volatile
        private var instance: WearStoreProvider? = null

        fun get(context: Context): WearStoreProvider = instance ?: synchronized(this) {
            instance ?: WearStoreProvider(context).also { instance = it }
        }
    }
}
