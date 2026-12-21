package com.minosuko.kitsunebox.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.minosuko.kitsunebox.data.AppSettings
import com.minosuko.kitsunebox.data.AppearanceStyle
import com.minosuko.kitsunebox.data.DarkMode
import com.minosuko.kitsunebox.data.PaletteAlgorithm
import com.minosuko.kitsunebox.data.TopBarStyle
import ui.feice.mochi.anim.LocalMochiReduceMotion
import ui.feice.mochi.effect.glass.MochiBackdrop
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import ui.feice.mochi.effect.glass.rememberMochiBackdrop
import ui.feice.mochi.ios.IosPalette
import ui.feice.mochi.ios.LocalIosPalette
import ui.feice.mochi.ios.iosColorScheme
import ui.feice.mochi.ios.iosControlPalette
import ui.feice.mochi.nothing.nothingColorScheme
import ui.feice.mochi.nothing.nothingControlPalette
import ui.feice.mochi.theme.LocalMochiControlPalette
import ui.feice.mochi.theme.MochiColorScheme
import ui.feice.mochi.theme.MochiGlass
import ui.feice.mochi.theme.MochiGlassDefaults
import ui.feice.mochi.theme.MochiGlassStyle
import ui.feice.mochi.theme.MochiGraphics
import ui.feice.mochi.theme.MochiMaterials
import ui.feice.mochi.theme.MochiScrollEdge
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.MochiTopBarStyle
import ui.feice.mochi.theme.PaletteStyle
import ui.feice.mochi.theme.ThemeController
import ui.feice.mochi.theme.ColorSchemeMode
import ui.feice.mochi.theme.animateMochiColorScheme
import ui.feice.mochi.theme.defaultTextStyles
import ui.feice.mochi.theme.mochiGlassMaterials
import ui.feice.mochi.theme.withSerifDisplay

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
    val palette = when (settings.paletteAlgorithm) {
        PaletteAlgorithm.TONAL -> PaletteStyle.TonalSpot
        PaletteAlgorithm.EXPRESSIVE -> PaletteStyle.Expressive
        PaletteAlgorithm.VIBRANT -> PaletteStyle.Vibrant
        PaletteAlgorithm.NEUTRAL -> PaletteStyle.Neutral
    }
    val controller = remember { ThemeController(colorSchemeMode = mode, paletteStyle = palette) }
    val defaultKeyColor = remember(controller) { controller.keyColor }
    LaunchedEffect(mode, settings.keyColor, palette) {
        controller.colorSchemeMode = mode
        controller.keyColor = settings.keyColor?.let { Color(it) } ?: defaultKeyColor
        controller.paletteStyle = palette
    }

    val glassActive = settings.liquidGlass && !settings.powerSaver
    val legacyGlass = glassActive && !settings.glassBlurOnly && settings.legacyFullLiquidGlass &&
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
    LaunchedEffect(legacyGlass) { MochiGraphics.legacyFullLiquidGlass = legacyGlass }
    val topBar = when (if (settings.powerSaver) TopBarStyle.SOLID_FADE else settings.topBarStyle) {
        TopBarStyle.GRADIENT_BLUR -> MochiTopBarStyle.GradientBlur
        TopBarStyle.FROSTED -> MochiTopBarStyle.Frosted
        TopBarStyle.SOLID_FADE -> MochiTopBarStyle.SolidFade
        TopBarStyle.TRANSLUCENT_FADE -> MochiTopBarStyle.TranslucentFade
    }
    val materials = remember(glassActive, settings.glassBlurOnly, topBar) {
        val edge = MochiScrollEdge.of(topBar)
        when {
            !glassActive -> MochiMaterials(scrollEdge = edge)
            settings.glassBlurOnly -> mochiGlassMaterials(
                glass = MochiGlass(style = MochiGlassStyle.Frosted),
                scrollEdge = edge,
            )
            else -> mochiGlassMaterials(glass = MochiGlassDefaults.Regular, scrollEdge = edge)
        }
    }

    val mochiScheme = controller.colorScheme(isDark)
    val baseScheme = when (settings.appearanceStyle) {
        AppearanceStyle.MOCHI -> mochiScheme
        AppearanceStyle.NOTHING -> nothingColorScheme(isDark)
        AppearanceStyle.IOS -> iosColorScheme(isDark)
    }
    val controls = when (settings.appearanceStyle) {
        AppearanceStyle.MOCHI -> null
        AppearanceStyle.NOTHING -> nothingControlPalette(isDark)
        AppearanceStyle.IOS -> iosControlPalette(isDark)
    }
    val textStyles = remember(settings.serifTitles) {
        defaultTextStyles().let { if (settings.serifTitles) it.withSerifDisplay() else it }
    }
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
    var lastDark by remember { mutableStateOf(isDark) }
    val shadeChanged = lastDark != isDark
    SideEffect {
        ActiveMochiTheme.scheme = contentScheme
        ActiveMochiTheme.isDark = isDark
        lastDark = isDark
    }
    val reduceMotion = settings.reduceMotion || settings.powerSaver
    CompositionLocalProvider(
        LocalMochiControlPalette provides controls,
        LocalIosPalette provides IosPalette.of(isDark),
        LocalMochiReduceMotion provides if (reduceMotion) true else null,
    ) {
        MochiTheme(
            colors = animateMochiColorScheme(contentScheme, animate = !shadeChanged && !reduceMotion),
            materials = materials,
            textStyles = textStyles,
        ) {
            val density = LocalDensity.current
            val backdrop = if (glassActive) rememberMochiBackdrop() else null
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, density.fontScale * settings.textScale),
                LocalMochiBackdrop provides backdrop,
                LocalMochiGlassBody provides (glassActive || settings.customBackground),
                LocalMochiLiquidGlassActive provides glassActive,
                LocalCustomBackgroundActive provides settings.customBackground,
            ) {
                content(backdrop)
            }
        }
    }
}
