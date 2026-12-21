package com.minosuko.kitsunebox

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.graphics.drawable.toDrawable
import com.minosuko.kitsunebox.data.DarkMode
import com.minosuko.kitsunebox.data.SettingsStore
import android.graphics.Color as AndroidColor

class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Standard boot-up: the splash (app icon on a day/night background) stays on screen until
        // the first Compose frame is drawn, then crossfades into the UI — no white gap.
        installSplashScreen()
        // Pick the window theme from the persisted dark-mode setting BEFORE the first frame. The
        // manifest theme is fixed-light, so without this the app flashed white for a moment on
        // dark devices until Compose recomposed into the dark scheme.
        val dark = when (SettingsStore(this).peekDarkMode()) {
            DarkMode.DARK -> true
            DarkMode.LIGHT -> false
            DarkMode.SYSTEM ->
                (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
        }
        setTheme(if (dark) R.style.Theme_KitsuneBox_Dark else R.style.Theme_KitsuneBox)
        // AMOLED pure black: paint the window background before the first frame so even the
        // launch transition matches the in-app pure-black scheme (no dark-grey flash).
        if (dark && SettingsStore(this).peekAmoledDark()) {
            window.setBackgroundDrawable(AndroidColor.BLACK.toDrawable())
        }
        // System-bar icon contrast follows the same choice (the auto style follows the system,
        // which can differ from the app's in-app dark mode).
        val barStyle =
            if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        super.onCreate(savedInstanceState)
        setContent { KitsuneBoxApp(viewModel) }
    }
}
