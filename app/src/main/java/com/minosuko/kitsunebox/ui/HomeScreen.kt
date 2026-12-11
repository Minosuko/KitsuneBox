package com.minosuko.kitsunebox.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.AttestationVerdict
import com.minosuko.kitsunebox.core.DiagLog
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.elastic.mochiPressDeform
import ui.feice.mochi.effect.glow.mochiPressGlow
import ui.feice.mochi.effect.glow.rememberMochiGlowState
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.navigation.mochiNavSource
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.MochiDefaults

// Keep in sync with nav.push(..., from = ...) in KitsuneBoxApp, used for the open transition.
private const val SourceEnvironment = "home/environment"
private const val SourceModule = "home/module"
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
    onOpenDiagnostics: () -> Unit,
    onOpenAttestation: () -> Unit,
    onOpenModuleUpdates: () -> Unit,
    onOpenDexopt: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val root = state.root
    val module = state.scan?.module
    val scheme = MochiTheme.colorScheme
    val listState = rememberLazyListState()
    val canScroll = listState.canScrollForward || listState.canScrollBackward
    val libraryRefresh: (suspend () -> Unit)? = if (canScroll) ({ viewModel.refreshAll() }) else null
    val cardColor = glassListColors().container
    val cardCorner = MochiListDefaults.SectionCorner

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
                        val angle by spin.animateFloat(
                            initialValue = 0f,
                            targetValue = 360f,
                            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
                            label = "refresh-angle",
                        )
                        MochiIonicon(
                            "refresh",
                            contentDescription = tr("Check again"),
                            modifier = Modifier.rotate(angle),
                        )
                    } else {
                        MochiIonicon("refresh", contentDescription = tr("Check again"))
                    }
                }
                MochiBarGroupItem(
                    onClick = onOpenAbout,
                    navId = "home.actions",
                    contentKey = "about",
                ) { MochiIonicon("information-circle", contentDescription = tr("About")) }
            }
        },
        onRefresh = libraryRefresh,
        listState = listState,
    ) {
        // Root permission keeps the full-width card (with the status pill and the blurred value transition).
        item(key = "root-card") {
            MochiListCard(modifier = Modifier.mochiNavSource(SourceEnvironment, cardCorner, cardColor).liquidGlassSheen(cardCorner), colors = glassListColors()) {
                MochiListRow(
                    title = tr("Root permission"),
                    subtitle = when {
                        state.rootChecking -> tr("Requesting authorization from the Root manager…")
                        root?.granted == true -> root.uid ?: tr("Obtained root shell")
                        else -> root?.message ?: tr("Not checked yet")
                    },
                    value = when {
                        state.rootChecking -> tr("Checking")
                        root?.granted == true -> tr("Authorized")
                        else -> tr("Not authorized")
                    },
                    leading = { MochiIonicon("shield-checkmark", style = MochiIconStyle.Filled) },
                    chevron = true,
                    status = {
                        if (!state.rootChecking) {
                            val granted = root?.granted == true
                            MochiListStatusChip(
                                text = if (granted) tr("Available") else tr("Restricted"),
                                containerColor = if (granted) {
                                    scheme.primaryContainer
                                } else {
                                    scheme.errorContainer
                                },
                                contentColor = if (granted) {
                                    scheme.onPrimaryContainer
                                } else {
                                    scheme.onErrorContainer
                                },
                            )
                        }
                    },
                    onClick = onOpenEnvironment,
                )
            }
        }

        // Remaining lifetime of the current keybox: seconds-level countdown plus a gradient bar,
        // which is far easier to read than a plain expiry date.
        state.currentMeta?.earliestExpiry?.let { expiry ->
            item(key = "keybox-expiry") {
                val now by produceState(System.currentTimeMillis()) {
                    while (true) {
                        delay(1_000)
                        value = System.currentTimeMillis()
                    }
                }
                MochiListCard(colors = glassListColors()) {
                    Column {
                        MochiListRow(
                            title = tr("Current keybox"),
                            subtitle = tr("Expires {0}", formatDate(expiry)),
                            leading = { MochiIonicon("time") },
                        )
                        ExpiryGauge(
                            expiresAt = expiry,
                            nowMs = now,
                            modifier = Modifier
                                .padding(horizontal = 18.dp)
                                .padding(bottom = 14.dp),
                        )
                    }
                }
            }
        }

        // Module-update notification (full-width card): placed right below the Root permission card. Always visible; tap to open the update page.
        val updates = state.moduleUpdates
        val availableUpdates = updates.items.count { it.hasUpdate }
        item(key = "module-updates-card") {
                MochiListCard(modifier = Modifier.mochiNavSource(SourceModuleUpdates, cardCorner, cardColor).liquidGlassSheen(cardCorner), colors = glassListColors()) {
                    MochiListRow(
                        title = tr("Module Updates"),
                        subtitle = when {
                            updates.loading -> tr("Checking for updates…")
                            availableUpdates > 0 -> tr("{0} module(s) have updates available", availableUpdates)
                            else -> tr("Checked, everything is up to date")
                        },
                        value = if (availableUpdates > 0) tr("{0} updates", availableUpdates) else null,
                        leading = { MochiIonicon("cloud-download", style = MochiIconStyle.Filled) },
                        chevron = true,
                        status = {
                            if (availableUpdates > 0) {
                                MochiListStatusChip(
                                    text = tr("Update available"),
                                    containerColor = scheme.primaryContainer,
                                    contentColor = scheme.onPrimaryContainer,
                                )
                            }
                        },
                        onClick = onOpenModuleUpdates,
                    )
                }
            }

        // The remaining entries become rectangular cards like on the demo home page, two per row.
        item(key = "grid-1") {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeGridCard(
                    modifier = Modifier.weight(1f),
                    // Reflect whichever backend is present: both installed shows "TS + OMK",
                    // OMK-only shows Oh My Keymint, nothing shows the fallback label.
                    title = when {
                        module?.installed == true && state.scan?.omk != null -> "TS + OMK"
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
                    modifier = Modifier.weight(1f),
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

        item(key = "grid-3") {
            val dexoptUi = state.dexopt
            val savedJob = dexoptUi.savedJob
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeGridCard(
                    modifier = Modifier.weight(1f),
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
                    icon = "flash",
                    iconContainer = scheme.primaryContainer,
                    iconContent = scheme.onPrimaryContainer,
                    sourceKey = SourceDexopt,
                    onClick = onOpenDexopt,
                )
                HomeGridCard(
                    modifier = Modifier.weight(1f),
                    title = tr("Diagnostics"),
                    summary = tr("{0} log entries", DiagLog.entries.collectAsState().value.size),
                    icon = "document-text",
                    iconContainer = scheme.primaryContainer,
                    iconContent = scheme.onPrimaryContainer,
                    sourceKey = SourceDiagnostics,
                    onClick = onOpenDiagnostics,
                )
            }
        }

        // Leave room at the bottom for the bottom-bar height plus extra spacing, so the last row of cards does not overlap the bottom tab bar.
        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 28.dp))
        }
    }
    }
}

/**
 * Pattern from the demo home page's `CatalogCard`: rounded container + icon block + title/description, with press deformation, press highlight and
 * a container-source marker for the open transition. Uses Rows two-per-group instead of a nested LazyVerticalGrid, so the large-title scaffold
 * and pull-to-refresh are not broken.
 */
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
    val glow = rememberMochiGlowState()

    Column(
        modifier
            .mochiNavSource(sourceKey, 28.dp, background)
            .mochiPressDeform()
            .background(background, shape)
            .liquidGlassSheen(shape)
            .height(196.dp)
            .mochiPressGlow(glow, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .background(iconContainer, MochiTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                MochiIonicon(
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
        Spacer(Modifier.weight(1f))
        Text(title, style = textStyles.titleMedium)
        Text(
            summary,
            style = textStyles.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = if (action == null) 2 else 1,
            modifier = Modifier.padding(top = 4.dp),
        )
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            action()
        }
    }
}
