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
import com.minosuko.kitsunebox.data.KeyboxRepository
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiDropdown
import ui.feice.mochi.basic.MochiItem
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

/**
 * Keybox update subtab: automatic refresh of the keybox module's keybox.xml with a primary and a
 * fallback source (RKP-rooted keyboxes first, free community keyboxes second) plus a manual
 * "Update now" action.
 */
@Composable
fun KeyboxUpdateScreen(
    settings: com.minosuko.kitsunebox.data.AppSettings,
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
) {
    val glassColors = glassListColors()
    val sourceLabels = persistentListOf(
        tr("RKP (prefer RKP-rooted)"),
        tr("CDI_Leaf seed"),
        KeyboxRepository.EVOKER_TITLE,
        KeyboxRepository.KOWX712_TITLE,
    )
    fun indexOf(id: String): Int = when (id) {
        KeyboxRepository.RKP_ID -> 0
        KeyboxRepository.CDI_ID -> 1
        KeyboxRepository.EVOKER_ID -> 2
        else -> 3
    }
    fun idOf(index: Int): String = when (index) {
        0 -> KeyboxRepository.RKP_ID
        1 -> KeyboxRepository.CDI_ID
        2 -> KeyboxRepository.EVOKER_ID
        else -> KeyboxRepository.KOWX712_ID
    }

    MochiLazyCompactTitleScaffold(
        title = tr("Keybox update"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(
            colors = glassColors,
            key = "auto",
            header = tr("Automatic update"),
        ) {
            row(key = "toggle") {
                MochiListRow(
                    title = tr("Auto update keybox"),
                    trailing = { MochiSwitch(settings.keyboxAutoUpdate, { viewModel.setKeyboxAutoUpdate(it) }) },
                )
            }
            row(key = "last") {
                MochiListRow(
                    title = tr("Last update"),
                    value = formatKeyboxAge(state.keyboxUpdate.lastAttemptAt),
                )
            }
            row(key = "current") {
                val expiry = state.currentMeta?.earliestExpiry
                MochiListRow(
                    title = tr("Current keybox"),
                    value = when {
                        expiry == null -> tr("Unknown")
                        expiry <= System.currentTimeMillis() -> tr("Expired")
                        else -> com.minosuko.kitsunebox.core.KeyboxMeta.formatDate(expiry)
                    },
                    destructive = expiry != null && expiry <= System.currentTimeMillis(),
                )
            }
            row(key = "result") {
                val lastResult = state.keyboxUpdate.lastResult
                if (lastResult != null) {
                    MochiListRow(
                        title = lastResult,
                        destructive = state.keyboxUpdate.lastOk == false,
                    )
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "sources",
            header = tr("Sources"),
        ) {
            row(key = "primary") {
                SourceDropdown(
                    title = tr("Primary source"),
                    labels = sourceLabels,
                    selectedIndex = indexOf(settings.keyboxPrimarySource),
                    onSelect = { viewModel.setKeyboxPrimarySource(idOf(it)) },
                )
            }
            row(key = "fallback") {
                SourceDropdown(
                    title = tr("Fallback source"),
                    labels = sourceLabels,
                    selectedIndex = indexOf(settings.keyboxFallbackSource),
                    onSelect = { viewModel.setKeyboxFallbackSource(idOf(it)) },
                )
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "manual",
            header = tr("Update now"),
        ) {
            row(key = "update-now") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    MochiButton(
                        onClick = { viewModel.runKeyboxAutoUpdate(manual = true) },
                        style = MochiButtonStyle.Filled,
                        enabled = !state.keyboxUpdate.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            when {
                                state.keyboxUpdate.running -> tr("Updating keybox…")
                                else -> tr("Update now")
                            },
                        )
                    }
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

@Composable
private fun SourceDropdown(
    title: String,
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = remember(labels) { labels.map { MochiItem(label = it) }.toImmutableList() }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Text(title, style = MochiTheme.textStyles.bodyLarge)
        Spacer(Modifier.height(6.dp))
        MochiDropdown(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            items = options,
            selectedIndex = selectedIndex.coerceIn(0, labels.lastIndex),
            onItemClick = { index ->
                onSelect(index)
                expanded = false
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(labels[selectedIndex.coerceIn(0, labels.lastIndex)], modifier = Modifier.weight(1f))
            MochiLucideIcon("chevron-down", size = 16.dp)
        }
    }
}

/** Human-readable age of the last keybox update attempt. */
private fun formatKeyboxAge(at: Long): String {
    if (at <= 0L) return tr("Never")
    val diff = (System.currentTimeMillis() - at).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> tr("Just now")
        diff < 3_600_000L -> tr("{0} minutes ago", diff / 60_000L)
        diff < 86_400_000L -> tr("{0} hours ago", diff / 3_600_000L)
        else -> tr("{0} days ago", diff / 86_400_000L)
    }
}
