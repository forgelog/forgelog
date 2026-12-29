package dev.bishnoi.forgelog.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // uiMode changes are handled here (no recreate), so refresh the system-bar icon contrast.
        addOnConfigurationChangedListener { enableEdgeToEdge() }

        val container = (application as ForgeLogApplication).container
        setContent {
            ForgeLogApp(container.services, container.themeModeStore, container.onboardingStatus)
        }
    }
}
