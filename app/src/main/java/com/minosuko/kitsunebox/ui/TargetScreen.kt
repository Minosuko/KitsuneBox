package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.TrickyStoreScanner
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.rows
import ui.feice.mochi.theme.MochiTheme

@Composable
fun TargetScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
) {
    var manual by remember { mutableStateOf(state.targetPath.orEmpty()) }
    val candidates = state.scan?.candidates.orEmpty()
    val scheme = MochiTheme.colorScheme
    val active = state.targetPath
    val load = state.moduleLoad
    val tsName = load?.tsLabel ?: state.scan?.module?.moduleName ?: "Tricky Store"
    val omkName = load?.omkShortLabel ?: "OMK"
    val warning = when {
        load == null -> null
        load.bothEnabled -> tr("When both families are enabled, disable one and reboot the device.")
        load.tsRunningWhileDisabled || load.omkRunningWhileDisabled -> load.detail
        else -> null
    }

    val glassColors = glassListColors()
MochiLazyCompactTitleScaffold(
        title = tr("Target"),
        subtitle = tr("Automatically follows the active module"),
        navigationIcon = navigationIcon,
    ) {
        if (warning != null) {
            mochiListSection(colors = glassColors, key = "target-warning") {
                row(key = "warning") {
                    MochiListRow(
                        title = tr("Note"),
                        subtitle = warning,
                        leading = {
                            MochiLucideIcon(
                                if (load?.bothEnabled == true) "triangle-exclamation-point" else "rotate-cw",
                                tint = if (load?.bothEnabled == true) scheme.error else scheme.tertiary,
                                size = 18.dp,
                            )
                        },
                    )
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "targets",
            header = tr("Write location"),
            footer = tr("Only these two paths are supported; the default is chosen automatically from the running module, with a backup before writing."),
        ) {
            row(key = "tricky-store") {
                val selected = active == TrickyStoreScanner.TS_TARGET
                val installed = load?.tsInstalled ?: (state.scan?.module?.installed == true)
                val running = load?.tsRunning == true
                MochiListRow(
                    title = tsName,
                    subtitle = TrickyStoreScanner.TS_TARGET,
                    value = when {
                        running -> tr("Running")
                        !installed -> tr("Not installed")
                        else -> tr("Installed")
                    },
                    checked = selected,
                    onClick = {
                        viewModel.selectTarget(TrickyStoreScanner.TS_TARGET)
                        showToast(tr("Switched to {0}", tsName))
                    },
                )
            }
            row(key = "oh-my-keymint") {
                val selected = active == TrickyStoreScanner.OMK_TARGET
                val installed = load?.omkInstalled ?: (state.scan?.omk != null)
                val running = load?.omkRunning == true
                MochiListRow(
                    title = omkName,
                    subtitle = TrickyStoreScanner.OMK_TARGET,
                    value = when {
                        running -> tr("Running")
                        !installed -> tr("Not installed")
                        else -> tr("Installed")
                    },
                    checked = selected,
                    onClick = {
                        viewModel.selectTarget(TrickyStoreScanner.OMK_TARGET)
                        showToast(tr("Switched to {0}", omkName))
                    },
                )
            }
        }

        mochiListSection(colors = glassColors,
            key = "candidates",
            header = tr("Discovered keybox.xml files"),
        ) {
            if (candidates.isEmpty()) {
                row(key = "none") {
                    MochiListRow(
                        title = tr("No keybox.xml found"),
                    )
                }
            } else {
                rows(candidates, key = { it.path }) { candidate ->
                    val isDefault = candidate.path == TrickyStoreScanner.PRIMARY_TARGET
                    MochiListRow(
                        title = candidate.path.substringAfterLast('/'),
                        subtitle = buildString {
                            append(candidate.origin)
                            if (isDefault) append(tr(" · default path"))
                            append('\n')
                            append(candidate.path)
                        },
                        value = formatBytes(candidate.size),
                        checked = candidate.path == state.targetPath,
                        status = {
                            if (isDefault) {
                                StatusPill(
                                    tr("Default value"),
                                    MochiTheme.colorScheme.primaryContainer,
                                    MochiTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        },
                        onClick = {
                            viewModel.selectTarget(candidate.path)
                            showToast(tr("Switched to {0}", candidate.path))
                        },
                    )
                }
            }
        }

        mochiListSection(colors = glassColors, 
            key = "manual",
            header = tr("Specify manually"),
        ) {
            row(key = "input") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    MochiTextField(
                        manual,
                        { manual = it },
                        placeholder = "/data/adb/tricky_store/keybox.xml",
                    )
                    Spacer(Modifier.height(12.dp))
                    MochiButton(
                        onClick = {
                            val path = manual.trim()
                            if (path.isNotBlank()) {
                                viewModel.selectTarget(path)
                                showToast(tr("Using manual path"))
                            }
                        },
                    ) { Text(tr("Use this path")) }
                }
            }
        }
    }
}
