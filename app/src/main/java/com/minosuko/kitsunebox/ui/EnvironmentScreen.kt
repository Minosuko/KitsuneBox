package com.minosuko.kitsunebox.ui

import android.os.Build
import androidx.compose.runtime.Composable
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.BuildConfig
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.theme.MochiTheme

@Composable
fun EnvironmentScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
) {
    val root = state.root
    val granted = root?.granted == true

    val glassColors = glassListColors()
    MochiLazyCompactTitleScaffold(
        title = tr("Environment"),
        subtitle = tr("Root permission and device info"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors,
            key = "root",
            header = tr("Root permission"),
            footer = if (granted) null else tr("Without authorization, /data/adb cannot be read and keybox.xml cannot be replaced."),
        ) {
            row(key = "status") {
                MochiListRow(
                    title = tr("Authorization status"),
                    subtitle = root?.message,
                    value = when {
                        state.rootChecking -> tr("Checking")
                        granted -> tr("Authorized")
                        else -> tr("Not authorized")
                    },
                    status = {
                        if (!state.rootChecking) {
                            MochiListStatusChip(
                                text = if (granted) tr("Available") else tr("Restricted"),
                                containerColor = if (granted) {
                                    MochiTheme.colorScheme.primaryContainer
                                } else {
                                    MochiTheme.colorScheme.errorContainer
                                },
                                contentColor = if (granted) {
                                    MochiTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MochiTheme.colorScheme.onErrorContainer
                                },
                            )
                        }
                    },
                )
            }
            row(key = "uid") {
                MochiListRow(tr("Shell identity"), value = root?.uid ?: tr("Unknown"))
            }
            row(key = "su") {
                MochiListRow(tr("su path"), value = root?.suPath ?: tr("Not found (device)"))
            }
            if (!granted && !state.rootChecking) {
                row(key = "retry") {
                    MochiListButton(tr("Request Root authorization again"), onClick = { viewModel.refreshRoot() }, colors = glassListColors())
                }
            }
        }

        mochiListSection(colors = glassColors, key = "system", header = tr("System")) {
            row(key = "manager") {
                MochiListRow(
                    title = tr("Root manager"),
                    subtitle = root?.managerDetail,
                    value = root?.manager ?: tr("Unknown"),
                )
            }
            row(key = "selinux") {
                MochiListRow("SELinux", value = root?.selinux ?: tr("Unknown"))
            }
            row(key = "device") {
                MochiListRow(
                    title = tr("Device"),
                    subtitle = root?.deviceModel ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                    value = root?.androidVersion ?: Build.VERSION.RELEASE,
                )
            }
            row(key = "security-patch") {
                MochiListRow(tr("Security patch"), value = Build.VERSION.SECURITY_PATCH.ifBlank { tr("Unknown") })
            }
            row(key = "build-id") {
                MochiListRow(tr("Build ID"), subtitle = Build.ID)
            }
            row(key = "abis") {
                MochiListRow(tr("Supported ABIs"), subtitle = Build.SUPPORTED_ABIS.joinToString(", "))
            }
            row(key = "kernel") {
                MochiListRow(tr("Kernel"), subtitle = System.getProperty("os.version") ?: tr("Unknown"))
            }
        }

        mochiListSection(colors = glassColors, key = "app", header = tr("KitsuneBox")) {
            row(key = "version") {
                MochiListRow(tr("App version"), value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            }
            row(key = "package") {
                MochiListRow(tr("Package name"), subtitle = BuildConfig.APPLICATION_ID)
            }
        }
    }
}
