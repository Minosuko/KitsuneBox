package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.data.KeyboxRepository
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text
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
        KeyboxRepository.EVOKER_TITLE,
        KeyboxRepository.KOWX712_TITLE,
    )
    fun indexOf(id: String): Int = when (id) {
        KeyboxRepository.RKP_ID -> 0
        KeyboxRepository.EVOKER_ID -> 1
        else -> 2
    }
    fun idOf(index: Int): String = when (index) {
        0 -> KeyboxRepository.RKP_ID
        1 -> KeyboxRepository.EVOKER_ID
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
                    value = formatKeyboxAge(settings.keyboxAutoUpdatedAt),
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
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(tr("Primary source"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    MochiSegmentedControl(
                        selectedIndex = indexOf(settings.keyboxPrimarySource),
                        onSelect = { viewModel.setKeyboxPrimarySource(idOf(it)) },
                        items = sourceLabels,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            row(key = "fallback") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(tr("Fallback source"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    MochiSegmentedControl(
                        selectedIndex = indexOf(settings.keyboxFallbackSource),
                        onSelect = { viewModel.setKeyboxFallbackSource(idOf(it)) },
                        items = sourceLabels,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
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
