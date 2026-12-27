package com.minosuko.kitsunebox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.ModuleInfo
import com.minosuko.kitsunebox.core.ModuleLoadStatus
import com.minosuko.kitsunebox.core.ModuleVariant
import com.minosuko.kitsunebox.core.splitModuleVersion
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListColors
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

private val ModuleGreen = Color(0xFF239A68)
private val ModuleAmber = Color(0xFFCE912B)
private val ModuleRed = Color(0xFFD65050)

@Composable
fun ModuleScreen(
    state: AppState,
    viewModel: AppViewModel,
    onOpenTargets: () -> Unit,
    onOpenBackups: () -> Unit,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
) {
    val context = LocalContext.current

    fun copyValue(value: String, label: String) {
        if (value.isBlank()) {
            showToast(tr("Nothing to copy"))
            return
        }
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("KitsuneBox", value))
        showToast(label)
    }

    LaunchedEffect(state.rootChecking) {
        // Refresh the runtime state when the page opens without a cached result; wait for the
        // Root check first so a still-null root is not misread as "not granted".
        if (!state.rootChecking && state.moduleLoad == null && !state.moduleLoadChecking) {
            viewModel.checkModuleLoad()
        }
    }

    val module = state.scan?.module
    val omk = state.scan?.omk
    val meta = state.currentMeta
    val candidates = state.scan?.candidates.orEmpty()
    val load = state.moduleLoad
    val backupCount = state.backups?.entries?.size

    val tsInstalled = load?.tsInstalled ?: (module?.installed == true)
    val omkInstalled = load?.omkInstalled ?: (omk != null)
    val tsName = if (load != null && (load.tsInstalled || load.tsRunning || load.tsVariant != ModuleVariant.UNKNOWN)) {
        load.tsLabel
    } else {
        module?.moduleName?.takeIf { it.isNotBlank() } ?: "Tricky Store"
    }
    val omkName = if (load != null && (load.omkInstalled || load.omkRunning || load.omkVariant != ModuleVariant.UNKNOWN)) {
        load.omkLabel
    } else {
        omk?.moduleName?.takeIf { it.isNotBlank() } ?: "Oh My Keymint"
    }

    // Low-alpha transparent cards: this tab's groups let the wallpaper / page background read
    // through much more strongly than the standard fill.
    val glassColors = glassListColorsLowAlpha()
    val busy = state.scanning || state.moduleLoadChecking || state.rootChecking
    MochiLazyCompactTitleScaffold(
        // Title follows the recognized backend so an OMK-only or TEESimulator install is not mislabeled.
        title = when {
            tsInstalled && omkInstalled -> "TS + OMK"
            tsInstalled -> tsName
            omkInstalled -> omkName
            else -> tr("Key module")
        },
        subtitle = tr("Module and current keybox"),
        navigationIcon = navigationIcon,
    ) {
        item(key = "hero") {
            ModuleHeroCard(
                load = load,
                module = module,
                omk = omk,
                busy = busy,
                onRescan = { viewModel.rescan() },
                colors = glassColors,
            )
        }

        mochiListSection(
            colors = glassColors,
            key = "backups",
            header = tr("Backup"),
            footer = tr(".bak files left by keybox replacement; preview, restore, or clean them up."),
        ) {
            row(key = "entry") {
                MochiListRow(
                    title = tr("Backups"),
                    subtitle = when {
                        state.root?.granted != true -> tr("Root permission is required to read /data/adb")
                        state.backupsLoading -> tr("Scanning…")
                        backupCount == null -> tr("Tap to view")
                        backupCount == 0 -> tr("No backup files")
                        else -> tr("{0} backups total", backupCount)
                    },
                    value = backupCount?.let { "$it" } ?: tr("View"),
                    chevron = true,
                    leading = { MochiLucideIcon("archive") },
                    onClick = onOpenBackups,
                )
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "target",
            header = tr("Target"),
            footer = tr("All downloads are written to this path, with an automatic backup before replacement."),
        ) {
            row(key = "path") {
                MochiListRow(
                    title = "keybox.xml",
                    subtitle = state.targetPath ?: tr("Not determined"),
                    value = tr("Change"),
                    chevron = true,
                    onClick = onOpenTargets,
                )
            }
            row(key = "candidates") {
                MochiListRow(
                    title = tr("Candidate paths"),
                    subtitle = if (candidates.isEmpty()) {
                        tr("No existing file found")
                    } else {
                        candidates.first().path
                    },
                    value = tr("{0} items", candidates.size),
                )
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "current",
            header = tr("Current keybox"),
            footer = if (meta?.valid == false) tr("The current file structure is incomplete; consider switching to a valid keybox.") else null,
        ) {
            if (meta == null) {
                row(key = "none") {
                    MochiListRow(
                        title = tr("Not read yet"),
                        subtitle = state.currentError ?: tr("Read automatically once Root permission is granted"),
                        destructive = state.currentError != null,
                    )
                }
            } else {
                row(key = "device") {
                    MochiListRow(
                        title = "DeviceID",
                        subtitle = meta.deviceId ?: tr("Not declared"),
                        trailing = {
                            MochiIconButton(
                                onClick = { copyValue(meta.deviceId.orEmpty(), tr("DeviceID copied")) },
                                style = MochiButtonStyle.Tonal,
                                size = 36.dp,
                            ) { MochiLucideIcon("copy", contentDescription = tr("Copy DeviceID")) }
                        },
                    )
                }
                row(key = "source") {
                    val brand = meta.rkpBrand
                    if (brand != null) {
                        val accent = Color(brand.color)
                        MochiListRow(
                            title = tr("Device source"),
                            subtitle = meta.rkpManufacturer,
                            status = {
                                StatusPill(
                                    text = brand.name,
                                    containerColor = accent.copy(alpha = 0.16f),
                                    contentColor = accent,
                                    compact = true,
                                )
                            },
                        )
                    } else {
                        MochiListRow(
                            title = tr("Device source"),
                            subtitle = meta.rkpManufacturer ?: tr("Non-RKP or certificate extension has no manufacturer"),
                            value = tr("Unknown"),
                        )
                    }
                }
                row(key = "certs") {
                    MochiListRow(
                        title = tr("Certificates"),
                        subtitle = meta.algorithm?.uppercase(),
                        value = tr("{0}", meta.certificateCount),
                    )
                }
                row(key = "expiry") {
                    MochiListRow(tr("Earliest expiry"), value = meta.expiryText())
                }
                row(key = "size") {
                    MochiListRow(tr("File size"), value = formatBytes(meta.size.toLong()))
                }
                row(key = "sha") {
                    // MochiListRow's subtitle is a single-line ellipsis, so a 64-char hash would be truncated; a wrap-capable monospace text is used here instead.
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("SHA-256", style = MochiTheme.textStyles.bodyLarge)
                            Spacer(Modifier.weight(1f))
                            MochiIconButton(
                                onClick = { copyValue(meta.sha256, tr("SHA-256 copied")) },
                                style = MochiButtonStyle.Tonal,
                                size = 36.dp,
                            ) { MochiLucideIcon("copy", contentDescription = tr("Copy SHA-256")) }
                        }
                        Text(
                            meta.sha256,
                            style = MochiTheme.textStyles.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MochiTheme.colorScheme.onSurfaceVariant,
                            softWrap = true,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

private enum class ModuleEvidenceKind { OK, WARN, BAD, NEUTRAL }

private data class ModuleEvidenceLine(val kind: ModuleEvidenceKind, val text: String)

private fun tsEvidence(load: ModuleLoadStatus): List<ModuleEvidenceLine> {
    if (load.headline == tr("Status unknown")) {
        return listOf(ModuleEvidenceLine(ModuleEvidenceKind.NEUTRAL, tr("Root access is not granted; cannot read module and process state.")))
    }
    return buildList {
        if (!load.tsInstalled) {
            add(
                ModuleEvidenceLine(
                    ModuleEvidenceKind.WARN,
                    if (load.tsResidualConfig) tr("Only residual configuration; module is not installed.") else tr("No module directory found."),
                ),
            )
        } else {
            add(
                ModuleEvidenceLine(
                    if (load.tsIncomplete || load.tsMultipleInstalled) ModuleEvidenceKind.WARN else ModuleEvidenceKind.OK,
                    when {
                        load.tsIncomplete -> tr("Directory exists, but no valid module.prop is present.")
                        load.tsMultipleInstalled -> tr("Detected {0} TS-family modules.", load.tsModules.count { it.installed })
                        else -> tr("Module directory and module.prop are present.")
                    },
                ),
            )
            if (!load.tsEnabled) {
                add(ModuleEvidenceLine(ModuleEvidenceKind.WARN, tr("Disabled or pending removal.")))
            } else if (load.tsMultipleEnabled) {
                add(ModuleEvidenceLine(ModuleEvidenceKind.WARN, tr("{0} TS-family modules are enabled at the same time.", load.tsModules.count { it.enabled })))
            } else {
                add(ModuleEvidenceLine(ModuleEvidenceKind.OK, tr("Module is enabled.")))
            }
        }
        if (load.tsRunning) {
            add(
                ModuleEvidenceLine(
                    if (load.conflict || !load.tsEnabled) ModuleEvidenceKind.BAD else ModuleEvidenceKind.OK,
                    when {
                        !load.tsEnabled -> tr("Residual running process still detected.")
                        load.tsRunningProcesses.isNotEmpty() ->
                            tr("Detected a running {0} process", load.tsRunningProcesses.joinToString(", "))
                        else -> tr("Running related process detected.")
                    },
                ),
            )
        } else {
            add(ModuleEvidenceLine(ModuleEvidenceKind.NEUTRAL, tr("No running related process detected.")))
        }
        val pending = load.tsModules.filter { it.pendingUpdate }.map { it.displayName }
        if (pending.isNotEmpty()) {
            add(ModuleEvidenceLine(ModuleEvidenceKind.WARN, tr("Pending update: {0}", pending.joinToString(", "))))
        }
    }
}

private fun omkEvidence(load: ModuleLoadStatus): List<ModuleEvidenceLine> {
    if (load.headline == tr("Status unknown")) {
        return listOf(ModuleEvidenceLine(ModuleEvidenceKind.NEUTRAL, tr("Root access is not granted; cannot read module and process state.")))
    }
    return buildList {
        if (!load.omkInstalled) {
            add(
                ModuleEvidenceLine(
                    if (load.omkDirPresent || load.omkRunning) ModuleEvidenceKind.WARN else ModuleEvidenceKind.NEUTRAL,
                    if (load.omkDirPresent) tr("Only residual configuration; module is not installed.") else tr("No module directory found."),
                ),
            )
        } else {
            add(
                ModuleEvidenceLine(
                    if (load.omkIncomplete) ModuleEvidenceKind.WARN else ModuleEvidenceKind.OK,
                    if (load.omkIncomplete) tr("Directory exists, but no valid module.prop is present.") else tr("Module directory and module.prop are present."),
                ),
            )
            add(
                ModuleEvidenceLine(
                    if (load.omkEnabled) ModuleEvidenceKind.OK else ModuleEvidenceKind.WARN,
                    if (load.omkEnabled) tr("Module is enabled.") else tr("Disabled or pending removal."),
                ),
            )
        }
        if (load.omkRunning) {
            add(
                ModuleEvidenceLine(
                    if (load.conflict || !load.omkEnabled) ModuleEvidenceKind.BAD else ModuleEvidenceKind.OK,
                    when {
                        !load.omkEnabled -> tr("Residual running process still detected.")
                        load.omkRunningProcesses.isNotEmpty() ->
                            tr("Detected a running {0} process", load.omkRunningProcesses.joinToString(", "))
                        else -> tr("Running related process detected.")
                    },
                ),
            )
        } else {
            add(ModuleEvidenceLine(ModuleEvidenceKind.NEUTRAL, tr("No running related process detected.")))
        }
        val pending = load.omkModules.filter { it.pendingUpdate }.map { it.displayName }
        if (pending.isNotEmpty()) {
            add(ModuleEvidenceLine(ModuleEvidenceKind.WARN, tr("Pending update: {0}", pending.joinToString(", "))))
        }
    }
}

@Composable
private fun ModuleHeroCard(
    load: ModuleLoadStatus?,
    module: ModuleInfo?,
    omk: ModuleInfo?,
    busy: Boolean,
    onRescan: () -> Unit,
    colors: MochiListColors,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val checking = busy && load == null
    val unknown = load != null && load.headline == tr("Status unknown")
    val tsInstalled = load?.tsInstalled ?: (module?.installed == true)
    val omkInstalled = load?.omkInstalled ?: (omk != null)
    val tsName = if (load != null && (load.tsInstalled || load.tsRunning || load.tsVariant != ModuleVariant.UNKNOWN)) {
        load.tsLabel
    } else {
        module?.moduleName?.takeIf { it.isNotBlank() } ?: "Tricky Store"
    }
    val omkName = if (load != null && (load.omkInstalled || load.omkRunning || load.omkVariant != ModuleVariant.UNKNOWN)) {
        load.omkShortLabel
    } else {
        omk?.moduleName?.takeIf { it.isNotBlank() } ?: "OMK"
    }
    val installedAny = tsInstalled || omkInstalled
    val activeRunning = load != null && ((load.tsRunning && load.tsEnabled) || (load.omkRunning && load.omkEnabled))
    val disabled = load != null && (load.tsRunningWhileDisabled || load.omkRunningWhileDisabled || load.headline == tr("Disabled"))
    val accent = when {
        load == null || unknown -> scheme.outline
        load.conflict -> ModuleRed
        activeRunning -> ModuleGreen
        installedAny || disabled -> ModuleAmber
        else -> scheme.outline
    }
    val title = when {
        checking -> tr("Checking…")
        load == null -> tr("Not checked yet")
        load.conflict -> tr("Running conflict")
        load.tsRunning -> if (load.tsEnabled) tr("{0} running", tsName) else tr("Module disabled")
        load.omkRunning -> if (load.omkEnabled) tr("{0} running", omkName) else tr("Module disabled")
        unknown -> tr("Status unknown")
        !load.tsInstalled && !load.omkInstalled -> tr("No key module installed")
        load.headline == tr("Incomplete install") -> tr("Module installation is incomplete")
        disabled -> tr("Module disabled")
        else -> tr("No running key service detected")
    }
    val subtitle = when {
        checking -> tr("Checking the running key service…")
        load == null -> tr("Tap Check again below to start")
        else -> load.detail
    }
    val heroIcon = when {
        load == null -> "shield-check"
        load.conflict -> "circle-exclamation-point"
        activeRunning -> "shield-check"
        installedAny || disabled -> "triangle-exclamation-point"
        else -> "info"
    }

    MochiListCard(colors = colors) {
        Column(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(MochiTheme.shapes.large)
                            .background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (busy) {
                            MochiActivityIndicator(size = 22.dp)
                        } else {
                            MochiLucideIcon(heroIcon, tint = accent, size = 24.dp)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                title,
                                style = textStyles.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.weight(1f),
                            )
                            if (busy) {
                                StatusPill(
                                    text = tr("Checking"),
                                    containerColor = scheme.surfaceVariant,
                                    contentColor = scheme.onSurfaceVariant,
                                    compact = true,
                                )
                            } else if (load != null) {
                                StatusPill(
                                    text = load.headline,
                                    containerColor = accent.copy(alpha = 0.16f),
                                    contentColor = accent,
                                    compact = true,
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            subtitle,
                            style = textStyles.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

                if (load != null) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ModuleFamilyTile(
                            kicker = "TS",
                            name = tsName,
                            state = when {
                                unknown -> tr("Status unknown")
                                load.tsRunning && !load.tsEnabled -> tr("Disabled")
                                load.tsRunning -> tr("Running")
                                !load.tsInstalled -> if (load.tsResidualConfig) tr("Residual config only") else tr("Not installed")
                                load.tsIncomplete && !load.tsEnabled -> tr("Incomplete install")
                                !load.tsEnabled -> tr("Disabled")
                                else -> tr("Enabled")
                            },
                            tone = when {
                                unknown -> scheme.outline
                                load.tsRunning && !load.tsEnabled -> ModuleAmber
                                load.tsRunning && load.conflict -> ModuleRed
                                load.tsRunning -> ModuleGreen
                                !load.tsInstalled && load.tsResidualConfig -> ModuleAmber
                                !load.tsInstalled -> scheme.outline
                                load.tsIncomplete && !load.tsEnabled -> ModuleAmber
                                !load.tsEnabled -> ModuleAmber
                                else -> ModuleAmber
                            },
                            versionRaw = load.tsVersion ?: module?.version,
                            evidence = tsEvidence(load),
                            modifier = Modifier.weight(1f),
                        )
                        ModuleFamilyTile(
                            kicker = "OMK",
                            name = omkName,
                            state = when {
                                unknown -> tr("Status unknown")
                                load.omkRunning && !load.omkEnabled -> tr("Disabled")
                                load.omkRunning -> tr("Running")
                                !load.omkInstalled -> if (load.omkDirPresent) tr("Residual config only") else tr("Not installed")
                                load.omkIncomplete && !load.omkEnabled -> tr("Incomplete install")
                                !load.omkEnabled -> tr("Disabled")
                                else -> tr("Enabled")
                            },
                            tone = when {
                                unknown -> scheme.outline
                                load.omkRunning && !load.omkEnabled -> ModuleAmber
                                load.omkRunning && load.conflict -> ModuleRed
                                load.omkRunning -> ModuleGreen
                                !load.omkInstalled && load.omkDirPresent -> ModuleAmber
                                !load.omkInstalled -> scheme.outline
                                load.omkIncomplete && !load.omkEnabled -> ModuleAmber
                                !load.omkEnabled -> ModuleAmber
                                else -> ModuleAmber
                            },
                            versionRaw = load.omkVersion ?: omk?.version,
                            evidence = omkEvidence(load),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (load.pendingReboot) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MochiLucideIcon("rotate-cw", tint = scheme.onSurfaceVariant, size = 14.dp)
                            Text(
                                tr("Pending update: {0}", load.pendingModules.joinToString(", ")),
                                style = textStyles.footnote,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            ) {
                MochiButton(
                    onClick = onRescan,
                    style = MochiButtonStyle.Tonal,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busy) {
                        MochiActivityIndicator(size = 16.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (busy) tr("Checking…") else tr("Check again"))
                }
            }
        }
    }
}

@Composable
private fun ModuleFamilyTile(
    kicker: String,
    name: String,
    state: String,
    tone: Color,
    versionRaw: String?,
    evidence: List<ModuleEvidenceLine>,
    modifier: Modifier = Modifier,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val (shortVersion, buildVersion) = splitModuleVersion(versionRaw)
    val background = when (tone) {
        ModuleGreen -> ModuleGreen.copy(alpha = 0.10f)
        ModuleAmber -> ModuleAmber.copy(alpha = 0.10f)
        ModuleRed -> scheme.errorContainer.copy(alpha = 0.55f)
        else -> scheme.surfaceVariant.copy(alpha = 0.42f)
    }
    Column(
        modifier
            .clip(MochiTheme.shapes.large)
            .background(background)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                kicker,
                style = textStyles.footnote.copy(fontWeight = FontWeight.Bold),
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                state,
                style = textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                color = tone,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            name,
            style = textStyles.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (shortVersion != null) {
            Text(
                shortVersion,
                style = textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 1.dp),
            )
            if (buildVersion != null) {
                Text(
                    buildVersion,
                    style = textStyles.footnote.copy(fontFamily = FontFamily.Monospace),
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        evidence.forEach { line ->
            val icon = when (line.kind) {
                ModuleEvidenceKind.OK -> "check"
                ModuleEvidenceKind.WARN, ModuleEvidenceKind.BAD -> "triangle-exclamation-point"
                ModuleEvidenceKind.NEUTRAL -> "minus"
            }
            val color = when (line.kind) {
                ModuleEvidenceKind.OK -> ModuleGreen
                ModuleEvidenceKind.WARN -> ModuleAmber
                ModuleEvidenceKind.BAD -> ModuleRed
                ModuleEvidenceKind.NEUTRAL -> scheme.onSurfaceVariant
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                    MochiLucideIcon(icon, tint = color, size = 12.dp)
                }
                Text(
                    line.text,
                    style = textStyles.footnote,
                    color = if (line.kind == ModuleEvidenceKind.NEUTRAL) scheme.onSurfaceVariant else scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
