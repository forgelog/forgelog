package dev.bishnoi.forgelog.mobile

import android.content.Context
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.core.sync.SyncStore
import dev.bishnoi.forgelog.core.sync.WearSyncService
import dev.bishnoi.forgelog.core.sync.WearSyncTransport
import dev.bishnoi.forgelog.mobile.sync.WearDataLayerTransport
import dev.bishnoi.forgelog.mobile.ui.navigation.OnboardingStatus
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeMode
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeModeStore
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import dev.bishnoi.forgelog.core.db.ThemeMode as StoredThemeMode

/** Hand-wired dependencies. Creating it starts opening the database on a background thread. */
class AppContainer(
    context: Context,
    transport: WearSyncTransport = WearDataLayerTransport(context),
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val store = scope.async {
        // Same file the React Native app (expo-sqlite) uses, so updates keep existing data.
        val file = File(appContext.filesDir, "SQLite/forgelog-v1.db")
        file.parentFile?.mkdirs()
        MobileStore.open(file.path, { appContext.assets.open("exercises.seed.json").bufferedReader() })
    }

    val services = AppServices { store.await() }

    /** The one watch sync service: the UI and the listener service both go through it. */
    val wearSync = WearSyncService(
        store = object : SyncStore {
            override suspend fun getSnapshot() = services.store().sync.getSnapshot()

            override suspend fun applyWatchWorkoutMailbox(rawMailbox: kotlinx.serialization.json.JsonElement) =
                services.store().sync.applyWatchWorkoutMailbox(rawMailbox)

            override suspend fun retryRejectedWatchWorkouts() = services.store().sync.retryRejectedWatchWorkouts()

            override suspend fun getDesiredWorkoutMailbox() = services.store().sync.getDesiredWorkoutMailbox()
        },
        transport = transport,
        signal = services.mailboxSignal,
        scope = scope,
        // The extra first emission covers a write made between the start-up snapshot and subscribing.
        databaseChanges = flow { emitAll(services.store().changes.onSubscription { emit(Unit) }) },
    )

    private val uiStartedBefore = AtomicBoolean(false)

    /**
     * Call from every activity start. The first one starts watch sync (which refreshes from the
     * watch itself) and publishes the reference snapshot; each later one, i.e. returning to the
     * foreground, refreshes the mailbox. From then on the service republishes the snapshot whenever
     * a database write changes it. Only schedules background work.
     */
    fun onUiStarted() {
        if (uiStartedBefore.compareAndSet(false, true)) {
            wearSync.start()
            wearSync.requestSnapshotPublish()
        } else {
            wearSync.requestRefresh()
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
