package dev.bishnoi.forgelog.mobile

import android.content.Context
import dev.bishnoi.forgelog.core.db.MobileStore
import dev.bishnoi.forgelog.mobile.ui.navigation.OnboardingStatus
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeMode
import dev.bishnoi.forgelog.mobile.ui.theme.ThemeModeStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import dev.bishnoi.forgelog.core.db.ThemeMode as StoredThemeMode

/** Hand-wired dependencies. Creating it starts opening the database on a background thread. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val store = scope.async {
        // Same file the React Native app (expo-sqlite) uses, so updates keep existing data.
        val file = File(appContext.filesDir, "SQLite/forgelog-v1.db")
        file.parentFile?.mkdirs()
        MobileStore.open(file.path, { appContext.assets.open("exercises.seed.json").bufferedReader() })
    }

    val services = AppServices { store.await() }

    val onboardingStatus = OnboardingStatus { services.store().profile.hasCompletedOnboarding() }

    val themeModeStore: ThemeModeStore = object : ThemeModeStore {
        override suspend fun getThemeMode(): ThemeMode =
            ThemeMode.fromWire(services.store().profile.getThemeMode().wire)

        override suspend fun setThemeMode(mode: ThemeMode) {
            services.store().profile.setThemeMode(StoredThemeMode.entries.first { it.wire == mode.wire })
        }
    }
}
