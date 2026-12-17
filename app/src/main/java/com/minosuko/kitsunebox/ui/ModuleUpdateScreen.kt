package com.minosuko.kitsunebox.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.BuildConfig
import com.minosuko.kitsunebox.DownloadProgress
import com.minosuko.kitsunebox.core.DownloadedModule
import com.minosuko.kitsunebox.core.ModuleDownloadStore
import com.minosuko.kitsunebox.core.ModuleUpdateItem
import com.minosuko.kitsunebox.core.moduleFileUri
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiProgressRing
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

/**
 * Module update check: manually scans the updateJson in module.prop, compares with the GitHub Release to flag new versions,
 * and downloads into the app private directory; after downloading the package can be opened or deleted. No flashing entry point is provided.
 */
@Composable
fun ModuleUpdateScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenInstallLog: () -> Unit,
    showToast: (String) -> Unit,
) {
    val ui = state.moduleUpdates
    val scheme = MochiTheme.colorScheme

    // Only refreshes the local temp-file list; does not trigger a module scan or go online.
    LaunchedEffect(Unit) { viewModel.refreshDownloadedFiles() }

    // After an install finishes, pop up the result message and clear the state.
    LaunchedEffect(ui.installMessage) {
        val message = ui.installMessage
        if (message != null) {
            showToast(message)
            viewModel.consumeModuleInstallMessage()
        }
    }
    val context = LocalContext.current

    var pendingFile by remember { mutableStateOf<DownloadedModule?>(null) }
    var pendingDelete by remember { mutableStateOf<DownloadedModule?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    fun openFile(file: DownloadedModule) {
        val uri = moduleFileUri(context, file)
        if (uri == null) {
            showToast(tr("The file does not exist or has been deleted"))
            return
        }
        fun intentFor(mime: String) = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intentFor("application/zip")) }
            .onFailure { first ->
                if (first is ActivityNotFoundException) {
                    runCatching { context.startActivity(intentFor("*/*")) }
                        .onFailure { showToast(tr("No app can open this installer package")) }
                } else {
                    showToast(tr("Open failed: {0}", first.message))
                }
            }
    }

    val glassColors = glassListColors()
MochiLazyCompactTitleScaffold(
        title = tr("Update"),
        subtitle = when {
            ui.loading && ui.total > 0 -> tr("Checking {0}/{1}", ui.checked, ui.total)
            ui.loading -> tr("Scanning modules…")
            ui.checkedAt == null -> tr("Tap the button below to check manually")
            else -> tr("{0} modules · {1}", ui.items.size, formatDateTime(ui.checkedAt))
        },
        navigationIcon = navigationIcon,
    ) {
        // KitsuneBox's own release: kept in the same page so one entry point covers every update.
        mochiListSection(
            colors = glassColors,
            key = "app-update",
            header = tr("KitsuneBox"),
            footer = tr("The latest release is read from the project's GitHub page; installs use root like an adb install."),
        ) {
            val update = state.appUpdate
            row(key = "app-status") {
                MochiListRow(
                    title = tr("KitsuneBox app"),
                    subtitle = when {
                        update.downloading -> tr("Downloading update… {0}%", (update.progress * 100).toInt())
                        update.available -> tr("New version available: v{0}", update.latestVersion ?: "?")
                        update.checking -> tr("Checking for updates…")
                        update.checkingError != null -> tr("Update check failed")
                        else -> tr("Up to date")
                    },
                    value = "v${BuildConfig.VERSION_NAME}",
                    destructive = update.checkingError != null,
                    status = {
                        StatusPill(
                            text = when {
                                update.downloading || update.checking -> tr("Checking")
                                update.available -> tr("Update available")
                                update.checkingError != null -> tr("Cannot check")
                                else -> tr("Up to date")
                            },
                            containerColor = if (update.available) {
                                scheme.primaryContainer
                            } else {
                                scheme.surfaceVariant
                            },
                            contentColor = if (update.available) {
                                scheme.onPrimaryContainer
                            } else {
                                scheme.onSurfaceVariant
                            },
                            compact = true,
                        )
                    },
                )
            }
            if (update.downloading) {
                row(key = "app-progress") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    ) {
                        KitsuneProgressBar(update.progress)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            tr("{0}% · the installer opens when the download finishes", (update.progress * 100).toInt()),
                            style = MochiTheme.textStyles.footnote,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
            row(key = "app-actions") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    if (update.available && update.apkUrl != null) {
                        MochiButton(
                            onClick = { viewModel.downloadAndInstallAppUpdate() },
                            style = MochiButtonStyle.Filled,
                            enabled = !update.downloading && !update.checking,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(tr("Download and install v{0}", update.latestVersion ?: ""))
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    MochiButton(
                        onClick = { viewModel.checkAppUpdate(manual = true) },
                        style = MochiButtonStyle.Tonal,
                        enabled = !update.downloading && !update.checking,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(tr("Check for updates"))
                    }
                }
            }
        }

        mochiListSection(colors = glassColors, 
            key = "check",
            header = tr("Update check"),
            footer = tr("Rechecks reuse recent results. GitHub release metadata is cached for six hours."),
        ) {
            row(key = "refresh") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    MochiButton(
                        onClick = { viewModel.loadModuleUpdates(manual = true) },
                        style = MochiButtonStyle.Filled,
                        enabled = !ui.loading,
                    ) { Text(if (ui.loading) tr("Checking updates...") else tr("Check for updates")) }
                }
            }
            if (ui.loading) {
                row(key = "check-progress") {
                    CheckProgress(checked = ui.checked, total = ui.total)
                }
            }
            if (ui.error != null) {
                row(key = "error") {
                    MochiListRow(
                        title = tr("Check failed"),
                        subtitle = ui.error,
                        destructive = true,
                        leading = { MochiLucideIcon("circle-exclamation-point") },
                    )
                }
            }
        }

        mochiListSection(colors = glassColors, 
            key = "modules",
            header = tr("Installed modules ({0})", ui.items.size),
            footer = tr("Modules with updates appear first, and modules without updateJson appear last. Download progress is shown on each module's own row."),
        ) {
            if (ui.items.isEmpty() && !ui.loading) {
                row(key = "empty") {
                    MochiListRow(
                        title = if (ui.error != null) tr("Cannot list modules") else tr("Not checked yet (updates)"),
                        subtitle = if (ui.error != null) {
                            tr("Once Root permission is granted, tap \"Check for updates\" to scan the module directory.")
                        } else {
                            tr("This page does not go online automatically; tap \"Check for updates\" to start.")
                        },
                    )
                }
            }
            ui.items.forEach { item ->
                row(key = "module-${item.module.id}") {
                    // No longer blur the whole block with mochiBlur: only the MochiListRow value (the version number) uses the library's
                    // ListBlurText for the blurred swap, while titles, labels, buttons and progress stay sharp.
                    Column(Modifier.fillMaxWidth()) {
                        ModuleUpdateRow(item, checking = ui.loading)

                        val progress = ui.downloading[item.module.id]
                        if (progress != null) {
                            DownloadProgressRow(progress, scheme.onSurfaceVariant) {
                                viewModel.cancelModuleDownload(item.module.id)
                            }
                        } else if (!ui.loading) {
                            val downloaded = ModuleDownloadStore.forModule(ui.files, item.module.id)
                            if (downloaded != null) {
                                val installing = ui.installingId == item.module.id
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    MochiButton(
                                        onClick = {
                                            viewModel.installModuleUpdate(downloaded)
                                            onOpenInstallLog()
                                        },
                                        style = MochiButtonStyle.Filled,
                                        enabled = !installing && state.root?.granted == true,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(if (installing) tr("Installing…") else tr("Install"))
                                    }
                                    MochiButton(
                                        onClick = { pendingDelete = downloaded },
                                        style = MochiButtonStyle.Tonal,
                                        enabled = !installing,
                                        modifier = Modifier.weight(1f),
                                    ) { Text(tr("Delete")) }
                                }
                            } else if (item.canDownload && item.hasUpdate) {
                                MochiButton(
                                    onClick = { viewModel.downloadModuleUpdate(item) },
                                    style = MochiButtonStyle.Tonal,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                                ) { Text(tr("Update")) }
                            }
                        }
                    }
                }
            }
        }

        mochiListSection(colors = glassColors, 
            key = "files",
            header = tr("Temporary download files ({0})", ui.files.size),
            footer = tr("Files are stored in this app's private directory and are not written to /data/adb. Deletion cannot be undone."),
        ) {
            if (ui.files.isEmpty()) {
                row(key = "no-files") {
                    MochiListRow(title = tr("No temporary files"), subtitle = tr("Completed module zips will appear here"))
                }
            }
            ui.files.forEach { file ->
                row(key = "file-${file.path}") {
                    MochiListRow(
                        title = file.name,
                        subtitle = buildString {
                            append(formatBytes(file.size)).append(" - ").append(formatDateTime(file.modifiedAt))
                            append('\n')
                            append(
                                if (file.sha256 != null) {
                                    "SHA-256 ${file.sha256.take(16)}…"
                                } else {
                                    tr("SHA-256 unknown (downloaded by an older build)")
                                }
                            )
                        },
                        value = tr("Manage"),
                        chevron = true,
                        leading = { MochiLucideIcon("archive") },
                        onClick = { pendingFile = file },
                    )
                }
            }
            if (ui.files.isNotEmpty()) {
                row(key = "clear") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    ) {
                        MochiButton(
                            onClick = { confirmClear = true },
                            style = MochiButtonStyle.Tonal,
                        ) { Text(tr("Clear all temporary files")) }
                    }
                }
            }
        }
    }

    // Temp-file management: only open and delete; no flashing entry point.
    MochiDialog(
        visible = pendingFile != null,
        onDismissRequest = { pendingFile = null },
        title = tr("Downloaded packages"),
        message = pendingFile?.let { file ->
            tr("{0}\n{1} - {2}\n\nPath: {3}", file.name, formatBytes(file.size), formatDateTime(file.modifiedAt), file.path)
        },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Delete"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    val file = pendingFile
                    pendingFile = null
                    if (file != null) pendingDelete = file
                },
            ),
            MochiDialogAction(
                label = tr("Open"),
                role = MochiDialogActionRole.Primary,
                onClick = {
                    val file = pendingFile
                    pendingFile = null
                    if (file != null) openFile(file)
                },
            ),
        ),
    )

    // Delete double-confirmation
    MochiDialog(
        visible = pendingDelete != null,
        onDismissRequest = { pendingDelete = null },
        title = tr("Delete temporary file?"),
        message = pendingDelete?.let { file ->
            tr("The installer package in this app's private directory will be permanently deleted:\n{0}\n\nDeletion cannot be undone, but installed modules are not affected.", file.path)
        },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Confirm delete"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    val file = pendingDelete
                    pendingDelete = null
                    if (file != null) viewModel.deleteDownloaded(file)
                },
            ),
        ),
    )

    // One-tap clear double-confirmation
    MochiDialog(
        visible = confirmClear,
        onDismissRequest = { confirmClear = false },
        title = tr("Clear all temporary files?"),
        message = tr("{0} downloaded packages will be deleted. This cannot be undone. Installed modules are not affected.", ui.files.size),
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Delete all"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    confirmClear = false
                    viewModel.clearDownloaded()
                },
            ),
        ),
    )
}

/** Progress is drawn directly in each module's row; no separate "downloading" section is used anymore. */
@Composable
private fun DownloadProgressRow(
    progress: DownloadProgress,
    secondaryColor: Color,
    onCancel: () -> Unit,
) {
    // Each chunk of data updates fraction; a short animation is added so the progress bar moves continuously rather than jumping step by step.
    val animated by animateFloatAsState(
        targetValue = progress.fraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 180),
        label = "download-progress",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // When the server gives no Content-Length, use indeterminate progress (spinner) rather than pretending it's 0%.
            MochiProgressRing(
                progress = if (progress.total > 0) animated else null,
                size = 30.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(progress.name, style = MochiTheme.textStyles.bodyMedium)
                Text(
                    if (progress.total > 0) {
                        "${formatBytes(progress.read)} / ${formatBytes(progress.total)} · ${(progress.fraction * 100).toInt()}%"
                    } else {
                        tr("{0} downloaded", formatBytes(progress.read))
                    },
                    style = MochiTheme.textStyles.footnote,
                    color = secondaryColor,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (progress.total > 0) {
            KitsuneProgressBar(animated)
        }
        Spacer(Modifier.height(10.dp))
        MochiButton(
            onClick = onCancel,
            style = MochiButtonStyle.Tonal,
        ) { Text(tr("Cancel download")) }
    }
}

@Composable
private fun ModuleUpdateRow(item: ModuleUpdateItem, checking: Boolean) {
    val scheme = MochiTheme.colorScheme
    val status = when {
        checking -> tr("Checking (updates)") to false
        item.module.updateJson.isNullOrBlank() -> tr("No update source") to false
        item.error != null && !item.canDownload -> tr("Cannot check") to true
        item.hasUpdate -> tr("New version available") to false
        else -> tr("Up to date") to false
    }
    // The subtitle is the current version already known from the local scan; during the check it need not change and should not be blurred.
    val currentVersion = tr("Current {0}", item.module.version ?: tr("Unknown"))
    // Only this value changes before and after the check: the MochiListRow value slot goes through the library's ListBlurText,
    // so only this text gets the blurred swap (like the home page's "granted -> checking"); everything else stays sharp throughout.
    val valueText = when {
        checking -> tr("Checking")
        item.module.updateJson.isNullOrBlank() -> tr("No source")
        item.error != null -> tr("Failed")
        item.latestVersion != null -> item.latestVersion
        else -> tr("Latest")
    }
    MochiListRow(
        title = item.module.name,
        subtitle = currentVersion,
        value = valueText,
        destructive = status.second,
        status = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill(
                    text = status.first,
                    containerColor = if (item.hasUpdate && !checking) {
                        scheme.primaryContainer
                    } else {
                        scheme.surfaceVariant
                    },
                    contentColor = if (item.hasUpdate && !checking) {
                        scheme.onPrimaryContainer
                    } else {
                        scheme.onSurfaceVariant
                    },
                    compact = true,
                )
            }
        },
    )
}

/** Live progress while checking updates: progress ring + done/total + progress bar. */
@Composable
private fun CheckProgress(checked: Int, total: Int) {
    val fraction = if (total > 0) checked.toFloat() / total.toFloat() else 0f
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 180),
        label = "check-progress",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MochiProgressRing(
                progress = if (total > 0) animated else null,
                size = 28.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(tr("Checking modules"), style = MochiTheme.textStyles.bodyMedium)
                Text(
                    if (total > 0) tr("Checked {0} / {1}", checked, total) else tr("Reading module list…"),
                    style = MochiTheme.textStyles.footnote,
                    color = MochiTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (total > 0) {
            Spacer(Modifier.height(10.dp))
            KitsuneProgressBar(animated)
        }
    }
}
