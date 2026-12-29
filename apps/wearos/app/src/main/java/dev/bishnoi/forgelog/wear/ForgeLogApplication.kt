package dev.bishnoi.forgelog.wear

import android.app.Application
import dev.bishnoi.forgelog.wear.data.WearStoreProvider

class ForgeLogApplication : Application() {
    // Starts the sync engine and the read of the phone's items whenever the process starts.
    override fun onCreate() {
        super.onCreate()
        WearStoreProvider.get(this)
    }
}
