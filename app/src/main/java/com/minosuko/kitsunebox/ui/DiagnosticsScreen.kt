package com.minosuko.kitsunebox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.BuildConfig
import com.minosuko.kitsunebox.core.CrashStore
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.core.LogEntry
import com.minosuko.kitsunebox.core.LogLevel
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiChipGroup
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.list.rows

/** Rows rendered in the log list; the full buffer stays available via the export/copy actions. */
private const val LOG_PREVIEW_LIMIT = 200

@Composable
fun DiagnosticsScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val log by DiagLog.entries.collectAsState()
    var crashReport by remember { mutableStateOf(CrashStore.read(context)) }
    // The log entry the user tapped, whose full (untruncated) message is shown in a dialog.
    var selectedLogEntry by remember { mutableStateOf<LogEntry?>(null) }
    var errorsOnly by rememberSaveable { mutableStateOf(false) }
    val filteredLog = remember(log, errorsOnly) {
        if (errorsOnly) log.filter { it.level != LogLevel.INFO } else log
    }
    val scope = rememberCoroutineScope()
    val saveReport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            val report = buildReport(
                state,
                filteredLog,
                crashReport,
                if (errorsOnly) tr("Errors and warnings only") else tr("All"),
            )
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val output = context.contentResolver.openOutputStream(uri) ?: return@runCatching false
                        output.bufferedWriter(Charsets.UTF_8).use { it.write(report) }
                        true
                    }.getOrDefault(false)
                }
                showToast(if (saved) tr("Diagnostics report saved") else tr("Could not save diagnostics report"))
            }
        }
    }
    // Cap the rendered rows: compositing 600 glass list rows is measurably slower, and the tail
    // of the log is rarely what anyone reads.
    val visibleLog = remember(filteredLog) { filteredLog.asReversed().take(LOG_PREVIEW_LIMIT) }

    fun copyToClipboard(text: String, label: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("KitsuneBox", text))
        showToast(label)
    }

    val glassColors = glassListColors()
    MochiLazyCompactTitleScaffold(
        title = tr("Diagnostics"),
        subtitle = tr("Environment and logs"),
        navigationIcon = navigationIcon,
        actions = {
            MochiBarGroup(navId = "diag.actions") {
                MochiBarGroupItem(
                    onClick = {
                        copyToClipboard(buildReport(state, log, crashReport), tr("All logs copied"))
                    },
                    navId = "diag.actions",
                    contentKey = "copy",
                ) { MochiLucideIcon("copy", contentDescription = tr("Copy all logs")) }
                MochiBarGroupItem(
                    onClick = {
                        val errors = log.filter { it.level != LogLevel.INFO }
                        copyToClipboard(
                            buildReport(state, errors, crashReport, tr("Errors and warnings only")),
                            tr("Error logs copied"),
                        )
                    },
                    navId = "diag.actions",
                    contentKey = "copy-errors",
                ) { MochiLucideIcon("circle-exclamation-point", contentDescription = tr("Copy error logs")) }
            }
        },
    ) {
        mochiListSection(colors = glassColors, key = "env", header = tr("Environment")) {
            row(key = "version") {
                MochiListRow(tr("App version"), value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            }
            row(key = "android") {
                MochiListRow(tr("System"), value = state.root?.androidVersion ?: tr("Unknown"), subtitle = state.root?.deviceModel)
            }
            row(key = "root") {
                MochiListRow(
                    title = "Root",
                    value = if (state.root?.granted == true) tr("Authorized") else tr("Not authorized"),
                    subtitle = state.root?.manager?.let { "$it\n${state.root.message ?: state.root.uid.orEmpty()}" }
                        ?: state.root?.message,
                )
            }
            row(key = "target") {
                MochiListRow(tr("Target"), subtitle = state.targetPath ?: tr("Not determined"))
            }
            row(key = "log-count") {
                MochiListRow(tr("Log entries"), value = "${log.size}")
            }
        }

        mochiListSection(colors = glassColors,
            key = "actions",
            header = tr("Maintenance"),
        ) {
            row(key = "export") {
                MochiListRow(
                    title = tr("Save diagnostics report"),
                    leading = { MochiLucideIcon("download") },
                    onClick = { saveReport.launch("KitsuneBox-diagnostics.txt") },
                )
            }
            row(key = "clear") {
                MochiListRow(
                    title = tr("Clear logs"),
                    destructive = true,
                    onClick = {
                        viewModel.clearLog()
                        showToast(tr("Logs cleared"))
                    },
                )
            }
            if (crashReport != null) {
                row(key = "crash-clear") {
                    MochiListRow(
                        title = tr("Clear last crash report"),
                        onClick = {
                            CrashStore.clear(context)
                            crashReport = null
                            showToast(tr("Crash report cleared"))
                        },
                    )
                }
            }
        }

        if (crashReport != null) {
            mochiListSection(colors = glassColors,
                key = "crash",
                header = tr("Last crash"),
            ) {
                row(key = "crash-body") {
                    MochiListRow(
                        title = tr("Crash report"),
                        subtitle = crashReport?.take(1200),
                        destructive = true,
                    )
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "logs",
            header = tr("Recent logs"),
        ) {
            row(key = "log-filter") {
                MochiChipGroup(wrap = true, contentPadding = PaddingValues(12.dp)) {
                    MochiChip(tr("All"), selected = !errorsOnly, onClick = { errorsOnly = false })
                    MochiChip(
                        tr("Errors and warnings only"),
                        selected = errorsOnly,
                        onClick = { errorsOnly = true },
                    )
                }
            }
            if (log.isEmpty()) {
                row(key = "empty") { MochiListRow(tr("No logs yet"), subtitle = tr("Actions will leave records here")) }
            } else if (visibleLog.isEmpty()) {
                row(key = "no-matches") { MochiListRow(tr("(No logs)")) }
            } else {
                rows(count = visibleLog.size, key = { index -> index }) { index ->
                    val entry = visibleLog[index]
                    MochiListRow(
                        // A 400-character long title would stretch to a dozen lines; as you scroll, every entry would need text relayout.
                        // Compress it into a single-line preview; tapping the row shows the full message.
                        title = entry.message.replace('\n', ' ').take(120),
                        subtitle = "${DiagLog.clock(entry.time)}  ${entry.level.name}  ${entry.scope}",
                        destructive = entry.level == LogLevel.ERROR,
                        onClick = { selectedLogEntry = entry },
                    )
                }
            }
        }
    }

    // Full, untruncated message for the log entry the user tapped.
    if (selectedLogEntry != null) {
        val entry = selectedLogEntry!!
        MochiDialog(
            visible = true,
            onDismissRequest = { selectedLogEntry = null },
            title = tr("Log details"),
            message = buildString {
                append("${DiagLog.clock(entry.time)}  ${entry.level.name}  ${entry.scope}")
                append('\n')
                append(entry.message)
            },
            actions = persistentListOf(
                MochiDialogAction(
                    label = tr("Copy"),
                    role = MochiDialogActionRole.Default,
                    onClick = {
                        copyToClipboard(entry.format(), tr("Log copied"))
                        selectedLogEntry = null
                    },
                ),
                MochiDialogAction(
                    label = tr("Close"),
                    role = MochiDialogActionRole.Cancel,
                    onClick = { selectedLogEntry = null },
                ),
            ),
        )
    }
}

private fun buildReport(
    state: AppState,
    log: List<com.minosuko.kitsunebox.core.LogEntry>,
    crashReport: String?,
    filterLabel: String = tr("All"),
): String {
    val header = buildString {
        appendLine(tr("KitsuneBox diagnostics report"))
        appendLine(tr("Version: {0} ({1})", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
        appendLine(tr("Package: {0}", BuildConfig.APPLICATION_ID))
        appendLine(tr("System: {0} / {1}", state.root?.androidVersion ?: tr("Unknown"), state.root?.deviceModel ?: tr("Unknown")))
        appendLine(tr("Root: {0} / {1}", if (state.root?.granted == true) tr("Authorized") else tr("Not authorized"), state.root?.manager ?: tr("Unknown")))
        appendLine(tr("Replacement target: {0}", state.targetPath ?: tr("Undetermined")))
        appendLine(tr("Module: {0}", if (state.scan?.module?.installed == true) tr("Installed {0}", state.scan.module.version ?: "") else tr("Not installed")))
        appendLine(tr("Filter: {0}", filterLabel))
    }
    return buildString {
        appendLine(DiagLog.dump(header, log))
        if (crashReport != null) {
            appendLine()
            appendLine(tr("===== Last crash ====="))
            appendLine(DiagLog.redact(crashReport))
        }
    }
}
