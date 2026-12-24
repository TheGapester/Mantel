package com.family.mantel

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect

enum class Screen { Frame, Settings, Nas, Phone }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val library = PhotoLibrary.get(this)

        setContent {
            var screen by rememberSaveable { mutableStateOf(Screen.Settings) }
            var place by rememberSaveable { mutableIntStateOf(0) }
            // Back always leads to settings; from there, Android closes the app as usual.
            BackHandler(screen != Screen.Settings) { screen = Screen.Settings }
            MantelTheme {
                when (screen) {
                    Screen.Frame -> {
                        val frame = remember {
                            SlideshowView(this, library) { screen = Screen.Settings }.also { it.onNight = ::dim }
                        }
                        AndroidView({ frame }, Modifier.fillMaxSize())
                        LifecycleStartEffect(frame) { frame.start(); onStopOrDispose { frame.stop() } }
                        DisposableEffect(Unit) { hideBars(true); onDispose { hideBars(false); dim(false) } }
                    }
                    Screen.Settings -> SettingsScreen(library, { place = it; screen = Screen.Nas }) { screen = it }
                    Screen.Nas -> NasScreen(library, place) { screen = Screen.Settings }
                    Screen.Phone -> PhoneScreen(library) { screen = Screen.Settings }
                }
            }
        }
    }

    private fun dim(night: Boolean) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (night) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    private fun hideBars(hide: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hide) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }
}
