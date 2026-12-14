package com.minosuko.kitsunebox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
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

    val module = state.scan?.module
    val omk = state.scan?.omk
    val omkRunning = state.scan?.omkRunning == true
    val meta = state.currentMeta
    val candidates = state.scan?.candidates.orEmpty()
    val backupCount = state.backups?.entries?.size

    // Low-alpha transparent cards: this tab's groups let the wallpaper / page background read
    // through much more strongly than the standard fill.
    val glassColors = glassListColorsLowAlpha()
MochiLazyCompactTitleScaffold(
        // Title follows the recognized backend so an OMK-only install is not mislabeled.
        title = when {
            module?.installed == true && omk != null -> "TS + OMK"
            module?.installed == true -> "Tricky Store"
            omk != null -> "Oh My Keymint"
            else -> tr("Not recognized")
        },
        subtitle = tr("Module and current keybox"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors,
            key = "module",
            header = tr("Module"),
            footer = if (module?.installed == true || omk != null) null else tr("No module directory found; confirm it was flashed and the device rebooted."),
        ) {
            row(key = "state") {
                MochiListRow(
                    title = "Tricky Store",
                    subtitle = module?.moduleName ?: module?.installDir,
                    value = when {
                        state.scanning -> tr("Scanning")
                        module?.installed == true -> module.version?.takeIf { it.isNotBlank() } ?: tr("Installed")
                        state.scan == null -> "-"
                        else -> tr("Not installed")
                    },
                )
            }
            // OMK's ownership and daemon model differ, so show it as its own row.
            if (omk != null) {
                row(key = "omk") {
                    MochiListRow(
                        title = "Oh My Keymint",
                        subtitle = when {
                            omkRunning -> tr("daemon running · its keybox takes precedence")
                            else -> tr("installed, daemon not running")
                        },
                         value = omk.version?.takeIf { it.isNotBlank() } ?: tr("Unknown"),
                    )
                }
            }
            row(key = "rescan") {
                MochiListButton(tr("Rescan module"), onClick = { viewModel.rescan() }, colors = glassColors)
            }
        }

        mochiListSection(colors = glassColors, 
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
                    leading = { MochiIonicon("archive") },
                    onClick = onOpenBackups,
                )
            }
        }

        mochiListSection(colors = glassColors, 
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
                    subtitle = if (candidates.isEmpty()) tr("No existing file found") else candidates.joinToString("\n") { it.path },
                    value = tr("{0} items", candidates.size),
                )
            }
        }

        mochiListSection(colors = glassColors, 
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
                            ) { MochiIonicon("copy", contentDescription = tr("Copy DeviceID")) }
                        },
                    )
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
                    // MochiListRow's subtitle is a single-line ellipsis, so a 64-bit hash would be truncated; a wrap-capable monospace text is used here instead.
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    ) {
                        androidx.compose.foundation.layout.Row(
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text("SHA-256", style = MochiTheme.textStyles.bodyLarge)
                            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                            MochiIconButton(
                                onClick = { copyValue(meta.sha256, tr("SHA-256 copied")) },
                                style = MochiButtonStyle.Tonal,
                                size = 36.dp,
                            ) { MochiIonicon("copy", contentDescription = tr("Copy SHA-256")) }
                        }
                        Text(
                            meta.sha256,
                            style = MochiTheme.textStyles.bodySmall.copy(
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            ),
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
