package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.minosuko.kitsunebox.data.AppSettings
import com.minosuko.kitsunebox.data.DarkMode
import ui.feice.mochi.effect.glass.MochiBackdrop
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import ui.feice.mochi.effect.glass.rememberMochiBackdrop
import ui.feice.mochi.ios.iosMaterials
import ui.feice.mochi.theme.MochiColorScheme
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.ThemeController
import ui.feice.mochi.theme.ColorSchemeMode

/**
 * The Mochi color scheme currently applied to the app UI, published by [KitsuneTheme]. The module
 * WebUI host ([WebUiActivity]) is a plain (non-Compose) activity, so its file handler reads the
 * scheme from here to serve `internal/colors.css` — the APatch `MonetColorsProvider` equivalent.
 * [isDark] lets the WebUI sync the page's `prefers-color-scheme` with the app's dark mode.
 */
object ActiveMochiTheme {
    @Volatile
    var scheme: MochiColorScheme? = null

    @Volatile
    var isDark: Boolean = false
}

/**
 * Kitsune theme entry: wraps the mochi theme engine with [AppSettings] configuration.
 * Liquid glass: real iOS 26 recipes via `iosMaterials` (Kyant backdrop engine).
 * Text scale: [AppSettings.textScale] multiplies the system fontScale.
 * A backdrop is allocated only when glass is enabled.
 */
@Composable
fun KitsuneTheme(
    settings: AppSettings,
    content: @Composable (MochiBackdrop?) -> Unit,
) {
    val isDark = when (settings.darkMode) {
        DarkMode.SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }
    val mode = when (settings.darkMode) {
        DarkMode.SYSTEM -> if (settings.monet) ColorSchemeMode.MonetSystem else ColorSchemeMode.System
        DarkMode.LIGHT -> if (settings.monet) ColorSchemeMode.MonetLight else ColorSchemeMode.Light
        DarkMode.DARK -> if (settings.monet) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark
    }
    val controller = remember { ThemeController(mode) }
    val defaultKeyColor = remember(controller) { controller.keyColor }
    androidx.compose.runtime.LaunchedEffect(mode, settings.keyColor) {
        controller.colorSchemeMode = mode
        controller.keyColor = settings.keyColor?.let { Color(it) } ?: defaultKeyColor
    }

    val materials = iosMaterials(
        isDark = isDark,
        glass = settings.liquidGlass,
        blur = true,
        themeAccent = true,
        blurOnly = settings.glassBlurOnly,
    )

    // Read the scheme the controller generates for the current mode/key colour. `currentColorScheme`
    // is a @Composable that observes the controller's state, so this recomposes when the theme or key
    // colour changes. `LocalMochiColorScheme` is `internal` to the mochi library, so we cannot override
    // it via a CompositionLocalProvider; instead we feed the (optionally AMOLED-flattened) scheme into
    // the public `MochiTheme(colors = ...)` overload.
    val baseScheme = controller.currentColorScheme()
    // AMOLED: when a dark theme is active and the user opted in, flatten the surface / background
    // family to pure black (keeping the Material You accent and text colours intact). Mochi has no
    // built-in pure-black mode, so we post-process the generated scheme here.
    val contentScheme: MochiColorScheme = if (isDark && settings.amoledDark) {
        baseScheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceDim = Color.Black,
            surfaceBright = Color(0xFF0A0A0A),
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0A0A0A),
            surfaceContainer = Color(0xFF101010),
            surfaceContainerHigh = Color(0xFF141414),
            surfaceContainerHighest = Color(0xFF1A1A1A),
            surfaceVariant = Color(0xFF141414),
            inverseSurface = Color(0xFFE6E6E6),
            inverseOnSurface = Color.Black,
        )
    } else {
        baseScheme
    }
    // Publish the applied scheme for non-Compose consumers: the module WebUI file handler serves it
    // as `internal/colors.css`, the same way APatch's MonetColorsProvider does, and the WebUI
    // activity syncs the page's prefers-color-scheme with the app's dark mode.
    ActiveMochiTheme.scheme = contentScheme
    ActiveMochiTheme.isDark = isDark
    MochiTheme(
        colors = contentScheme,
        materials = materials,
    ) {
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, density.fontScale * settings.textScale),
        ) {
            val backdrop = if (settings.liquidGlass) rememberMochiBackdrop() else null
            CompositionLocalProvider(
                LocalMochiBackdrop provides backdrop,
                // 正文液态玻璃（分组卡片半透明、页面底色压薄）只跟着 Settings 里的开关走
                // Cards go translucent whenever a backdrop is visible behind them: either the
                // explicit liquid-glass material, or the custom background image (so it shows
                // through the cards). Real glass surfaces activate on the Liquid Glass setting only.
                LocalMochiGlassBody provides (settings.liquidGlass || settings.customBackground),
                LocalMochiLiquidGlassActive provides settings.liquidGlass,
                LocalCustomBackgroundActive provides settings.customBackground,
            ) {
                content(backdrop)
            }
        }
    }
}
