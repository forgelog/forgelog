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

        val container = (application as ForgeLogApplication).container
        setContent {
            ForgeLogApp(container.services, container.themeModeStore, container.onboardingStatus)
        }
    }

    override fun onStart() {
        super.onStart()
        (application as ForgeLogApplication).container.onUiStarted()
    }
}
