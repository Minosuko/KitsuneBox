package com.minosuko.kitsunebox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.border
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

import com.minosuko.kitsunebox.data.AppSettings
import com.minosuko.kitsunebox.data.DarkMode
import com.minosuko.kitsunebox.data.GreenRating
import com.minosuko.kitsunebox.core.RkpBrand
import com.minosuko.kitsunebox.data.KeyboxItem
import com.minosuko.kitsunebox.data.KeyboxStatus
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.icons.MochiLucideIcon
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.shape.MochiCapsule
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import ui.feice.mochi.effect.glass.MochiGlassSurface

private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
private val dateTimeFormat = SimpleDateFormat("MM-dd HH:mm", Locale.US)
private val fileStampFormat = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)

/** Compact timestamp used in exported file names (second precision). */
fun fileStampSeconds(): String =
    synchronized(fileStampFormat) { fileStampFormat.format(Date()) }

/** Copies plain text to the system clipboard; returns false when the system rejects it. */
fun copyPlainText(context: Context, text: String): Boolean = runCatching {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    manager.setPrimaryClip(ClipData.newPlainText("KitsuneBox", text))
    true
}.getOrDefault(false)

/**
 * Writes XML bytes into the app-private export directory, then hands the file to the system share
 * sheet through FileProvider. The caller must pass a safe file name; the directory is registered
 * in res/xml/file_paths.xml.
 */
fun shareXmlFile(context: Context, bytes: ByteArray, fileName: String, chooserTitle: String): Boolean = runCatching {
    val dir = File(context.filesDir, "keybox-exports").apply { mkdirs() }
    val file = File(dir, fileName)
    file.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/xml"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(
        Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    true
}.getOrDefault(false)

fun formatDate(epochMillis: Long?): String {
    if (epochMillis == null || epochMillis <= 0) return tr("Unknown")
    return synchronized(dateFormat) { dateFormat.format(Date(epochMillis)) }
}

fun formatDateTime(epochMillis: Long?): String {
    if (epochMillis == null || epochMillis <= 0) return tr("Unknown")
    return synchronized(dateTimeFormat) { dateTimeFormat.format(Date(epochMillis)) }
}

fun relativeTime(epochMillis: Long?): String {
    if (epochMillis == null || epochMillis <= 0) return tr("Unknown")
    val diff = System.currentTimeMillis() - epochMillis
    val minutes = diff / 60_000
    return when {
        minutes < 1 -> tr("Just now")
        minutes < 60 -> tr("{0} minutes ago", minutes)
        minutes < 60 * 24 -> tr("{0} hours ago", minutes / 60)
        minutes < 60 * 24 * 30 -> tr("{0} days ago", minutes / (60 * 24))
        else -> formatDate(epochMillis)
    }
}

/**
 * Pull-to-refresh for pages whose content is shorter than the screen: Mochi's own refresh reads the
 * overscroll effect, which never engages when the list cannot scroll. This container takes the drag
 * over in exactly that case; long pages keep using the library behaviour (pass null to the scaffold).
 */
@Composable
fun ShortContentPullRefresh(
    enabled: Boolean,
    refreshing: Boolean,
    onRefresh: suspend () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val triggerPx = with(density) { 88.dp.toPx() }
    val holdPx = with(density) { 52.dp.toPx() }
    val maxPx = with(density) { 180.dp.toPx() }
    val slopPx = with(density) { 10.dp.toPx() }
    val pullState = remember { mutableFloatStateOf(0f) }

    // Paint the page background behind the content: otherwise the translated page uncovers the
    // window's white background and the pull looks like a torn sheet. With the custom background
    // active the wallpaper shows through here instead (no white wash, no opaque page color).
    val custom = LocalCustomBackgroundActive.current
    val bgBrush = glassBackgroundBrush()
    Box(
        modifier
            .fillMaxSize()
            .then(
                if (bgBrush != null && !custom) Modifier.background(bgBrush)
                else Modifier,
            )
            .then(
                if (!custom) Modifier.background(MochiDefaults.groupedBackground())
                else Modifier,
            ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // Use offset rather than graphicsLayer: the latter would pack the whole page into an off-screen layer,
                // and every frame during long-list scrolling would require re-record + compositing, the main cause of stutter when scrolling diagnostics/key store.
                .offset { IntOffset(0, pullState.floatValue.roundToInt()) }
                .pointerInput(enabled, refreshing) {
                    if (!enabled || refreshing) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var pulling = false
                        var dySum = 0f
                        var lastY = down.position.y
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (pullState.floatValue >= triggerPx) {
                                    scope.launch {
                                        Animatable(pullState.floatValue).animateTo(
                                            holdPx,
                                            spring(stiffness = Spring.StiffnessMediumLow),
                                        ) { pullState.floatValue = value }
                                        onRefresh()
                                        Animatable(pullState.floatValue).animateTo(
                                            0f,
                                            spring(stiffness = Spring.StiffnessMediumLow),
                                        ) { pullState.floatValue = value }
                                    }
                                } else {
                                    scope.launch {
                                        Animatable(pullState.floatValue).animateTo(0f, spring()) {
                                            pullState.floatValue = value
                                        }
                                    }
                                }
                                break
                            }
                            dySum += change.position.y - lastY
                            lastY = change.position.y
                            if (!pulling) {
                                pulling = change.position.y - down.position.y > slopPx
                            }
                            if (pulling) {
                                pullState.floatValue = (dySum * 0.55f).coerceIn(0f, maxPx)
                                change.consume()
                            }
                        }
                    }
                },
        ) {
            // content does not read pullState, so dragging does not repaint the whole page because of a parent recomposition.
            content()
        }

        // The indicator is its own composable; only it subscribes to pullState. This is the key to the home page's pull-to-refresh not stuttering.
        PullRefreshIndicator(pullState = pullState, refreshing = refreshing, triggerPx = triggerPx)
    }
}

@Composable
private fun BoxScope.PullRefreshIndicator(
    pullState: androidx.compose.runtime.MutableFloatState,
    refreshing: Boolean,
    triggerPx: Float,
) {
    val pull = pullState.floatValue
    if (pull <= 1f) return
    val density = LocalDensity.current
    Box(
        Modifier
            .align(Alignment.TopCenter)
            // Keep the spinner below the status bar / camera cutout: it belongs to the gap
            // that opens between the system bar and the pulled-down page.
            .statusBarsPadding()
            .offset(y = with(density) { (pull / 2f).toDp() } - 12.dp),
    ) {
        // iOS-style spokes: as you pull, they appear one by one according to progress; while refreshing they spin on their own.
        MochiActivityIndicator(
            size = 24.dp,
            reveal = if (refreshing) null else ({ (pull / triggerPx).coerceIn(0f, 1f) }),
        )
    }
}

@Composable
fun KitsuneProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val scheme = MochiTheme.colorScheme
    Box(
        modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(scheme.surfaceVariant),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .clip(RoundedCornerShape(4.dp))
                .background(scheme.primary),
        )
    }
}

/**
 * Status pill. Visually identical to [MochiListStatusChip], but it does **not** use concentric rounded corners —
 * that variant reads the parent card coordinates every frame, and a dozen pills per screen in a long list would make scrolling drop frames.
 */
@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    /** Compact variant: smaller font and padding, for module labels in dense lists. */
    compact: Boolean = false,
) {
    // While Liquid Glass is on the pill gets a glassy sheen + hairline highlight over its semantic
    // color. The mochi glass engine is intentionally NOT used here (it crashes at draw time on
    // some GPU drivers); compact pills in dense lists keep the plain tint.
    val glassActive = LocalMochiLiquidGlassActive.current && !compact
    val pillModifier = if (glassActive) {
        modifier
            .background(containerColor.copy(alpha = 0.78f), MochiCapsule)
            .border(1.dp, Color.White.copy(alpha = 0.3f), MochiCapsule)
    } else {
        modifier.background(containerColor, MochiCapsule)
    }
    Box(
        pillModifier.padding(
            horizontal = if (compact) 6.dp else 8.dp,
            vertical = if (compact) 1.dp else 3.dp,
        ),
    ) {
        PillText(text, compact, contentColor)
    }
}

@Composable
private fun PillText(text: String, compact: Boolean, contentColor: Color) {
    Text(
        text = text,
        style = if (compact) {
            MochiTheme.textStyles.labelSmall.copy(fontWeight = FontWeight.SemiBold)
        } else {
            MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold)
        },
        color = contentColor,
        maxLines = 1,
    )
}

/** Top-bar refresh action: spinner while loading, rotate icon when idle. */
@Composable
fun BarRefreshGlyph(loading: Boolean, contentDescription: String) {
    if (loading) {
        MochiActivityIndicator(size = 18.dp)
    } else {
        MochiLucideIcon("rotate-cw", contentDescription = contentDescription)
    }
}

/** RKP device-source pill: English brand name + fixed brand logo color, theme-independent. */
@Composable
fun RkpBrandPill(
    brand: RkpBrand,
    modifier: Modifier = Modifier,
    /** Compact variant: used when the pill sits after a list row title. */
    compact: Boolean = false,
) {
    val accent = Color(brand.color)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.16f))
            .padding(
                horizontal = if (compact) 6.dp else 8.dp,
                vertical = if (compact) 1.dp else 3.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = brand.name,
            style = if (compact) {
                MochiTheme.textStyles.labelSmall.copy(fontWeight = FontWeight.SemiBold)
            } else {
                MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold)
            },
            color = accent,
            maxLines = 1,
        )
    }
}

@Composable
fun GreenChip(rating: GreenRating) {
    val scheme = MochiTheme.colorScheme
    when (rating) {
        GreenRating.THREE_GREEN -> StatusPill(tr("Triple green"), scheme.primaryContainer, scheme.onPrimaryContainer)
        GreenRating.NOT_THREE -> StatusPill(tr("Not triple green"), scheme.secondaryContainer, scheme.onSecondaryContainer)
        GreenRating.UNVERIFIED -> StatusPill(tr("Triple green unverified"), scheme.surfaceVariant, scheme.onSurfaceVariant)
    }
}

@Composable
fun StatusChip(item: KeyboxItem) {
    val scheme = MochiTheme.colorScheme
    when (item.status) {
        KeyboxStatus.USABLE -> StatusPill(item.statusLabel, scheme.primaryContainer, scheme.onPrimaryContainer)
        KeyboxStatus.EXPIRED -> StatusPill(item.statusLabel, scheme.errorContainer, scheme.onErrorContainer)
        KeyboxStatus.REVOKED -> StatusPill(item.statusLabel, scheme.error, scheme.onError)
        KeyboxStatus.UNKNOWN -> StatusPill(item.statusLabel, scheme.surfaceVariant, scheme.onSurfaceVariant)
    }
}

fun shortPath(path: String, max: Int = 38): String =
    if (path.length <= max) path else "…" + path.takeLast(max - 1)

/**
 * A tap handler that is resilient inside scrolling containers: it does not rely on the list
 * having fully settled, so a single tap after scrolling still opens the target.
 */
fun Modifier.singleTap(onClick: () -> Unit): Modifier =
    pointerInput(onClick) {
        detectTapGestures { onClick() }
    }

/** Formats a module.prop version for display, avoiding a doubled leading `v` when it already has one. */
fun versionLabel(version: String?): String? {
    val raw = version?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val stripped = raw.trimStart('v', 'V')
    return if (stripped.isEmpty()) raw else "v$stripped"
}

fun formatBytes(bytes: Long?): String {
    if (bytes == null || bytes <= 0) return "-"
    return when {
        bytes < 1024 -> "${bytes}B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
    }
}

/**
 * Expiry timeline: a gradient remaining bar plus a seconds-level countdown.
 *
 * A full bar is 30 days; under 14 days turns orange, under 7 days turns red, and once expired the
 * whole bar uses the error color and shows "Expired". MochiLinearGauge is not used because it
 * forces the integer value on screen, which is meaningless for a countdown.
 */
@Composable
fun ExpiryGauge(expiresAt: Long, nowMs: Long, modifier: Modifier = Modifier) {
    val remaining = expiresAt - nowMs
    val expired = remaining <= 0
    val days = (remaining / 86_400_000L).coerceAtLeast(0)
    val hours = ((remaining % 86_400_000L) / 3_600_000L).coerceAtLeast(0)
    val minutes = ((remaining % 3_600_000L) / 60_000L).coerceAtLeast(0)
    val seconds = ((remaining % 60_000L) / 1_000L).coerceAtLeast(0)
    val fraction = (remaining.toFloat() / (30f * 86_400_000f)).coerceIn(0f, 1f)
    val scheme = MochiTheme.colorScheme
    val color = when {
        expired -> scheme.error
        remaining < 7L * 86_400_000L -> scheme.error
        remaining < 14L * 86_400_000L -> Color(0xFFE8A33D)
        else -> scheme.primary
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Box(
            Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(scheme.surfaceVariant),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(color.copy(alpha = 0.55f), color),
                        ),
                    ),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = if (expired) {
                tr("Expired")
            } else {
                tr("Remaining {0}d {1}", days, String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds))
            },
            style = MochiTheme.textStyles.footnote,
            color = color,
        )
    }
}
