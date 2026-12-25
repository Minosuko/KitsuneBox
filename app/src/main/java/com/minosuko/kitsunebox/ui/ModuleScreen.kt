package com.minosuko.kitsunebox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.splitModuleVersion
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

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
    val tsName = load?.tsName?.takeIf { it.isNotBlank() }
        ?: module?.moduleName?.takeIf { it.isNotBlank() }
        ?: "Tricky Store"

    // Low-alpha transparent cards: this tab's groups let the wallpaper / page background read
    // through much more strongly than the standard fill.
    val glassColors = glassListColorsLowAlpha()
    MochiLazyCompactTitleScaffold(
        // Title follows the recognized backend so an OMK-only or TEESimulator install is not mislabeled.
        title = when {
            tsInstalled && omkInstalled -> "$tsName + OMK"
            tsInstalled -> tsName
            omkInstalled -> "Oh My Keymint"
            else -> tr("Not recognized")
        },
        subtitle = tr("Module and current keybox"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(
            colors = glassColors,
            key = "module",
            header = tr("Module"),
            footer = if (tsInstalled || omkInstalled) null else tr("No module directory found; confirm it was flashed and the device rebooted."),
        ) {
            row(key = "state") {
                val scheme = MochiTheme.colorScheme
                val checking = state.moduleLoadChecking && load == null
                val running = load?.tsRunning == true || load?.omkRunning == true
                val unknown = load?.headline == tr("Status unknown")
                MochiListRow(
                    title = tr("Module status"),
                    subtitle = when {
                        checking -> tr("Checking module runtime state…")
                        load == null -> tr("Not checked yet · tap rescan")
                        else -> load.detail
                    },
                    value = when {
                        checking -> tr("Checking")
                        load == null -> "—"
                        unknown -> tr("Status unknown")
                        load.tsRunning && load.omkRunning -> "$tsName + OMK"
                        load.tsRunning -> tsName
                        load.omkRunning -> "Oh My Keymint"
                        !load.tsInstalled && !load.omkInstalled -> tr("Not installed")
                        !(load.tsEnabled || (load.omkInstalled && load.omkEnabled)) -> tr("Disabled")
                        else -> tr("Not running")
                    },
                    destructive = load?.conflict == true,
                    status = {
                        MochiListStatusChip(
                            text = when {
                                checking -> tr("Checking")
                                load == null -> tr("Not checked")
                                else -> load.headline
                            },
                            containerColor = when {
                                checking || load == null -> scheme.surfaceVariant
                                load.conflict -> scheme.errorContainer
                                running -> scheme.primaryContainer
                                else -> scheme.surfaceVariant
                            },
                            contentColor = when {
                                checking || load == null -> scheme.onSurfaceVariant
                                load.conflict -> scheme.onErrorContainer
                                running -> scheme.onPrimaryContainer
                                else -> scheme.onSurfaceVariant
                            },
                        )
                    },
                )
            }
            if (load?.conflict == true) {
                row(key = "conflict") {
                    MochiListRow(
                        title = tr("Running conflict"),
                        subtitle = load.detail,
                        destructive = true,
                        leading = { MochiLucideIcon("circle-exclamation-point") },
                    )
                }
            }
            if (load?.pendingReboot == true) {
                row(key = "pending-reboot") {
                    MochiListRow(
                        title = tr("Reboot required to apply module update"),
                        subtitle = tr("Pending update: {0}", load.pendingModules.joinToString(", ")),
                        value = tr("Pending reboot"),
                        leading = { MochiLucideIcon("rotate-cw") },
                    )
                }
            }
            // When the status is unknown (root not granted / read failed), do not guess the
            // per-module list; it would show a misleading "not installed".
            val unknown = load?.headline == tr("Status unknown")
            if (!unknown) {
                row(key = "ts") {
                    val installed = load?.tsInstalled ?: (module?.installed == true)
                    val enabled = load?.tsEnabled ?: true
                    val running = load?.tsRunning ?: false
                    val version = load?.tsVersion ?: module?.version
                    val (shortVersion, build) = splitModuleVersion(version)
                    MochiListRow(
                        title = tsName,
                        subtitle = when {
                            !installed -> if (load?.tsResidualConfig == true) {
                                tr("Not installed; leftover config directory exists")
                            } else {
                                tr("Module not installed")
                            }
                            !enabled -> tr("Disabled by disable / remove flag")
                            else -> listOfNotNull(shortVersion, build).joinToString(" · ")
                                .ifBlank { module?.moduleName ?: tr("Installed") }
                        },
                        value = when {
                            running -> tr("Running")
                            !installed -> tr("Not installed")
                            !enabled -> tr("Disabled")
                            else -> tr("Not running")
                        },
                        destructive = running && load.conflict == true,
                    )
                }
                if (omkInstalled || load != null) {
                    row(key = "omk") {
                        val enabled = load?.omkEnabled ?: true
                        val running = load?.omkRunning ?: (state.scan?.omkRunning == true)
                        val version = load?.omkVersion ?: omk?.version
                        val (shortVersion, build) = splitModuleVersion(version)
                        MochiListRow(
                            title = "Oh My Keymint",
                            subtitle = when {
                                !omkInstalled -> tr("Module not installed")
                                !enabled -> tr("Disabled by disable / remove flag")
                                running -> tr("Daemon running; its keybox takes precedence")
                                else -> listOfNotNull(shortVersion, build).joinToString(" · ")
                                    .ifBlank { tr("Installed, daemon not running") }
                            },
                            value = when {
                                running -> tr("Running")
                                !omkInstalled -> tr("Not installed")
                                !enabled -> tr("Disabled")
                                else -> tr("Not running")
                            },
                            destructive = running && load?.conflict == true,
                        )
                    }
                }
            }
            row(key = "rescan") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val busy = state.scanning || state.moduleLoadChecking || state.rootChecking
                    MochiButton(
                        onClick = { viewModel.rescan() },
                        style = MochiButtonStyle.Tonal,
                        enabled = !busy,
                    ) {
                        if (busy) {
                            MochiActivityIndicator(size = 18.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (busy) tr("Checking…") else tr("Rescan module"))
                    }
                }
            }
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
