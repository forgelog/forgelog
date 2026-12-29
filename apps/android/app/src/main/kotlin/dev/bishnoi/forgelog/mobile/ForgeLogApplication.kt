package dev.bishnoi.forgelog.mobile

import android.app.Application

class ForgeLogApplication : Application() {
    /** Lazy so that application start does no work; first use happens in `MainActivity`. */
    val container: AppContainer by lazy { AppContainer() }
}
