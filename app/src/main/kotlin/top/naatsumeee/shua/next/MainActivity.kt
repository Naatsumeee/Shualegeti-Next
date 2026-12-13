package top.naatsumeee.shua.next

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import top.naatsumeee.shua.next.contract.theme.UiStyle
import top.naatsumeee.shua.next.contract.uri.ShuaUri
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.settings.AppSettings
import top.naatsumeee.shua.next.ui.AppRoot
import top.naatsumeee.shua.next.ui.sound.Haptics
import top.naatsumeee.shua.next.ui.theme.ShuaTheme
import top.naatsumeee.shua.next.ui.theme.themeSpec

class MainActivity : ComponentActivity() {

    private var pendingDeepLink by mutableStateOf<ShuaUri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            val settings by NextHost.container.settings.settings.collectAsState(initial = AppSettings())
            LaunchedEffect(settings.hapticEnabled, settings.hapticStrength, settings.hapticDuration) {
                Haptics.setEnabled(settings.hapticEnabled)
                Haptics.setStrength(settings.hapticStrength)
                Haptics.setDuration(settings.hapticDuration)
            }
            val dark = settings.darkMode ?: isSystemInDarkTheme()
            val bundle = themeSpec(settings.uiStyle, dark)
            val scrim = bundle.colorScheme.background.toArgb()
            val lightBars = !dark
            LaunchedEffect(dark, settings.uiStyle) {
                enableEdgeToEdge(
                    statusBarStyle = if (lightBars) {
                        SystemBarStyle.light(scrim, scrim)
                    } else {
                        SystemBarStyle.dark(scrim)
                    },
                    navigationBarStyle = if (lightBars) {
                        SystemBarStyle.light(scrim, scrim)
                    } else {
                        SystemBarStyle.dark(scrim)
                    }
                )
            }
            val baseDensity = LocalDensity.current
            val scaledDensity = Density(
                density = baseDensity.density * settings.uiScale,
                fontScale = baseDensity.fontScale * settings.fontScale
            )
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                ShuaTheme(darkTheme = dark, uiStyle = settings.uiStyle) {
                    AppRoot(
                        pendingDeepLink = pendingDeepLink,
                        onConsumeDeepLink = { pendingDeepLink = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.dataString ?: return
        pendingDeepLink = ShuaUri.parse(data)
    }
}
