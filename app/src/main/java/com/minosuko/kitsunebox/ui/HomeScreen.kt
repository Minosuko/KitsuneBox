package com.minosuko.kitsunebox.ui

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.AttestationVerdict
import com.minosuko.kitsunebox.core.DiagLog
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.navigation.mochiNavSource
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.theme.MochiTheme

// Keep in sync with nav.push(..., from = ...) in KitsuneBoxApp, used for the open transition.
private const val SourceEnvironment = "home/environment"
private const val SourceModule = "home/module"
private const val SourceCurrentKeybox = "home/current-keybox"
private const val SourceDiagnostics = "home/diagnostics"
private const val SourceAttestation = "home/attestation"
private const val SourceModuleUpdates = "home/module-updates"
private const val SourceDexopt = "home/dexopt"

@Composable
fun HomeScreen(
    state: AppState,
    viewModel: AppViewModel,
    onOpenEnvironment: () -> Unit,
    onOpenModule: () -> Unit,
    onOpenCurrentKeybox: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAttestation: () -> Unit,
    onOpenModuleUpdates: () -> Unit,
    onOpenDexopt: () -> Unit,
) {
    val root = state.root
    val module = state.scan?.module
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
                    // Only start the infinite animation while checking; when idle, no per-frame recomposition is produced.
                    if (state.rootChecking) {
                        val spin = rememberInfiniteTransition(label = "refresh")
                        val angle = spin.animateFloat(
                            initialValue = 0f,
                            targetValue = 360f,
                            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
                            label = "refresh-angle",
                        )
                        MochiIonicon(
                            "refresh",
                            contentDescription = tr("Check again"),
                            modifier = Modifier.graphicsLayer { rotationZ = angle.value },
                        )
                    } else {
                        MochiIonicon("refresh", contentDescription = tr("Check again"))
                    }
                }
            }
        },
        onRefresh = libraryRefresh,
        listState = listState,
    ) {
        // Combined status hero: root permission and the current keybox lifetime in one card.
        // Two click targets: the Root Status row opens the environment page, the keybox section
        // opens the Tricky Store module page.
        item(key = "status-hero") {
            HomeStatusCard(
                checking = state.rootChecking,
                granted = root?.granted == true,
                subtitle = when {
                    state.rootChecking -> tr("Requesting authorization from the Root manager…")
                    root?.granted == true -> root.manager.ifBlank { tr("Obtained root shell") }
                    else -> root?.message ?: tr("Not checked yet")
                },
                expiry = state.currentMeta?.earliestExpiry,
                onClick = onOpenEnvironment,
                onOpenModule = onOpenCurrentKeybox,
            )
        }

        // Give the hardware details more width than the update count.
        item(key = "bento-row-1") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeDeviceTile(Modifier.weight(1.15f).fillMaxHeight())
                HomeUpdateTile(
                    modifier = Modifier.weight(0.85f).fillMaxHeight(),
                    loading = state.moduleUpdates.loading,
                    count = state.moduleUpdates.items.count { it.hasUpdate } +
                        if (state.appUpdate.available) 1 else 0,
                    onClick = onOpenModuleUpdates,
                )
            }
        }

        item(key = "module-tools") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                tr("Tools"),
                style = MochiTheme.textStyles.titleSmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeGridCard(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    // Reflect whichever backend is present: both installed shows "TS + OMK",
                    // OMK-only shows Oh My Keymint, nothing shows the fallback label.
                    title = when {
                        module?.installed == true && state.scan.omk != null -> "TS + OMK"
                        module?.installed == true -> "Tricky Store"
                        state.scan?.omk != null -> "Oh My Keymint"
                        else -> tr("Not recognized")
                    },
                    summary = when {
                        state.scan?.omkRunning == true -> tr("OMK daemon running; its keybox takes precedence")
                        module?.installed == true -> tr("Module status, backups, and replacement target")
                        state.scan?.omk != null -> tr("Module status, backups, and replacement target")
                        else -> "Tricky Store / Oh My Keymint"
                    },
                    icon = "cube",
                    iconContainer = scheme.primaryContainer,
                    iconContent = scheme.onPrimaryContainer,
                    sourceKey = SourceModule,
                    badge = when {
                        state.scan?.omkRunning == true -> tr("OMK running")
                        module?.installed == true || state.scan?.omk != null -> tr("Recognized")
                        else -> null
                    },
                    onClick = onOpenModule,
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
                    icon = "shield-checkmark",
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
        }

        item(key = "device-tools") {
            val dexoptUi = state.dexopt
            val savedJob = dexoptUi.savedJob
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val entries = DiagLog.entries.collectAsState()
                val logCount by remember(entries) { derivedStateOf { entries.value.size } }
                HomeToolTile(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    icon = "flash",
                    title = tr("dex2oat Compile"),
                    summary = when {
                        dexoptUi.runtime.running ->
                            tr("Compiling {0}/{1}", dexoptUi.runtime.done, dexoptUi.runtime.total)
                        savedJob?.finished == true ->
                            tr("Last run succeeded {0} · failed {1}", savedJob.done.size, savedJob.failed.size)
                        savedJob != null ->
                            tr("Last run incomplete · {0} remaining", savedJob.remaining().size)
                        else -> tr("Not compiled · tap to start")
                    },
                    navSource = SourceDexopt,
                    onClick = onOpenDexopt,
                )
                HomeToolTile(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    icon = "document-text",
                    title = tr("Diagnostics"),
                    summary = tr("{0} log entries", logCount),
                    navSource = SourceDiagnostics,
                    onClick = onOpenDiagnostics,
                )
            }
        }

        // Bento row 4: developer switches as one full-width tile.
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

/**
 * Combined top card: root access and the current keybox lifetime. A single hero keeps the two most
 * important status signals together instead of spreading them over two separate cards.
 */
@Composable
private fun HomeStatusCard(
    checking: Boolean,
    granted: Boolean,
    subtitle: String,
    expiry: Long?,
    onClick: () -> Unit,
    onOpenModule: () -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val shape = MochiTheme.shapes.extraLarge
    val background = glassContainerColor()
    val statusContainer = when {
        checking -> scheme.surfaceVariant
        granted -> scheme.primaryContainer
        else -> scheme.errorContainer
    }
    val statusContent = when {
        checking -> scheme.onSurfaceVariant
        granted -> scheme.onPrimaryContainer
        else -> scheme.onErrorContainer
    }

    Column(
        Modifier
            .fillMaxWidth()
            .mochiNavSource(SourceEnvironment, 28.dp, background)
            .homeTileSurface()
            .padding(16.dp),
    ) {
        // Root status row: opens the environment page.
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MochiTheme.shapes.large)
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .background(
                        if (granted) scheme.primaryContainer else scheme.surfaceVariant,
                        MochiTheme.shapes.large,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                MochiIonicon(
                    "shield-checkmark",
                    style = MochiIconStyle.Filled,
                    size = 26.dp,
                    tint = if (granted) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("Root Status"), style = textStyles.titleMedium)
                Text(
                    subtitle,
                    style = textStyles.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(
                text = when {
                    checking -> tr("Checking")
                    granted -> tr("Authorized")
                    else -> tr("Not authorized")
                },
                containerColor = statusContainer,
                contentColor = statusContent,
            )
        }

        if (expiry != null) {
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(scheme.onSurface.copy(alpha = 0.08f)),
            )
            Spacer(Modifier.height(10.dp))
            // Current keybox section: opens the Tricky Store module page, not the environment page.
            Column(
                Modifier
                    .fillMaxWidth()
                    .mochiNavSource(SourceCurrentKeybox, 16.dp, background)
                    .clip(MochiTheme.shapes.large)
                    .clickable(onClick = onOpenModule)
                    .padding(vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            tr("Current keybox"),
                            style = textStyles.footnote,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            tr("Expires {0}", formatDate(expiry)),
                            style = textStyles.bodyMedium,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    MochiIonicon(
                        "chevron-forward",
                        size = 18.dp,
                        tint = scheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                KeyboxExpiryGauge(expiry)
            }
        }
    }
}

/** Seconds-level expiry countdown; isolated so only this block recomposes every second. */
@Composable
private fun KeyboxExpiryGauge(expiry: Long) {
    val now by produceState(System.currentTimeMillis(), expiry) {
        value = System.currentTimeMillis()
        while (value < expiry) {
            delay(minOf(1_000, expiry - value))
            value = System.currentTimeMillis()
        }
    }
    ExpiryGauge(
        expiresAt = expiry,
        nowMs = now,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * Shared Bento tile surface, with an optional open-transition source marker.
 */
@Composable
private fun BentoTile(
    modifier: Modifier,
    navSource: String? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val shape = MochiTheme.shapes.extraLarge
    val background = glassContainerColor()
    var surface = modifier
    if (navSource != null) surface = surface.mochiNavSource(navSource, 28.dp, background)
    surface = surface.homeTileSurface()
    if (onClick != null) {
        surface = surface.clip(shape).clickable(onClick = onClick)
    }
    Box(surface) { content() }
}

@Composable
private fun Modifier.homeTileSurface(): Modifier {
    val shape = MochiTheme.shapes.extraLarge
    val surface = glassSurfaceBackground(shape, glassContainerColor())
    return if (LocalMochiLiquidGlassActive.current) surface else {
        surface.border(1.dp, MochiTheme.colorScheme.onSurface.copy(alpha = 0.06f), shape)
    }
}

/** Bento tile: device model, Android version and kernel stacked compactly. */
@Composable
private fun HomeDeviceTile(modifier: Modifier) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val deviceName = remember {
        val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        if (maker.isBlank()) Build.MODEL else "$maker ${Build.MODEL}"
    }
    BentoTile(modifier.heightIn(min = 128.dp)) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(36.dp)
                        .background(scheme.primaryContainer, MochiTheme.shapes.medium),
                    contentAlignment = Alignment.Center,
                ) {
                    MochiIonicon(
                        "phone-portrait",
                        style = MochiIconStyle.Filled,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(tr("Device"), style = textStyles.footnote, color = scheme.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            Text(
                deviceName,
                style = textStyles.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                style = textStyles.footnote,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
            Text(
                System.getProperty("os.version")?.takeIf { it.isNotBlank() } ?: "—",
                style = textStyles.footnote,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Bento tile: pending updates with a big count; tap opens the unified update page. */
@Composable
private fun HomeUpdateTile(
    modifier: Modifier,
    loading: Boolean,
    count: Int,
    onClick: () -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    BentoTile(modifier.heightIn(min = 128.dp), navSource = SourceModuleUpdates, onClick = onClick) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(36.dp)
                        .background(scheme.primaryContainer, MochiTheme.shapes.medium),
                    contentAlignment = Alignment.Center,
                ) {
                    MochiIonicon(
                        "cloud-download",
                        style = MochiIconStyle.Filled,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(tr("Update"), style = textStyles.footnote, color = scheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                if (count > 0) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(scheme.primary, CircleShape),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    loading -> "…"
                    count > 0 -> count.toString()
                    else -> "✓"
                },
                style = textStyles.titleLarge,
            )
            Text(
                when {
                    loading -> tr("Checking for updates…")
                    count > 0 -> tr("{0} update(s) available", count)
                    else -> tr("Up to date")
                },
                style = textStyles.footnote,
                color = scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

/** Bento tile: compact horizontal tool entry — icon block, one-line status, chevron. */
@Composable
private fun HomeToolTile(
    modifier: Modifier,
    icon: String,
    title: String,
    summary: String,
    navSource: String,
    onClick: () -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    BentoTile(modifier.heightIn(min = 92.dp), navSource = navSource, onClick = onClick) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(30.dp)
                    .background(scheme.primaryContainer, MochiTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                MochiIonicon(
                    icon,
                    style = MochiIconStyle.Filled,
                    tint = scheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = textStyles.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    summary,
                    style = textStyles.footnote,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            MochiIonicon(
                "chevron-forward",
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

/** Bento tile: developer options and USB debugging switches, full width. */
@Composable
private fun HomeDeveloperTile(state: AppState, viewModel: AppViewModel) {
    val scheme = MochiTheme.colorScheme
    val granted = state.root?.granted == true
    BentoTile(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            HomeDeveloperRow(
                icon = "construct",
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
            MochiIonicon(icon, tint = scheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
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
    summary: String,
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
    val shape = MochiTheme.shapes.extraLarge
    val background = glassContainerColor()
    Column(
        modifier
            .mochiNavSource(sourceKey, 28.dp, background)
            .homeTileSurface()
            .heightIn(min = 164.dp)
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .background(iconContainer, MochiTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                MochiIonicon(
                    icon,
                    style = MochiIconStyle.Filled,
                    tint = iconContent,
                    modifier = Modifier.size(22.dp),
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
        Spacer(Modifier.height(12.dp))
        Text(title, style = textStyles.titleMedium)
        Text(
            summary,
            style = textStyles.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = if (action == null) 2 else 1,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.weight(1f))
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            action()
        }
    }
}
