package com.minosuko.kitsunebox.ui

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.AttestationVerdict
import com.minosuko.kitsunebox.core.ModuleVariant
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.elastic.mochiPressDeform
import ui.feice.mochi.effect.glow.mochiPressGlow
import ui.feice.mochi.effect.glow.rememberMochiGlowState
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.navigation.mochiNavSource
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme
import com.minosuko.kitsunebox.i18n.tr
import java.util.Locale
import kotlin.math.roundToInt

// Keep in sync with nav.push(..., from = ...) in KitsuneBoxApp, used for the open transition.
private const val SourceDevice = "home/device"
private const val SourceEnvironment = "home/environment"
private const val SourceModule = "home/module"
private const val SourceCurrentKeybox = "home/current-keybox"
private const val SourceDiagnostics = "home/diagnostics"
private const val SourceAttestation = "home/attestation"
private const val SourceRkp = "home/rkp"
private const val SourceModuleUpdates = "home/module-updates"
private const val SourceDexopt = "home/dexopt"
private const val SourcePif = "home/pif"

/** Fixed state colors: independent of the active theme so the ring, percentage and chips never change color. */
private val StateGreen = Color(0xFF239A68)
private val StateAmber = Color(0xFFCE912B)
private val StateRed = Color(0xFFD65050)
private const val DayMillis = 86_400_000L

@Composable
fun HomeScreen(
    state: AppState,
    viewModel: AppViewModel,
    onOpenDevice: () -> Unit,
    onOpenEnvironment: () -> Unit,
    onOpenModule: () -> Unit,
    onOpenCurrentKeybox: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAttestation: () -> Unit,
    onOpenRkp: () -> Unit,
    onOpenModuleUpdates: () -> Unit,
    onOpenDexopt: () -> Unit,
    onOpenPif: () -> Unit,
) {
    val root = state.root
    val scheme = MochiTheme.colorScheme
    val listState = rememberLazyListState()
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollForward || listState.canScrollBackward }
    }
    val libraryRefresh: (suspend () -> Unit)? = if (canScroll) ({ viewModel.refreshAll() }) else null

    ShortContentPullRefresh(
        enabled = !canScroll,
        refreshing = state.rootChecking,
        onRefresh = { viewModel.refreshAll() },
    ) {
    MochiLazyLargeTitleScaffold(
        title = "KitsuneBox",
        subtitle = tr("A small toolbox for rooted devices"),
        actions = {
            MochiBarGroup(navId = "home.actions") {
                MochiBarGroupItem(
                    onClick = { viewModel.refreshRoot() },
                    navId = "home.actions",
                    contentKey = "refresh",
                ) {
                    BarRefreshGlyph(
                        loading = state.rootChecking,
                        contentDescription = tr("Check again"),
                    )
                }
            }
        },
        onRefresh = libraryRefresh,
        listState = listState,
    ) {
        // Top card: device info (section 1) + root status (section 2). Tapping the device
        // section opens the Device page; tapping the root section opens Environment.
        item(key = "device-root-card") {
            HomeDeviceRootCard(
                state = state,
                onOpenDevice = onOpenDevice,
                onOpenEnvironment = onOpenEnvironment,
            )
        }

        // Second card: current keybox and Tricky Store module runtime combined into one section,
        // with the animated expiry ring and a lifetime bar underneath. Tapping opens the module page.
        item(key = "keybox-ts-card") {
            HomeKeyboxModuleCard(
                state = state,
                onClick = onOpenCurrentKeybox,
            )
        }

        // Updates + Key Check.
        item(key = "grid-update-check") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val updateCount = state.moduleUpdates.items.count { it.hasUpdate } +
                    if (state.appUpdate.available) 1 else 0
                HomeGridCard(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    title = tr("Update"),
                    icon = "cloud-download",
                    iconContainer = scheme.primaryContainer,
                    iconContent = scheme.onPrimaryContainer,
                    sourceKey = SourceModuleUpdates,
                    badge = updateCount.takeIf { it > 0 }?.toString(),
                    onClick = onOpenModuleUpdates,
                )
                val attestation = state.attestation
                HomeGridCard(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    title = tr("Key Check"),
                    summary = when {
                        state.attestationRunning -> tr("Checking…")
                        attestation == null -> tr("Not checked · tap to start")
                        attestation.valid -> tr("Last check valid")
                        else -> tr("Last check failed")
                    },
                    icon = "shield-check",
                    iconContainer = scheme.primaryContainer,
                    iconContent = scheme.onPrimaryContainer,
                    sourceKey = SourceAttestation,
                    badge = when {
                        state.attestationRunning -> tr("Checking")
                        attestation == null -> tr("Not checked")
                        attestation.valid -> tr("Valid")
                        attestation.verdict == AttestationVerdict.UNVERIFIED -> tr("Not verified")
                        else -> tr("Invalid")
                    },
                    badgeContainer = when {
                        state.attestationRunning || attestation == null -> scheme.surfaceVariant
                        attestation.valid -> scheme.primaryContainer
                        attestation.verdict == AttestationVerdict.UNVERIFIED -> scheme.surfaceVariant
                        else -> scheme.errorContainer
                    },
                    badgeContent = when {
                        state.attestationRunning || attestation == null -> scheme.onSurfaceVariant
                        attestation.valid -> scheme.onPrimaryContainer
                        attestation.verdict == AttestationVerdict.UNVERIFIED -> scheme.onSurfaceVariant
                        else -> scheme.onErrorContainer
                    },
                    action = {
                        MochiButton(
                            onClick = { viewModel.runAttestation() },
                            style = MochiButtonStyle.Tonal,
                            enabled = !state.attestationRunning,
                        ) {
                            Text(
                                when {
                                    state.attestationRunning -> tr("Checking…")
                                    attestation == null -> tr("Check")
                                    else -> tr("Check again")
                                },
                            )
                        }
                    },
                    onClick = onOpenAttestation,
                )
            }
        }

        // Play Integrity Fix: separate from Tricky Store because both the module and its
        // configuration file are managed here rather than through the keybox pages.
        item(key = "pif-card") {
            val pif = state.pif
            val primary = pif.scan?.variants?.firstOrNull()
            HomeGridCard(
                modifier = Modifier.fillMaxWidth(),
                title = primary?.kind?.let(::variantName) ?: tr("Play Integrity Fix"),
                icon = "fingerprint-pattern",
                iconContainer = scheme.secondaryContainer,
                iconContent = scheme.onSecondaryContainer,
                sourceKey = SourcePif,
                badge = when {
                    pif.scanning -> tr("Scanning")
                    primary == null -> null
                    pif.scan.activePath != null -> tr("Recognized")
                    else -> tr("No config")
                },
                badgeContainer = when {
                    primary != null && pif.scan.activePath != null -> scheme.primaryContainer
                    else -> scheme.surfaceVariant
                },
                badgeContent = when {
                    primary != null && pif.scan.activePath != null -> scheme.onPrimaryContainer
                    else -> scheme.onSurfaceVariant
                },
                onClick = onOpenPif,
            )
        }

        // Experimental device RKP keybox self-signing.
        item(key = "rkp-card") {
            HomeGridCard(
                modifier = Modifier.fillMaxWidth(),
                title = tr("Keybox self-sign (experimental)"),
                summary = tr("Generate keybox with device RKP"),
                icon = "file-key",
                iconContainer = scheme.primaryContainer,
                iconContent = scheme.onPrimaryContainer,
                sourceKey = SourceRkp,
                onClick = onOpenRkp,
            )
        }

        // Tools: dex2oat compile + diagnostics.
        item(key = "grid-tools") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeGridCard(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    title = tr("dex2oat Compile"),
                    icon = "zap",
                    iconContainer = scheme.primaryContainer,
                    iconContent = scheme.onPrimaryContainer,
                    sourceKey = SourceDexopt,
                    onClick = onOpenDexopt,
                )
                HomeGridCard(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    title = tr("Diagnostics"),
                    icon = "file-text",
                    iconContainer = scheme.primaryContainer,
                    iconContent = scheme.onPrimaryContainer,
                    sourceKey = SourceDiagnostics,
                    onClick = onOpenDiagnostics,
                )
            }
        }

        // Developer switches as one full-width tile.
        item(key = "developer-card") {
            HomeDeveloperTile(state, viewModel)
        }

        // Leave room at the bottom for the bottom-bar height plus extra spacing, so the last row of cards does not overlap the bottom tab bar.
        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 28.dp))
        }
    }
    }
}

/** Rounded card shape shared by every Home tile; matches the mochi 2.9 section corner. */
@Composable
private fun rememberCardShape(): Shape {
    val corner = MochiListDefaults.SectionCorner
    return remember(corner) { MochiRoundedRectangle(corner) }
}

/**
 * Top card combining the device information (upper section) and the root status (lower section).
 * Tapping the device section opens the Device subtab; tapping the root section opens Environment.
 */
@Composable
private fun HomeDeviceRootCard(
    state: AppState,
    onOpenDevice: () -> Unit,
    onOpenEnvironment: () -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val root = state.root
    val checking = state.rootChecking
    val granted = root?.granted == true
    val corner = MochiListDefaults.SectionCorner
    val shape = rememberCardShape()
    val background = glassContainerColor()
    val glow = rememberMochiGlowState()
    val deviceName = remember {
        val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        if (maker.isBlank()) Build.MODEL else "$maker ${Build.MODEL}"
    }
    val kernel = System.getProperty("os.version")?.takeIf { it.isNotBlank() } ?: "—"

    val rootSubtitle = when {
        checking -> tr("Requesting authorization from the Root manager…")
        granted -> root.uid ?: tr("Obtained root shell")
        root == null -> tr("Not checked yet")
        else -> root.message ?: tr("Not authorized")
    }
    val rootPillText = when {
        checking -> tr("Checking")
        granted -> tr("Authorized")
        else -> tr("Not authorized")
    }
    val rootDot = when {
        checking -> scheme.onSurfaceVariant.copy(alpha = 0.35f)
        granted -> StateGreen
        else -> StateRed
    }
    val rootPillContainer = when {
        checking -> scheme.surfaceVariant
        granted -> StateGreen.copy(alpha = 0.16f)
        else -> StateRed.copy(alpha = 0.16f)
    }
    val rootPillContent = when {
        checking -> scheme.onSurfaceVariant
        granted -> StateGreen
        else -> StateRed
    }

    Column(
        Modifier
            .fillMaxWidth()
            .mochiNavSource(SourceDevice, corner, background)
            .mochiPressDeform()
            .homeTileSurface(shape)
            .mochiPressGlow(glow, shape),
    ) {
        // Section 1: device information.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .singleTap(onOpenDevice)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(scheme.primaryContainer, MochiTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                MochiLucideIcon(
                    "smartphone",
                    style = MochiIconStyle.Filled,
                    tint = scheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    tr("Device"),
                    style = textStyles.labelSmall,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                )
                Text(
                    deviceName,
                    style = textStyles.titleMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · $kernel",
                    style = textStyles.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            MochiLucideIcon(
                "chevron-right",
                tint = scheme.onSurfaceVariant,
                size = 18.dp,
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(1.dp)
                .background(scheme.surfaceVariant),
        )

        // Section 2: root status.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .singleTap(onOpenEnvironment)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .background(rootDot, CircleShape),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr("Root Status"),
                        style = textStyles.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusPill(
                        text = rootPillText,
                        containerColor = rootPillContainer,
                        contentColor = rootPillContent,
                    )
                }
                Text(
                    rootSubtitle,
                    style = textStyles.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            MochiLucideIcon(
                "chevron-right",
                tint = scheme.onSurfaceVariant,
                size = 18.dp,
            )
        }
    }
}

/**
 * Second card: current keybox + Tricky Store runtime state in one section.
 * The keybox half shows the animated expiry ring and countdown plus a lifetime bar underneath;
 * the module half shows the detected daemon state from [AppState.moduleLoad].
 */
@Composable
private fun HomeKeyboxModuleCard(
    state: AppState,
    onClick: () -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val root = state.root
    val granted = root?.granted == true
    val meta = state.currentMeta
    val rkpBrand = remember(meta?.rkpManufacturer) { meta?.rkpBrand }
    val expiry = meta?.earliestExpiry
    val loading = state.rootChecking || state.keyboxLoading
    val now by produceState(System.currentTimeMillis(), expiry, loading) {
        if (loading || expiry == null) return@produceState
        // This card only cares about days / thresholds / expiry: refresh on minute boundaries and
        // at the expiry instant. The second-precision countdown lives in HomeKeyboxCountdown.
        while (true) {
            val cur = System.currentTimeMillis()
            if (cur >= expiry) {
                value = cur
                break
            }
            val untilMinute = 60_000L - (cur % 60_000L)
            delay(minOf(untilMinute, expiry - cur).coerceAtLeast(16L))
            value = System.currentTimeMillis()
        }
    }
    val remaining = if (expiry != null) expiry - now else 0L
    val expired = expiry != null && remaining <= 0L
    val span = if (expiry != null) {
        val start = meta.earliestIssuedAt
        if (start != null && expiry > start) expiry - start else 30L * DayMillis
    } else {
        0L
    }
    val fraction = when {
        expiry == null -> null
        expired -> 0f
        span > 0L -> (remaining.toFloat() / span.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    val accent = when {
        expiry == null -> scheme.onSurfaceVariant.copy(alpha = 0.35f)
        expired || remaining < 7L * DayMillis -> StateRed
        remaining < 14L * DayMillis -> StateAmber
        else -> StateGreen
    }
    val pillText = when {
        expiry == null -> tr("Not read")
        expired -> tr("Expired")
        remaining < 7L * DayMillis -> tr("Urgent")
        remaining < 14L * DayMillis -> tr("Expiring soon")
        else -> tr("Sufficient")
    }
    val pillContainer = when {
        expiry == null -> scheme.surfaceVariant
        expired || remaining < 7L * DayMillis -> StateRed.copy(alpha = 0.16f)
        remaining < 14L * DayMillis -> StateAmber.copy(alpha = 0.16f)
        else -> StateGreen.copy(alpha = 0.16f)
    }
    val pillContent = when {
        expiry == null -> scheme.onSurfaceVariant
        expired || remaining < 7L * DayMillis -> StateRed
        remaining < 14L * DayMillis -> StateAmber
        else -> StateGreen
    }
    val keyboxSubtitle = when {
        loading -> ""
        !granted -> tr("Root permission required")
        expiry == null -> state.currentError ?: tr("No current keybox read")
        expired -> tr("Expired on {0}", formatDate(expiry))
        else -> tr("Expires {0}", formatDate(expiry))
    }
    val load = state.moduleLoad
    val tsName = if (load != null && (load.tsInstalled || load.tsRunning || load.tsVariant != ModuleVariant.UNKNOWN)) {
        load.tsLabel
    } else {
        state.scan?.module?.moduleName?.takeIf { it.isNotBlank() } ?: "Tricky Store"
    }
    val omkName = if (load != null && (load.omkInstalled || load.omkRunning || load.omkVariant != ModuleVariant.UNKNOWN)) {
        load.omkShortLabel
    } else {
        "OMK"
    }
    val moduleTitle = when {
        load?.tsInstalled == true && load.omkInstalled -> "$tsName + $omkName"
        load?.tsInstalled == true -> tsName
        load?.omkInstalled == true -> omkName
        load?.tsResidualConfig == true -> tr("Tricky Store · config only")
        else -> tsName
    }
    val moduleUnknown = load?.headline == tr("Status unknown")
    val modulePill = when {
        state.moduleLoadChecking -> tr("Checking")
        load == null -> tr("Not checked")
        moduleUnknown -> tr("Status unknown")
        load.conflict -> tr("Running conflict")
        load.tsRunningWhileDisabled || load.omkRunningWhileDisabled -> tr("Disabled")
        load.tsRunning || load.omkRunning -> tr("Running")
        !load.tsInstalled && !load.omkInstalled -> tr("Not installed")
        load.headline == tr("Incomplete install") -> tr("Incomplete install")
        !(load.tsEnabled || load.omkEnabled) -> tr("Disabled")
        else -> tr("Not running")
    }
    val moduleRunning = load?.tsRunning == true || load?.omkRunning == true
    val moduleError = !state.moduleLoadChecking && load != null && !moduleUnknown &&
        (load.conflict || (!load.tsInstalled && !load.omkInstalled) ||
            !(load.tsEnabled || load.omkEnabled) || load.bothEnabled ||
            load.tsIncomplete || load.omkIncomplete)
    val modulePillContainer = when {
        moduleError -> StateRed.copy(alpha = 0.16f)
        moduleRunning -> StateGreen.copy(alpha = 0.16f)
        else -> scheme.surfaceVariant
    }
    val modulePillContent = when {
        moduleError -> StateRed
        moduleRunning -> StateGreen
        else -> scheme.onSurfaceVariant
    }
    val moduleSubtitle = when {
        state.moduleLoadChecking -> tr("Checking module runtime state…")
        load == null -> tr("Not checked yet")
        load.pendingReboot -> buildString {
            append(load.detail)
            append(" · ")
            append(tr("Pending reboot"))
        }
        else -> load.detail
    }

    val corner = MochiListDefaults.SectionCorner
    val shape = rememberCardShape()
    val background = glassContainerColor()
    val glow = rememberMochiGlowState()

    Column(
        Modifier
            .fillMaxWidth()
            .mochiNavSource(SourceCurrentKeybox, corner, background)
            .mochiPressDeform()
            .homeTileSurface(shape)
            .mochiPressGlow(glow, shape)
            .singleTap(onClick)
            .padding(16.dp),
    ) {
        if (loading) {
            val pulse by rememberInfiniteTransition(label = "env-skeleton")
                .animateFloat(
                    initialValue = 0.45f,
                    targetValue = 0.95f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(820, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "env-skeleton-alpha",
                )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .alpha(pulse),
                ) {
                    SkeletonBar(52.dp, 8.dp)
                    Spacer(Modifier.height(9.dp))
                    SkeletonBar(128.dp, 16.dp)
                    Spacer(Modifier.height(8.dp))
                    SkeletonBar(92.dp, 10.dp)
                    Spacer(Modifier.height(14.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(scheme.surfaceVariant),
                    )
                    Spacer(Modifier.height(12.dp))
                    SkeletonBar(78.dp, 11.dp)
                    Spacer(Modifier.height(7.dp))
                    SkeletonBar(172.dp, 10.dp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    KeyboxExpiryRing(
                        fraction = null,
                        color = StateGreen,
                        loading = true,
                    )
                    Spacer(Modifier.height(6.dp))
                    SkeletonBar(30.dp, 8.dp)
                }
            }
        } else {
            // Current keybox section.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        tr("Current keybox"),
                        style = textStyles.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusPill(
                            text = pillText,
                            containerColor = pillContainer,
                            contentColor = pillContent,
                        )
                        if (rkpBrand != null) {
                            RkpBrandPill(brand = rkpBrand)
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        keyboxSubtitle,
                        style = textStyles.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    ExpiryBar(
                        fraction = fraction ?: 0f,
                        color = accent,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!loading && granted && expiry != null && !expired) {
                        Spacer(Modifier.height(5.dp))
                        HomeKeyboxCountdown(expiry = expiry, color = accent)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    KeyboxExpiryRing(
                        fraction = fraction,
                        color = accent,
                        loading = false,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("Validity"),
                        style = textStyles.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .height(1.dp)
                    .background(scheme.surfaceVariant),
            )

            // Tricky Store module section.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .background(scheme.primaryContainer, MochiTheme.shapes.medium),
                    contentAlignment = Alignment.Center,
                ) {
                    MochiLucideIcon(
                        "box",
                        style = MochiIconStyle.Filled,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            moduleTitle,
                            style = textStyles.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        StatusPill(
                            text = modulePill,
                            containerColor = modulePillContainer,
                            contentColor = modulePillContent,
                        )
                    }
                    Text(
                        moduleSubtitle,
                        style = textStyles.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                MochiLucideIcon(
                    "chevron-right",
                    tint = scheme.onSurfaceVariant,
                    size = 18.dp,
                )
            }
        }
    }
}

/**
 * Isolated second-precision countdown: only this line recomposes each second, so the rest of the
 * keybox / module card (ring, bar, title, snapshot) no longer recomposes every second. Stops at expiry.
 */
@Composable
private fun HomeKeyboxCountdown(expiry: Long, color: Color) {
    val textStyles = MochiTheme.textStyles
    val now by produceState(System.currentTimeMillis(), expiry) {
        while (true) {
            val cur = System.currentTimeMillis()
            if (cur >= expiry) {
                value = cur
                break
            }
            delay((1_000L - (cur % 1_000L) + 16L).coerceAtLeast(16L))
            value = System.currentTimeMillis()
        }
    }
    Text(
        formatCountdown(expiry - now),
        style = textStyles.bodySmall.copy(fontWeight = FontWeight.Medium),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Thin remaining-lifetime bar shown underneath the keybox info, animated like the ring. */
@Composable
private fun ExpiryBar(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(
            durationMillis = 950,
            easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f),
        ),
        label = "expiry-bar",
    )
    val scheme = MochiTheme.colorScheme
    Box(
        modifier
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(scheme.surfaceVariant),
    ) {
        Box(
            Modifier
                .fillMaxWidth(animated)
                .fillMaxHeight()
                .clip(RoundedCornerShape(3.dp))
                .background(color.copy(alpha = 0.85f)),
        )
    }
}

/**
 * 92dp ring: shows the remaining-validity percentage in the center.
 * While loading only the track is drawn; once the expiry is known the arc eases from 0 to the target.
 */
@Composable
private fun KeyboxExpiryRing(
    fraction: Float?,
    color: Color,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    val track = MochiTheme.colorScheme.surfaceVariant
    val animated = remember { Animatable(0f) }
    LaunchedEffect(fraction, loading) {
        when {
            loading -> animated.snapTo(0f)
            fraction != null -> animated.animateTo(
                targetValue = fraction.coerceIn(0f, 1f),
                animationSpec = tween(
                    durationMillis = 950,
                    easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f),
                ),
            )
            else -> animated.snapTo(0f)
        }
    }

    Box(
        modifier = modifier.size(92.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 8.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val topLeft = Offset(inset, inset)
            val strokeStyle = Stroke(width = stroke, cap = StrokeCap.Round)
            drawArc(
                color = track,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = strokeStyle,
            )
            if (!loading && fraction != null) {
                val shown = animated.value.coerceIn(0f, 1f)
                if (shown > 0.004f) {
                    drawArc(
                        color = color,
                        startAngle = -90f,
                        sweepAngle = 360f * shown,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = strokeStyle,
                    )
                }
            }
        }
        if (!loading && fraction != null) {
            Text(
                text = "${(animated.value.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                style = MochiTheme.textStyles.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = color,
            )
        }
    }
}

@Composable
private fun SkeletonBar(width: Dp, height: Dp) {
    Box(
        Modifier
            .width(width)
            .height(height)
            .clip(RoundedCornerShape(6.dp))
            .background(MochiTheme.colorScheme.surfaceVariant),
    )
}

private fun formatCountdown(remainingMs: Long): String {
    val totalSec = (remainingMs / 1000L).coerceAtLeast(0L)
    val days = totalSec / 86_400L
    val hours = (totalSec % 86_400L) / 3_600L
    val minutes = (totalSec % 3_600L) / 60L
    val seconds = totalSec % 60L
    val time = String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    return tr("Remaining {0}d {1}", days, time)
}

/** Card surface: local liquid-glass / AMOLED aware container, with a hairline border in plain mode. */
@Composable
private fun Modifier.homeTileSurface(shape: Shape): Modifier {
    val surface = glassSurfaceBackground(shape, glassContainerColor())
    return if (LocalMochiLiquidGlassActive.current) surface else {
        surface.border(1.dp, MochiTheme.colorScheme.onSurface.copy(alpha = 0.06f), shape)
    }
}

/** Bento tile: developer options and USB debugging switches, full width. */
@Composable
private fun HomeDeveloperTile(state: AppState, viewModel: AppViewModel) {
    val scheme = MochiTheme.colorScheme
    val granted = state.root?.granted == true
    val shape = rememberCardShape()
    Column(
        Modifier
            .fillMaxWidth()
            .homeTileSurface(shape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        HomeDeveloperRow(
            icon = "hard-hat",
            title = tr("Developer options"),
            status = when {
                !granted -> tr("Requires root")
                state.developer.enabled == null -> tr("Not checked yet")
                state.developer.enabled == true -> tr("Enabled")
                else -> tr("Disabled")
            },
            checked = state.developer.enabled == true,
            enabled = granted && !state.developer.busy && state.developer.enabled != null,
            onToggle = { viewModel.setDeveloperOptions(it) },
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(scheme.onSurface.copy(alpha = 0.06f)),
        )
        HomeDeveloperRow(
            icon = "bug",
            title = tr("USB debugging"),
            status = when {
                !granted -> tr("Requires root")
                state.developer.usbDebugging == null -> tr("Not checked yet")
                state.developer.usbDebugging == true -> tr("Enabled")
                else -> tr("Disabled")
            },
            checked = state.developer.usbDebugging == true,
            enabled = state.developer.enabled == true &&
                !state.developer.busy &&
                state.developer.usbDebugging != null,
            onToggle = { viewModel.setUsbDebugging(it) },
        )
    }
}

/** One switch row inside the developer tile. */
@Composable
private fun HomeDeveloperRow(
    icon: String,
    title: String,
    status: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .background(scheme.surfaceVariant.copy(alpha = 0.55f), MochiTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            MochiLucideIcon(icon, tint = scheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = textStyles.bodyLarge)
            Text(
                status,
                style = textStyles.footnote,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        MochiSwitch(checked = checked, onCheckedChange = onToggle, enabled = enabled)
    }
}

/** Main tool card, with an optional action inside the card's navigation target. */
@Composable
private fun HomeGridCard(
    modifier: Modifier,
    title: String,
    summary: String? = null,
    icon: String,
    iconContainer: Color,
    iconContent: Color,
    sourceKey: String,
    badge: String? = null,
    badgeContainer: Color? = null,
    badgeContent: Color? = null,
    action: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val corner = MochiListDefaults.SectionCorner
    val shape = rememberCardShape()
    val background = glassContainerColor()
    val glow = rememberMochiGlowState()

    Column(
        modifier
            .mochiNavSource(sourceKey, corner, background)
            .mochiPressDeform()
            .homeTileSurface(shape)
            .heightIn(min = 156.dp)
            .mochiPressGlow(glow, shape)
            .singleTap(onClick)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .background(iconContainer, MochiTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                MochiLucideIcon(
                    icon,
                    style = MochiIconStyle.Filled,
                    tint = iconContent,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            if (badge != null) {
                StatusPill(
                    text = badge,
                    containerColor = badgeContainer ?: scheme.primaryContainer,
                    contentColor = badgeContent ?: scheme.onPrimaryContainer,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = textStyles.titleMedium)
        if (summary != null) {
            Text(
                summary,
                style = textStyles.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = if (action == null) 2 else 1,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (action != null) {
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(8.dp))
            action()
        }
    }
}
