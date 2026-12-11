package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.BackupEntry
import com.minosuko.kitsunebox.core.BackupTimeSource
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiSwipeAction
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.rows
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

/**
 * Backup centre: turns the "write-only, never read" .bak files into viewable, restorable, cleanable assets.
 *
 * Restore does not simply cp; it reuses KeyboxInstaller's backup -> write -> read-back verify -> rollback chain.
 */
@Composable
fun BackupScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) { viewModel.loadBackups() }

    val backups = state.backups
    val entries = backups?.entries.orEmpty()
    val keep = viewModel.settings.value.keepBackups

    var selected by remember { mutableStateOf<BackupEntry?>(null) }
    var lastShown by remember { mutableStateOf<BackupEntry?>(null) }
    if (selected != null) lastShown = selected

    var pendingRestore by remember { mutableStateOf<BackupEntry?>(null) }
    var pendingDelete by remember { mutableStateOf<List<BackupEntry>?>(null) }
    var pendingPrune by remember { mutableStateOf(false) }

    val glassColors = glassListColors()
MochiLazyLargeTitleScaffold(
        title = tr("Backups"),
        subtitle = when {
            state.root?.granted != true -> tr("Root permission required")
            state.backupsLoading -> tr("Scanning backup directories…")
            backups == null -> tr("Not scanned yet")
            else -> tr("{0} backups · keep the latest {1}", entries.size, keep)
        },
        navigationIcon = navigationIcon,
        actions = {
            MochiBarIconButton(
                onClick = { viewModel.loadBackups() },
                navId = "backup.refresh",
                contentKey = "refresh",
            ) { MochiIonicon("refresh", contentDescription = tr("Rescan backups")) }
        },
        listState = listState,
    ) {
        if (state.root?.granted != true) {
            item(key = "no-root") {
                MochiListCard(colors = glassListColors()) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                    ) {
                        Text(
                            tr("Root permission not granted"),
                            style = MochiTheme.textStyles.bodyLarge,
                            color = MochiTheme.colorScheme.error,
                        )
                        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(6.dp))
                        Text(
                            tr("Backup files are under /data/adb and require root to list, restore, or delete. Grant this app permission in your Root manager, then return here and rescan."),
                            style = MochiTheme.textStyles.bodyMedium,
                            color = MochiTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        val warnings = backups?.warnings.orEmpty()
        if (warnings.isNotEmpty()) {
            mochiListSection(colors = glassColors, key = "warnings", header = tr("Scan notes")) {
                warnings.forEachIndexed { index, warning ->
                    row(key = "warn-$index") { MochiListRow(title = warning) }
                }
            }
        }

        if (backups != null && entries.isEmpty() && state.root?.granted == true) {
            item(key = "empty") {
                MochiListCard(colors = glassListColors()) {
                    MochiListRow(
                        title = tr("No backups"),
                        subtitle = buildString {
                            appendLine(tr("Replacing keybox.xml automatically leaves a .bak file in the original directory."))
                            append(tr("Currently scanned directories: "))
                            append(backups.directories.joinToString(tr(", ")).ifBlank { "—" })
                        },
                    )
                }
            }
        }

        if (entries.isNotEmpty()) {
            mochiListSection(colors = glassColors, 
                key = "backups",
                header = tr("Backup files ({0})", entries.size),
                footer = tr("Tap an entry for details; restoring backs up the current file once more, then writes and verifies by reading back."),
            ) {
                rows(entries, key = { it.path }) { entry ->
                    // Swipe left reveals actions (iOS list habit): delete on the outside, restore
                    // further in. Delete only opens the confirmation and does not pre-remove the row;
                    // refreshBackups() removes it after confirmation.
                    MochiSwipeRow(
                        actions = persistentListOf(
                            MochiSwipeAction(
                                label = tr("Delete"),
                                color = MochiTheme.colorScheme.error,
                                icon = { tint -> MochiIonicon("trash", tint = tint) },
                                // Do not use removesRow: it slides the row out and collapses its height
                                // before the confirmation dialog appears, so tapping Cancel cannot bring
                                // the row back without leaving and reopening the page. Let
                                // refreshBackups() remove it after confirmation instead.
                                onClick = { pendingDelete = listOf(entry) },
                            ),
                            MochiSwipeAction(
                                label = tr("Restore"),
                                color = MochiTheme.colorScheme.primary,
                                icon = { tint -> MochiIonicon("refresh", tint = tint) },
                                onClick = { pendingRestore = entry },
                            ),
                        ),
                    ) {
                        MochiListRow(
                            title = entry.fileName,
                            subtitle = buildString {
                                append(formatDateTime(entry.timestamp))
                                append(" · ")
                                append(formatBytes(entry.size))
                                if (entry.timeSource == BackupTimeSource.STAT) append(tr(" · time taken from file attributes"))
                                append("\nSHA-256 ")
                                append(entry.sha256.take(16))
                                append("…")
                                entry.meta?.let { meta ->
                                    append(tr(" · {0} certificates", meta.certificateCount))
                                    meta.earliestExpiry?.let { append(tr(" · expires {0}", formatDate(it))) }
                                }
                            },
                            leading = { MochiIonicon("archive") },
                            status = {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (entry.valid) {
                                        StatusPill(tr("Structure valid"), MochiTheme.colorScheme.primaryContainer, MochiTheme.colorScheme.onPrimaryContainer)
                                    } else {
                                        StatusPill(tr("Structure invalid"), MochiTheme.colorScheme.errorContainer, MochiTheme.colorScheme.onErrorContainer)
                                    }
                                }
                            },
                            chevron = true,
                            onClick = { selected = entry },
                        )
                    }
                }
            }

            item(key = "prune") {
                MochiListCard(colors = glassListColors()) {
                    MochiListButton(
                        text = tr("Bulk cleanup: keep only the latest {0}", keep),
                        onClick = { pendingPrune = true },
                        colors = glassListColors(),
                    )
                }
            }
        }
    }

    // Details (read-only preview)
    val dialogEntry = lastShown
    MochiDialog(
        visible = selected != null,
        onDismissRequest = { selected = null },
        title = dialogEntry?.fileName.orEmpty(),
        message = dialogEntry?.let { describeBackup(it) },
        actions = persistentListOf(
            MochiDialogAction(tr("Close"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Delete"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    val entry = dialogEntry
                    selected = null
                    if (entry != null) pendingDelete = listOf(entry)
                },
            ),
            MochiDialogAction(
                label = tr("Restore"),
                role = MochiDialogActionRole.Primary,
                onClick = {
                    val entry = dialogEntry
                    selected = null
                    if (entry != null) pendingRestore = entry
                },
            ),
        ),
    )

    // Restore double-confirmation: must specify the target path
    MochiDialog(
        visible = pendingRestore != null,
        onDismissRequest = { pendingRestore = null },
        title = tr("Restore from backup?"),
        message = pendingRestore?.let { entry ->
            buildString {
                appendLine(tr("The following backup will be written back to the device:"))
                appendLine(entry.path)
                appendLine()
                appendLine(tr("Target path:"))
                appendLine(state.targetPath ?: tr("(not determined; cannot restore)"))
                appendLine()
                append(tr("Before restoring, the current keybox.xml is backed up. After writing, the SHA-256 is verified by reading back; if verification fails, it rolls back automatically."))
            }
        },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Confirm restore"),
                role = MochiDialogActionRole.Primary,
                onClick = {
                    val entry = pendingRestore
                    pendingRestore = null
                    if (entry != null) {
                        if (state.targetPath.isNullOrBlank()) {
                            showToast(tr("Replacement target not determined"))
                        } else {
                            viewModel.restoreBackup(entry)
                        }
                    }
                },
            ),
        ),
    )

    // Delete double-confirmation
    MochiDialog(
        visible = pendingDelete != null,
        onDismissRequest = { pendingDelete = null },
        title = if (pendingDelete?.size == 1) tr("Delete this backup?") else tr("Delete backups?"),
        message = pendingDelete?.let { list ->
            buildString {
                appendLine(tr("{0} files will be permanently deleted. This cannot be undone:", list.size))
                list.take(8).forEach { appendLine("· ${it.path}") }
                if (list.size > 8) appendLine(tr("… and {0} more", list.size - 8))
            }
        },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Delete"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    val list = pendingDelete
                    pendingDelete = null
                    if (list != null) viewModel.deleteBackups(list)
                },
            ),
        ),
    )

    // Batch prune double-confirmation
    MochiDialog(
        visible = pendingPrune,
        onDismissRequest = { pendingPrune = false },
        title = tr("Clean up backups?"),
        message = buildString {
            appendLine(tr("The latest {0} backups will be kept in reverse chronological order, and {1} older ones will be deleted.", keep, (entries.size - keep).coerceAtLeast(0)))
            appendLine()
            appendLine(tr("Scanned directories:"))
            backups?.directories?.forEach { appendLine("· $it") }
            appendLine()
            append(tr("Deletion cannot be undone. To keep more, adjust \"Keep latest N\" in Settings first."))
        },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Clean up"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    pendingPrune = false
                    viewModel.pruneBackups()
                },
            ),
        ),
    )
}

private fun describeBackup(entry: BackupEntry): String = buildString {
    appendLine(tr("File: {0}", entry.path))
    appendLine(tr("Time: {0}", formatDateTime(entry.timestamp)))
    appendLine(tr("Size: {0}", formatBytes(entry.size)))
    appendLine("SHA-256: ")
    appendLine(entry.sha256)
    appendLine()
    val meta = entry.meta
    if (meta == null) {
        append(tr("Cannot parse this backup's content."))
    } else {
        appendLine(tr("Structure: {0}", if (meta.valid) tr("Valid") else tr("Invalid ({0})", meta.error ?: tr("Unknown"))))
        appendLine(tr("DeviceID: {0}", meta.deviceId ?: tr("Not declared")))
        appendLine(tr("Algorithm: {0}", meta.algorithm ?: tr("Not declared")))
        appendLine(tr("Certificates: {0}", meta.certificateCount))
        appendLine(tr("Earliest expiry: {0}", meta.expiryText()))
        appendLine()
        append(tr("Restore target: determined by \"Target\", currently {0}", entry.targetPath))
    }
}
