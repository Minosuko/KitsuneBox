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
import ui.feice.mochi.list.rows
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

@Composable
fun TargetScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
) {
    var manual by remember { mutableStateOf(state.targetPath.orEmpty()) }
    val candidates = state.scan?.candidates.orEmpty()

    val glassColors = glassListColors()
MochiLazyCompactTitleScaffold(
        title = tr("Target"),
        subtitle = tr("Determines where keybox.xml is written (target)"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors, 
            key = "candidates",
            header = tr("Discovered keybox.xml files"),
            footer = tr("Once selected, all downloads are written to this path. The original file is backed up before replacement, and validation failures roll back automatically."),
        ) {
            if (candidates.isEmpty()) {
                row(key = "none") {
                    MochiListRow(
                        title = tr("No keybox.xml found"),
                        subtitle = tr("Confirm Tricky Store is installed and the device has rebooted, or specify a path manually below"),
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
            footer = tr("Only used when automatic scanning finds nothing. The path must end with keybox.xml."),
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
