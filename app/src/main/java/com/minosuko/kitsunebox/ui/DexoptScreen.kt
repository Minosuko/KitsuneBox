package com.minosuko.kitsunebox.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.DexoptUi
import com.minosuko.kitsunebox.core.DexoptMode
import com.minosuko.kitsunebox.core.DexoptScope
import com.minosuko.kitsunebox.core.DexoptThreads
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiChipGroup
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiProgressRing
import ui.feice.mochi.basic.MochiStepSlider
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

/**
 * dex2oat compile: choose the scope (user apps / all apps), mode (quicken / speed-profile / speed), threads (system level / 2 / 4 / 8 / all).
 * The start button is at the top with a small summary of the current settings below; progress is shown live and persisted, and can be resumed after interruption.
 */
// REQUEST_IGNORE_BATTERY_OPTIMIZATIONS is the point of the keep-alive row: compilation must
// survive doze on devices that kill background work. Sideloaded root tool, not a Play app.
@SuppressLint("BatteryLife")
@Composable
fun DexoptScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
) {
    // Once Root is ready, if the accessibility keep-alive has been disabled by the system, it is re-enabled automatically via Root (the first time is still manual).
    LaunchedEffect(state.root?.granted) {
        if (state.root?.granted == true) viewModel.autoEnableAccessibility()
    }

    val ui = state.dexopt
    val runtime = ui.runtime
    val context = LocalContext.current
    val scheme = MochiTheme.colorScheme

    var permissionTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionTick++
                viewModel.loadDexoptApps(force = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationGranted = remember(permissionTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
    }
    val batteryIgnored = remember(permissionTick) {
        (context.getSystemService(PowerManager::class.java))
            ?.isIgnoringBatteryOptimizations(context.packageName) == true
    }
    val accessibilityOn = remember(permissionTick) {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        enabled.contains("${context.packageName}/com.minosuko.kitsunebox.core.KeepAliveService")
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionTick++
        if (!granted) showToast(tr("No notification permission; compilation progress is only visible in the app"))
    }

    var confirmClearJob by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val scopeCount = if (ui.scope.includeSystem) ui.apps.size else ui.apps.count { !it.isSystem }

    val glassColors = glassListColors()
MochiLazyCompactTitleScaffold(
        title = tr("dex2oat Compile"),
        subtitle = when {
            runtime.running -> tr("Compiling {0}/{1}", runtime.done + runtime.failed, runtime.total)
            ui.savedJob?.remaining()?.isNotEmpty() == true -> tr("An unfinished task exists; you can continue")
            else -> tr("Choose the options, then tap \"Start compiling\" at the top")
        },
        navigationIcon = navigationIcon,
    ) {
        // Start compile + current settings summary (very top)
        item(key = "start") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                MochiButton(
                    onClick = { viewModel.startDexopt() },
                    style = MochiButtonStyle.Filled,
                    enabled = !runtime.running && !ui.loadingApps && scopeCount > 0 && state.root?.granted == true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when {
                            state.root?.granted != true -> tr("Root permission required")
                            runtime.running -> tr("Compiling…")
                            scopeCount == 0 -> tr("No apps to compile")
                            else -> tr("Starting compilation of {0} apps", scopeCount)
                        },
                    )
                }
                Text(
                    tr("Scope: {0} ({1}) · Mode: {2} · Threads: {3}", ui.scope.label, scopeCount, ui.mode.label, ui.threads.label),
                    style = MochiTheme.textStyles.footnote,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                runtime.threadNote?.let { note ->
                    Text(
                        note,
                        style = MochiTheme.textStyles.footnote,
                        color = scheme.error,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (ui.loadingApps) {
                    Text(
                        tr("Reading app list…"),
                        style = MochiTheme.textStyles.footnote,
                        color = scheme.outline,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                } else if (ui.apps.isEmpty()) {
                    Text(
                        ui.error ?: tr("No apps to compile"),
                        style = MochiTheme.textStyles.footnote,
                        color = scheme.onSurfaceVariant,
                    )
                    MochiButton(
                        onClick = { viewModel.loadDexoptApps(force = true) },
                        style = MochiButtonStyle.Tonal,
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text(tr("Reload app list")) }
                }
            }
        }

        // Running / paused / completed status card
        DexoptStatusCard(
            ui = ui,
            onPause = { viewModel.pauseDexopt() },
            onResume = { viewModel.resumeDexopt() },
            onDiscard = { confirmDiscard = true },
        )

        mochiListSection(colors = glassColors,
            key = "scope",
            header = tr("Compilation scope"),
        ) {
            row(key = "scope-chips") {
                MochiChipGroup(
                    modifier = Modifier.fillMaxWidth(),
                    wrap = true,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    DexoptScope.entries.forEach { scope ->
                        val count = if (scope.includeSystem) ui.apps.size else ui.apps.count { !it.isSystem }
                        MochiChip(
                            label = "${scope.label}${tr(" (")}$count${tr(")")}",
                            selected = ui.scope == scope,
                            onClick = { viewModel.setDexoptScope(scope) },
                        )
                    }
                }
            }
        }

        mochiListSection(colors = glassColors, key = "mode", header = tr("Compilation mode")) {
            row(key = "mode-slider") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    MochiStepSlider(
                        value = DexoptMode.entries.indexOf(ui.mode),
                        onValueChange = { index ->
                            DexoptMode.entries.getOrNull(index)?.let(viewModel::setDexoptMode)
                        },
                        count = DexoptMode.entries.size,
                        enabled = !runtime.running,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MochiLucideIcon(ui.mode.iconName)
                        Spacer(Modifier.width(6.dp))
                        Text(ui.mode.label, style = MochiTheme.textStyles.bodyLarge)
                    }
                    Text(
                        ui.mode.description,
                        style = MochiTheme.textStyles.footnote,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        mochiListSection(colors = glassColors,
            key = "threads",
            header = tr("Compilation threads"),
        ) {
            row(key = "thread-slider") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    MochiStepSlider(
                        value = DexoptThreads.entries.indexOf(ui.threads),
                        onValueChange = { index ->
                            DexoptThreads.entries.getOrNull(index)?.let(viewModel::setDexoptThreads)
                        },
                        count = DexoptThreads.entries.size,
                        enabled = !runtime.running,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MochiLucideIcon(ui.threads.iconName)
                        Spacer(Modifier.width(6.dp))
                        Text(ui.threads.label, style = MochiTheme.textStyles.bodyLarge)
                    }
                }
            }
        }

        mochiListSection(colors = glassColors,
            key = "permissions",
            header = tr("Permissions and keep-alive"),
        ) {
            row(key = "notif") {
                MochiListRow(
                    title = tr("Notification permission"),
                    subtitle = tr("The foreground service needs to show progress in the notification bar"),
                    value = if (notificationGranted) tr("Granted") else tr("Not granted"),
                    destructive = !notificationGranted,
                    trailing = if (!notificationGranted) {
                        {
                            MochiButton(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        showToast(tr("This system does not require separate notification permission"))
                                    }
                                },
                                style = MochiButtonStyle.Tonal,
                            ) { Text(tr("Grant")) }
                        }
                    } else null,
                )
            }
            row(key = "battery") {
                MochiListRow(
                    title = tr("Unrestricted background"),
                    subtitle = tr("Add to the battery optimization allowlist to avoid interruptions"),
                    value = if (batteryIgnored) tr("Added") else tr("Not added"),
                    destructive = !batteryIgnored,
                    trailing = if (!batteryIgnored) {
                        {
                            MochiButton(
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        "package:${context.packageName}".toUri(),
                                    )
                                    runCatching { context.startActivity(intent) }
                                        .onFailure { showToast(tr("The system provides no battery optimization settings page")) }
                                },
                                style = MochiButtonStyle.Tonal,
                            ) { Text(tr("Open settings")) }
                        }
                    } else null,
                )
            }
            row(key = "accessibility") {
                MochiListRow(
                    title = tr("Accessibility keep-alive"),
                    subtitle = tr("Only used to raise process priority; does not read screen content"),
                    value = if (accessibilityOn) tr("Enabled") else tr("Disabled"),
                    destructive = !accessibilityOn,
                    trailing = {
                        MochiButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }.onFailure { showToast(tr("Cannot open accessibility settings")) }
                            },
                            style = MochiButtonStyle.Tonal,
                        ) { Text(tr("Enable")) }
                    },
                )
            }
        }

        if (ui.reports.isNotEmpty()) {
            mochiListSection(colors = glassColors,
                key = "reports",
                header = tr("Compilation report"),
            ) {
                // Index-suffixed row keys: a stored report id can repeat (see DexoptReportStore),
                // and duplicate LazyColumn keys crash the list.
                ui.reports.asReversed().take(10).forEachIndexed { index, report ->
                    row(key = "report-${report.id}-$index") {
                        MochiListRow(
                            title = formatDateTime(report.finishedAt),
                            subtitle = tr("Succeeded {0} · Failed {1} · {2}", report.done, report.failed, threadLabel(report.threads)),
                            value = if (report.failed == 0) tr("All succeeded") else tr("Some failed"),
                            destructive = report.failed > 0,
                        )
                    }
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }

    MochiDialog(
        visible = confirmDiscard,
        onDismissRequest = { confirmDiscard = false },
        title = tr("Discard the unfinished task?"),
        message = tr("The record of compiled apps will be cleared, and you'll need to start over next time."),
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Discard"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    confirmDiscard = false
                    viewModel.clearDexoptJob()
                },
            ),
        ),
    )

    MochiDialog(
        visible = confirmClearJob,
        onDismissRequest = { confirmClearJob = false },
        title = tr("Clear the task record?"),
        message = tr("Only the completion record is cleared; nothing is recompiled and no system settings are restored."),
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Clear"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    confirmClearJob = false
                    viewModel.clearDexoptJob()
                },
            ),
        ),
    )
}

private fun LazyListScope.DexoptStatusCard(
    ui: DexoptUi,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
) {
    val runtime = ui.runtime
    val saved = ui.savedJob

    when {
        runtime.running -> runningItem(runtime, onPause)

        saved == null -> item {
            MochiListRow(
                title = tr("Not started"),
                subtitle = tr("Choose scope, mode, and threads, then tap \"Start compiling\" at the top."),
                leading = { MochiLucideIcon("box") },
            )
        }

        saved.finished -> finishedItem(saved, onDiscard)

        else -> pausedItem(saved, onResume, onDiscard)
    }
}

private fun LazyListScope.runningItem(runtime: com.minosuko.kitsunebox.core.DexoptRuntime, onPause: () -> Unit) {
    item {
        val scheme = MochiTheme.colorScheme
        val fraction = if (runtime.total > 0) {
            (runtime.done + runtime.failed).toFloat() / runtime.total.toFloat()
        } else 0f
        val animated by animateFloatAsState(
            targetValue = fraction.coerceIn(0f, 1f),
            animationSpec = tween(200),
            label = "dexopt-progress",
        )
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MochiProgressRing(progress = animated, size = 34.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(runtime.currentLabel ?: tr("Preparing…"), style = MochiTheme.textStyles.bodyLarge)
                    Text(
                        tr("{0} / {1} · Failed {2}", runtime.done + runtime.failed, runtime.total, runtime.failed),
                        style = MochiTheme.textStyles.footnote,
                        color = scheme.onSurfaceVariant,
                    )
                }
                MochiButton(onClick = onPause, style = MochiButtonStyle.Tonal) { Text(tr("Pause")) }
            }
            Spacer(Modifier.height(10.dp))
            // Segmented progress: compiled uses the primary color, failed uses the error color and
            // the rest stays on the track color, which carries more information than a solid bar.
            val barTotal = runtime.total.coerceAtLeast(1)
            SegmentedProgress(
                done = (runtime.done.toFloat() / barTotal).coerceIn(0f, 1f),
                failed = (runtime.failed.toFloat() / barTotal).coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
            )
            runtime.currentPackage?.let {
                Text(
                    it,
                    style = MochiTheme.textStyles.footnote.copy(fontFamily = FontFamily.Monospace),
                    color = scheme.outline,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

private fun LazyListScope.pausedItem(
    saved: com.minosuko.kitsunebox.core.DexoptJob,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
) {
    item {
        val scheme = MochiTheme.colorScheme
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            Text(tr("The previous task is unfinished"), style = MochiTheme.textStyles.bodyLarge)
            Text(
                tr("Completed {0} / {1}, {2} apps remaining", saved.done.size, saved.packages.size, saved.remaining().size),
                style = MochiTheme.textStyles.footnote,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MochiButton(onClick = onResume, style = MochiButtonStyle.Filled) { Text(tr("Continue")) }
                MochiButton(onClick = onDiscard, style = MochiButtonStyle.Tonal) { Text(tr("Discard")) }
            }
        }
    }
}

private fun LazyListScope.finishedItem(
    saved: com.minosuko.kitsunebox.core.DexoptJob,
    onDiscard: () -> Unit,
) {
    item {
        val scheme = MochiTheme.colorScheme
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            Text(tr("Compilation complete"), style = MochiTheme.textStyles.bodyLarge)
            Text(
                tr("Succeeded {0} · Failed {1}", saved.done.size, saved.failed.size),
                style = MochiTheme.textStyles.footnote,
                color = if (saved.failed.isEmpty()) scheme.onSurfaceVariant else scheme.error,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (saved.failed.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                MochiButton(onClick = onDiscard, style = MochiButtonStyle.Tonal) { Text(tr("Clear record")) }
            }
        }
    }

    // Failure details: expands each failed app's specific reason for easy troubleshooting.
    saved.failed.forEach { (pkg, error) ->
        item(key = "fail-$pkg") {
            MochiListRow(
                title = saved.labels[pkg] ?: pkg,
                subtitle = error,
                destructive = true,
                leading = { MochiLucideIcon("circle-exclamation-point") },
            )
        }
    }
}

private val DexoptMode.iconName: String
    get() = when (this) {
        DexoptMode.QUICKEN -> "zap"
        DexoptMode.SPEED_PROFILE -> "flame"
        DexoptMode.SPEED -> "gauge"
    }

private val DexoptThreads.iconName: String
    get() = when (this) {
        DexoptThreads.SYSTEM -> "settings"
        DexoptThreads.ALL -> "zap"
        else -> "sliders-horizontal"
    }

private fun threadLabel(threads: Int): String =
    DexoptThreads.entries.firstOrNull { it.value == threads }?.label ?: tr("System default")

/**
 * Three-segment progress bar: compiled (primary) / failed (error) / remaining (track color).
 * The theme's progress bar is single-color, so this is assembled manually to show at a glance how
 * much of the work failed.
 */
@Composable
private fun SegmentedProgress(done: Float, failed: Float, modifier: Modifier = Modifier) {
    val scheme = MochiTheme.colorScheme
    val remain = (1f - done - failed).coerceAtLeast(0f)
    Row(
        modifier
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(scheme.surfaceVariant),
    ) {
        if (done > 0f) Box(Modifier.weight(done).fillMaxHeight().background(scheme.primary))
        if (failed > 0f) Box(Modifier.weight(failed).fillMaxHeight().background(scheme.error))
        if (remain > 0f) Box(Modifier.weight(remain).fillMaxHeight())
    }
}
