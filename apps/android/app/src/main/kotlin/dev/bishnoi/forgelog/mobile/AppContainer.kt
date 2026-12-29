package dev.bishnoi.forgelog.mobile

import android.content.Context
import android.util.Log
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.sync.PhoneWorkoutStore
import dev.bishnoi.forgelog.core.sync.ReferencePublisher
import dev.bishnoi.forgelog.core.sync.ReferenceSink
import dev.bishnoi.forgelog.mobile.sync.DataLayerItems
import dev.bishnoi.forgelog.mobile.sync.DataLayerPeerTransport
import dev.bishnoi.forgelog.mobile.sync.DataLayerReferenceSink
import dev.bishnoi.forgelog.mobile.ui.navigation.OnboardingStatus
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeMode
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeModeStore
import dev.bishnoi.forgelog.sync.PeerTransport
import dev.bishnoi.forgelog.sync.WorkoutRecord
import dev.bishnoi.forgelog.sync.WorkoutStore
import dev.bishnoi.forgelog.sync.WorkoutSyncEngine
import dev.bishnoi.forgelog.sync.Writer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import dev.bishnoi.forgelog.core.db.ThemeMode as StoredThemeMode

private const val TAG = "ForgeSync"

private fun logSync(message: String, cause: Throwable?) {
    Log.w(TAG, message, cause)
}

/** Hand-wired dependencies. Creating it starts opening the database on a background thread. */
class AppContainer(
    context: Context,
    transport: PeerTransport,
    referenceSink: ReferenceSink,
) {
    constructor(context: Context) : this(context, DataLayerItems(context, ::logSync))

    private constructor(context: Context, items: DataLayerItems) :
        this(context, DataLayerPeerTransport(items), DataLayerReferenceSink(items))

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val store = scope.async {
        val file = File(appContext.filesDir, "SQLite/forgelog.db")
        file.parentFile?.mkdirs()
        MobileStore.open(file.path, { appContext.assets.open("exercises.seed.json").bufferedReader() })
    }

    val services = AppServices { store.await() }

    private val phoneStore = scope.async {
        PhoneWorkoutStore(store.await(), onMerged = services.syncSignal::notifyApplied, log = ::logSync)
    }

    // The engine exists before the database is open: its calls wait for the store.
    private val workoutStore = object : WorkoutStore {
        override suspend fun mergePeer(peer: WorkoutRecord) = phoneStore.await().mergePeer(peer)

        override suspend fun outgoing() = phoneStore.await().outgoing()

        override suspend fun acknowledged() = phoneStore.await().acknowledged()

        override suspend fun markAcknowledged(acks: Map<String, Long>) = phoneStore.await().markAcknowledged(acks)

        override suspend fun savedPeerRevisions() = phoneStore.await().savedPeerRevisions()
    }

    /** The one workout sync engine: the UI and the listener service both go through it. */
    val engine = WorkoutSyncEngine(Writer.PHONE, scope, workoutStore, transport, System::currentTimeMillis, ::logSync)

    /** Routines and profile for the watch. */
    val referencePublisher =
        ReferencePublisher({ services.store().referenceData() }, referenceSink, System::currentTimeMillis, ::logSync)

    init {
        services.syncSignal.registerPublisher { engine.onLocalChange() }
    }

    private val uiStartedBefore = AtomicBoolean(false)

    /**
     * Call from every activity start. The first one starts workout sync (which reads the watch's
     * items itself) and the reference publisher; each later one, i.e. returning to the
     * foreground, refreshes from the watch and publishes what changed. Only schedules background work.
     */
    fun onUiStarted() {
        if (uiStartedBefore.compareAndSet(false, true)) {
            engine.start()
            // The extra first emission covers a write made between the first publish and subscribing.
            referencePublisher.start(scope, flow { emitAll(services.store().changes.onSubscription { emit(Unit) }) })
        } else {
            engine.refresh()
            scope.launch { referencePublisher.publish() }
        }
    }

    val onboardingStatus = OnboardingStatus { services.store().profile.hasCompletedOnboarding() }

    val themeModeStore: ThemeModeStore = object : ThemeModeStore {
        override suspend fun getThemeMode(): ThemeMode =
            ThemeMode.fromWire(services.store().profile.getThemeMode().wire)

        override suspend fun setThemeMode(mode: ThemeMode) {
            services.store().profile.setThemeMode(StoredThemeMode.entries.first { it.wire == mode.wire })
        }
    }
}
