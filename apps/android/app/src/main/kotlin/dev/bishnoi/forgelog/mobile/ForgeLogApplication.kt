package dev.bishnoi.forgelog.mobile

import android.app.Application

open class ForgeLogApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Only schedules work: the database opens in the background while the UI starts.
        container = createContainer()
    }

    protected open fun createContainer(): AppContainer = AppContainer(this)
}
