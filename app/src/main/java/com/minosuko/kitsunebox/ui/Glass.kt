package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ui.feice.mochi.list.MochiListColors
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme

/**
 * Marks the glass body mode (mochi's liquid-glass material): group/list containers render
 * translucent so what is behind them shows through. Enabled by the Liquid Glass setting, and also
 * while a custom background image is active (so the wallpaper shows through the cards).
 */
public val LocalMochiGlassBody: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/**
 * True while surfaces should render as **real liquid glass** (mochi's glass engine sampling the
 * shared backdrop). Enabled only by the Liquid Glass setting.
 */
public val LocalMochiLiquidGlassActive: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/**
 * True while the custom background image is active: screens must not paint opaque page backgrounds
 * (the wallpaper has to show through), and pushed sub-screens cover themselves opaquely so
 * transitions stay clean.
 */
public val LocalCustomBackgroundActive: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/**
 * The container tint for grouped cards: translucent in glass mode so the background shows through.
 */
@Composable
@ReadOnlyComposable
public fun glassContainerColor(): Color {
    val base = MochiDefaults.groupedContainer()
    return when {
        LocalMochiLiquidGlassActive.current -> base.copy(alpha = 0.55f).liftGlass()
        LocalMochiGlassBody.current -> base.copy(alpha = 0.62f)
        else -> base
    }
}

/** List colors: translucent containers in glass mode, plain otherwise. */
@Composable
public fun glassListColors(): MochiListColors {
    val d = MochiListDefaults.colors()
    if (!LocalMochiGlassBody.current) return d
    val alpha = if (LocalMochiLiquidGlassActive.current) 0.5f else 0.62f
    val container = if (LocalMochiLiquidGlassActive.current) d.container.copy(alpha = alpha).liftGlass() else d.container.copy(alpha = alpha)
    return MochiListColors(
        container = container,
        content = d.content,
        secondary = d.secondary,
        divider = d.divider,
        highlight = d.highlight,
        accent = d.accent,
        destructive = d.destructive,
        chevron = d.chevron,
    )
}

/**
 * List colors with a deliberately **lower container alpha** for tabs whose cards should read as
 * clear glass (Manage module tab): the wallpaper / page background shows through much more
 * strongly than the standard [glassListColors] fill, while text and divider colors stay untouched.
 * Applied regardless of the Liquid Glass setting so the tab keeps its airy look everywhere.
 */
@Composable
public fun glassListColorsLowAlpha(alpha: Float = 0.30f): MochiListColors {
    val d = glassListColors()
    return MochiListColors(
        container = d.container.copy(alpha = alpha),
        content = d.content,
        secondary = d.secondary,
        divider = d.divider,
        highlight = d.highlight,
        accent = d.accent,
        destructive = d.destructive,
        chevron = d.chevron,
    )
}

/** Lifts a translucent container toward white so it reads as frosted glass over dark wallpapers. */
private fun Color.liftGlass(): Color = Color(
    red = red + (1f - red) * 0.10f,
    green = green + (1f - green) * 0.10f,
    blue = blue + (1f - blue) * 0.10f,
    alpha = alpha,
)

/**
 * The page-background wash drawn on the app root while liquid glass is on (the custom background
 * image replaces it entirely).
 */
@Composable
@ReadOnlyComposable
public fun glassBackgroundBrush(): Brush? {
    if (!LocalMochiGlassBody.current) return null
    val scheme = MochiTheme.colorScheme
    return Brush.verticalGradient(
        0f to scheme.primary.copy(alpha = 0.28f),
        0.5f to scheme.tertiary.copy(alpha = 0.18f),
        1f to scheme.surface.copy(alpha = 0f),
    )
}

/**
 * A card surface with the **liquid-glass look**: translucent fill, a soft white sheen gradient and
 * a hairline highlight border while Liquid Glass is enabled; the plain tinted container otherwise.
 *
 * Deliberately self-drawn instead of using mochi's glass engine: its AGSL backdrop-sampling
 * pipeline crashes at draw time on some GPU drivers (Adreno 6xx), taking the whole tab down. This
 * fallback keeps the glass look with zero engine involvement.
 */
@Composable
public fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = MochiTheme.shapes.large,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    Box(
        modifier.glassSurfaceBackground(shape, glassContainerColor()),
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * Frosted-glass background modifiers while Liquid Glass is on (translucent container + white sheen
 * + hairline highlight); the plain fallback color otherwise. Shared by cards and pills so every
 * custom surface reads as the same material.
 */
@Composable
public fun Modifier.glassSurfaceBackground(shape: Shape, fallback: Color): Modifier =
    if (LocalMochiLiquidGlassActive.current) {
        this
            .background(glassContainerColor(), shape)
            .background(glassSheen(), shape)
            .border(1.dp, Color.White.copy(alpha = 0.28f), shape)
    } else {
        this.background(fallback, shape)
    }

/** Soft white sheen that gives translucent surfaces the glass read without any backdrop sampling. */
private fun glassSheen(): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.16f),
    0.5f to Color.White.copy(alpha = 0.05f),
    1f to Color.White.copy(alpha = 0.12f),
)

/**
 * Draws the frosted sheen + hairline highlight **over** a surface that already has its own
 * translucent container (mochi's list cards / sections): the sheen reads through their translucent
 * fill without touching their layout. No-op while Liquid Glass is off.
 */
@Composable
public fun Modifier.liquidGlassSheen(shape: Shape): Modifier {
    if (!LocalMochiLiquidGlassActive.current) return this
    return this.drawWithContent {
        drawContent()
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = when (outline) {
            is androidx.compose.ui.graphics.Outline.Generic -> outline.path
            is androidx.compose.ui.graphics.Outline.Rounded ->
                androidx.compose.ui.graphics.Path().apply { addRoundRect(outline.roundRect) }
            else -> androidx.compose.ui.graphics.Path().apply { addRect(outline.bounds) }
        }
        drawPath(path, glassSheen())
        drawPath(path, Color.White.copy(alpha = 0.22f), style = Stroke(1.dp.toPx()))
    }
}

/** Dp-corner convenience overload (e.g. mochi list cards' `SectionCorner`). */
@Composable
public fun Modifier.liquidGlassSheen(corner: Dp): Modifier =
    liquidGlassSheen(RoundedCornerShape(corner))
