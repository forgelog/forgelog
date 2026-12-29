package dev.bishnoi.forgelog.mobile

import android.app.Application

class ForgeLogApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Only schedules work: the database opens in the background while the UI starts.
        container = AppContainer(this)
    }
}
