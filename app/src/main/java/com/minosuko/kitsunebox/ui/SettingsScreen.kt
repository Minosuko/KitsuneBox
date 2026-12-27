package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.BuildConfig
import com.minosuko.kitsunebox.data.AppSettings
import com.minosuko.kitsunebox.i18n.AppLanguage
import com.minosuko.kitsunebox.i18n.I18n
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.theme.MochiTheme
import com.minosuko.kitsunebox.i18n.tr

@Composable
fun SettingsScreen(
    settings: AppSettings,
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: (@Composable () -> Unit)?,
    onOpenTheme: () -> Unit,
    onOpenTargets: () -> Unit,
    onOpenLanguage: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenRkp: () -> Unit,
    onOpenKeyboxUpdate: () -> Unit,
    onOpenCleanup: () -> Unit,
) {
    var showRevocationDialog by remember { mutableStateOf(false) }
    val glassColors = glassListColors()

    MochiLazyLargeTitleScaffold(
        title = tr("Settings"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(
            colors = glassColors,
            key = "general",
            header = tr("General"),
        ) {
            row(key = "language-select") {
                MochiListRow(
                    title = tr("Language"),
                    value = currentLanguageName(),
                    chevron = true,
                    leading = { MochiLucideIcon("languages") },
                    onClick = onOpenLanguage,
                )
            }
            row(key = "auto-root") {
                MochiListRow(
                    title = tr("Check on launch"),
                    trailing = { MochiSwitch(settings.autoCheckRoot, { viewModel.setAutoCheckRoot(it) }) },
                )
            }
            row(key = "auto-update") {
                MochiListRow(
                    title = tr("Check for updates on launch"),
                    subtitle = tr("Show a dialog when a new version is found"),
                    trailing = { MochiSwitch(settings.autoCheckUpdate, { viewModel.setAutoCheckUpdate(it) }) },
                )
            }
        }

        // Theme (colors, glass, display, gestures, background) lives on its own subtab.
        mochiListSection(colors = glassColors, key = "theme-entry") {
            row(key = "theme") {
                MochiListRow(
                    title = tr("Theme"),
                    leading = { MochiLucideIcon("palette") },
                    chevron = true,
                    onClick = onOpenTheme,
                )
            }
        }

        mochiListSection(colors = glassColors, key = "keybox", header = tr("Keybox")) {
            row(key = "target") {
                MochiListRow(
                    title = tr("Target"),
                    leading = { MochiLucideIcon("locate") },
                    chevron = true,
                    onClick = onOpenTargets,
                )
            }
            row(key = "keybox-update") {
                MochiListRow(
                    title = tr("Keybox update"),
                    leading = { MochiLucideIcon("rotate-cw") },
                    chevron = true,
                    onClick = onOpenKeyboxUpdate,
                )
            }
            row(key = "rkp") {
                MochiListRow(
                    title = tr("Keybox self-sign (experimental)"),
                    leading = { MochiLucideIcon("file-key") },
                    chevron = true,
                    onClick = onOpenRkp,
                )
            }
            row(key = "archived") {
                MochiListRow(
                    title = tr("Show archive by default"),
                    trailing = { MochiSwitch(settings.showArchivedByDefault, viewModel::setShowArchivedDefault) },
                )
            }
            row(key = "keep-backups") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(tr("Keep latest N backups"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        MochiIconButton(
                            onClick = { viewModel.setKeepBackups(settings.keepBackups - 1) },
                            style = MochiButtonStyle.Tonal,
                            size = 36.dp,
                        ) { MochiLucideIcon("minus", contentDescription = tr("Decrease")) }
                        Text(tr("{0} items", settings.keepBackups), style = MochiTheme.textStyles.bodyLarge)
                        MochiIconButton(
                            onClick = { viewModel.setKeepBackups(settings.keepBackups + 1) },
                            style = MochiButtonStyle.Tonal,
                            size = 36.dp,
                        ) { MochiLucideIcon("plus", contentDescription = tr("Increase")) }
                    }
                }
            }
            row(key = "green-badge") {
                MochiListRow(
                    title = tr("Show triple-green badges"),
                    trailing = { MochiSwitch(settings.showGreenBadge, { viewModel.setShowGreenBadge(it) }) },
                )
            }
            row(key = "revocation-info") {
                MochiListRow(
                    title = tr("Revocation list"),
                    subtitle = if (state.revocationCount > 0) {
                        tr("{0} entries", state.revocationCount)
                    } else {
                        tr("Not fetched yet; it will be attempted automatically during a check")
                    },
                    value = revocationAgeText(state.revocationAt),
                )
            }
            row(key = "revocation-update") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    MochiButton(
                        onClick = {
                            if (state.revocationUpdating) {
                                viewModel.cancelRevocationRefresh()
                            } else {
                                showRevocationDialog = true
                            }
                        },
                        style = MochiButtonStyle.Filled,
                    ) {
                        Text(
                            if (state.revocationUpdating) tr("Fetching… (tap to cancel)") else tr("Fetch latest revocation list"),
                        )
                    }
                }
            }
            row(key = "details") {
                MochiListRow(
                    title = tr("Show certificate chain and details"),
                    trailing = {
                        MochiSwitch(settings.attestationShowDetails, { viewModel.setAttestationShowDetails(it) })
                    },
                )
            }
            row(key = "timeout") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Text(tr("Check timeout"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(10.dp))
                    MochiSegmentedControl(
                        selectedIndex = when (settings.attestationTimeoutSec) {
                            5 -> 0
                            20 -> 2
                            else -> 1
                        },
                        onSelect = { index ->
                            viewModel.setAttestationTimeout(
                                when (index) {
                                    0 -> 5
                                    2 -> 20
                                    else -> 10
                                },
                            )
                        },
                        items = persistentListOf(tr("5 seconds"), tr("10 seconds"), tr("20 seconds")),
                    )
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "security",
            header = tr("Security"),
        ) {
            row(key = "credential") {
                MochiListRow(
                    title = tr("Verify device credentials before writing"),
                    trailing = { MochiSwitch(settings.requireCredential, { viewModel.setRequireCredential(it) }) },
                )
            }
            row(key = "auto-accessibility") {
                MochiListRow(
                    title = tr("Auto-restore keep-alive service"),
                    trailing = { MochiSwitch(settings.autoRestoreAccessibility, { viewModel.setAutoRestoreAccessibility(it) }) },
                )
            }
            row(key = "secure-screen") {
                MochiListRow(
                    title = tr("Block screen capture"),
                    trailing = { MochiSwitch(settings.secureScreen, { viewModel.setSecureScreen(it) }) },
                )
            }
        }

        // Downloaded packages, caches and reports live on their own subtab.
        mochiListSection(colors = glassColors, key = "cleanup-entry") {
            row(key = "cleanup") {
                MochiListRow(
                    title = tr("Cleanup"),
                    leading = { MochiLucideIcon("trash") },
                    chevron = true,
                    onClick = onOpenCleanup,
                )
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "info",
            header = tr("About"),
        ) {
            row(key = "about") {
                MochiListRow(
                    title = tr("KitsuneBox"),
                    subtitle = tr("Version {0}", BuildConfig.VERSION_NAME),
                    leading = { MochiLucideIcon("info") },
                    value = tr("View"),
                    chevron = true,
                    onClick = onOpenAbout,
                )
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }

    MochiDialog(
        visible = showRevocationDialog,
        onDismissRequest = { showRevocationDialog = false },
        title = tr("Fetch latest revocation list"),
        message = tr("Requires access to Google servers (android.googleapis.com/attestation/status).\n\n") +
            tr("Access from mainland China may require a VPN; if fetching fails, the existing cache is kept and existing results are unaffected."),
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Fetch"),
                onClick = {
                    showRevocationDialog = false
                    viewModel.refreshRevocationList()
                },
            ),
        ),
    )
}

private fun currentLanguageName(): String = when (I18n.effectiveLanguage()) {
    AppLanguage.ENGLISH -> "English"
    AppLanguage.CHINESE -> "简体中文"
    AppLanguage.TRADITIONAL_CHINESE -> "繁體中文"
    AppLanguage.VIETNAMESE -> "Tiếng Việt"
    AppLanguage.SPANISH -> "Español"
    AppLanguage.SYSTEM -> tr("Follow system")
}

private fun revocationAgeText(at: Long): String {
    if (at <= 0L) return tr("Never updated")
    val diff = (System.currentTimeMillis() - at).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> tr("Just now")
        diff < 3_600_000L -> tr("{0} minutes ago", diff / 60_000L)
        diff < 86_400_000L -> tr("{0} hours ago", diff / 3_600_000L)
        else -> tr("{0} days ago", diff / 86_400_000L)
    }
}
