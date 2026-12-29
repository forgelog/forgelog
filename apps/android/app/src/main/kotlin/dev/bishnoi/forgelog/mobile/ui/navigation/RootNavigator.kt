package dev.bishnoi.forgelog.mobile.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.bishnoi.forgelog.mobile.ui.screens.OnboardingScreen
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme
import kotlinx.coroutines.CancellationException

/**
 * Port of `RootNavigator`: loading spinner until the onboarding flag is known, onboarding until
 * it completes (a failed read counts as "not completed"), then the navigation graph.
 */
@Composable
fun RootNavigator(onboardingStatus: OnboardingStatus, modifier: Modifier = Modifier) {
    val c = ForgeTheme.colors
    var onboardingComplete by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(onboardingStatus) {
        onboardingComplete = try {
            onboardingStatus.hasCompletedOnboarding()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    Box(modifier.fillMaxSize().background(c.bg)) {
        when (onboardingComplete) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp).semantics { contentDescription = "Loading ForgeLog" },
                    color = Color(0xFF999999), // RN ActivityIndicator default on Android
                    strokeWidth = 2.dp,
                )
            }
            false -> OnboardingScreen(onComplete = { onboardingComplete = true })
            true -> ForgeNavHost()
        }
    }
}
