package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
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
 * True while the app's custom surfaces should draw their Liquid Glass tint and highlights.
 */
public val LocalMochiLiquidGlassActive: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/**
 * True while the custom background image is active: screens must not paint opaque page backgrounds
 * (the wallpaper has to show through), and pushed sub-screens cover themselves opaquely so
 * transitions stay clean.
 */
public val LocalCustomBackgroundActive: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/** True when the active color scheme is dark; used to tune the glass highlights. */
@Composable
@ReadOnlyComposable
private fun glassIsDark(): Boolean = MochiTheme.colorScheme.background.luminance() < 0.5f

/**
 * The container tint for grouped cards: translucent in glass mode so the background shows through.
 */
@Composable
@ReadOnlyComposable
public fun glassContainerColor(): Color {
    val base = MochiDefaults.groupedContainer()
    val dark = glassIsDark()
    return when {
        LocalMochiLiquidGlassActive.current ->
            base.copy(alpha = if (dark) 0.66f else 0.70f).liftGlass(if (dark) 0.12f else 0.06f)
        LocalMochiGlassBody.current -> base.copy(alpha = if (dark) 0.58f else 0.62f)
        else -> base
    }
}

/**
 * A translucent grouped container regardless of whether Liquid Glass is enabled. Dark themes get a
 * slightly stronger lift so cards keep their edges over a black wallpaper.
 */
@Composable
@ReadOnlyComposable
public fun glassContainerColorLowAlpha(alpha: Float = 0.30f): Color {
    val base = glassContainerColor().copy(alpha = alpha)
    return if (glassIsDark()) base.liftGlass(0.14f) else base
}

/** List colors: translucent containers in glass mode, plain otherwise. */
@Composable
public fun glassListColors(): MochiListColors {
    val d = MochiListDefaults.colors()
    if (!LocalMochiGlassBody.current) return d
    return MochiListColors(
        container = glassContainerColor(),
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
        container = glassContainerColorLowAlpha(alpha),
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
private fun Color.liftGlass(amount: Float = 0.10f): Color = Color(
    red = red + (1f - red) * amount,
    green = green + (1f - green) * amount,
    blue = blue + (1f - blue) * amount,
    alpha = alpha,
)

/**
 * The page-background wash drawn on the app root while liquid glass is on (the custom background
 * image replaces it entirely).
 */
@Composable
public fun glassBackgroundBrush(): Brush? {
    if (!LocalMochiGlassBody.current) return null
    val scheme = MochiTheme.colorScheme
    val dark = glassIsDark()
    return remember(scheme, dark) {
        Brush.verticalGradient(
            0f to scheme.primary.copy(alpha = if (dark) 0.34f else 0.28f),
            0.5f to scheme.tertiary.copy(alpha = if (dark) 0.22f else 0.18f),
            1f to scheme.surface.copy(alpha = 0f),
        )
    }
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
    content: @Composable BoxScope.() -> Unit,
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
        drawGlass(shape, glassIsDark(), glassContainerColor())
    } else {
        this.background(fallback, shape)
    }

private fun Modifier.drawGlass(shape: Shape, dark: Boolean, fill: Color? = null): Modifier =
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        fun highlight(alpha: Float): Color {
            val white = Color.White.copy(alpha = alpha)
            return if (fill == null) white else white.compositeOver(fill)
        }
        // Bake the translucent tint into the sheen stops so a surface needs just one fill.
        val sheen = if (dark) {
            Brush.verticalGradient(
                0f to highlight(0.18f),
                0.35f to highlight(0.045f),
                1f to highlight(0.015f),
            )
        } else {
            Brush.verticalGradient(
                0f to highlight(0.24f),
                0.4f to highlight(0.075f),
                1f to highlight(0.025f),
            )
        }
        val edge = Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.32f else 0.55f),
            1f to Color.White.copy(alpha = if (dark) 0.08f else 0.18f),
        )
        val stroke = Stroke(1.dp.toPx())
        onDrawWithContent {
            if (fill == null) drawContent()
            drawOutline(outline, sheen)
            drawOutline(outline, edge, style = stroke)
            if (fill != null) drawContent()
        }
    }

/**
 * Draws the frosted sheen + hairline highlight **over** a surface that already has its own
 * translucent container (mochi's list cards / sections): the sheen reads through their translucent
 * fill without touching their layout. No-op while Liquid Glass is off.
 */
@Composable
public fun Modifier.liquidGlassSheen(shape: Shape): Modifier {
    if (!LocalMochiLiquidGlassActive.current) return this
    return drawGlass(shape, glassIsDark())
}

/** Dp-corner convenience overload (e.g. mochi list cards' `SectionCorner`). */
@Composable
public fun Modifier.liquidGlassSheen(corner: Dp): Modifier =
    liquidGlassSheen(RoundedCornerShape(corner))
