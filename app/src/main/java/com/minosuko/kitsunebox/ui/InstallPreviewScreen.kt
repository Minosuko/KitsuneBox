package com.minosuko.kitsunebox.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.data.AppSettings
import com.minosuko.kitsunebox.data.GreenRating
import com.minosuko.kitsunebox.data.InstallPreview
import com.minosuko.kitsunebox.data.KeyboxStatus
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

/**
 * Preview page for stage A: lays out everything that is about to be written for the user, and does not touch the device until "Confirm replacement" is tapped.
 */
@Composable
fun InstallPreviewScreen(
    state: AppState,
    settings: AppSettings,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onDone: () -> Unit,
    showToast: (String) -> Unit,
) {
    val preview = state.preview
    var confirmVisible by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // Leaving the preview page (back / navigation) counts as abandoning it: clear the bytes held in memory.
    // Otherwise, when returning to the key store the preview would still be in state and get pushed again by KeysScreen, creating a back-loop.
    DisposableEffect(Unit) {
        onDispose { viewModel.cancelPreview() }
    }

    fun reallyInstall() {
        viewModel.confirmPreview()
        onDone()
    }

    val credentialLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            reallyInstall()
        } else {
            showToast(tr("Device credential verification failed; write cancelled"))
        }
    }

    // createConfirmDeviceCredentialIntent is deprecated in favor of androidx.biometric, but that
    // library cannot do credential-only verification on API 29 (DEVICE_CREDENTIAL alone needs 30+).
    // The system intent is the one path that works uniformly on this app's minSdk; revisit if the
    // floor ever rises to 30.
    @Suppress("DEPRECATION")
    fun requestInstall() {
        if (!settings.requireCredential) {
            reallyInstall()
            return
        }
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard == null || !keyguard.isDeviceSecure) {
            showToast(tr("The device has no lock screen; credential verification skipped"))
            reallyInstall()
            return
        }
        val intent = keyguard.createConfirmDeviceCredentialIntent(
            tr("Confirm keybox.xml replacement"),
            tr("A file under /data/adb is about to be modified"),
        )
        if (intent == null) {
            reallyInstall()
        } else {
            runCatching {
                credentialLauncher.launch(intent)
            }.onFailure {
                showToast(tr("Cannot open credential verification; cancelled"))
            }
        }
    }

    val glassColors = glassListColors()
MochiLazyCompactTitleScaffold(
        title = tr("Install Preview"),
        subtitle = if (preview?.canConfirm == true) tr("Nothing has been written yet; confirm to continue") else tr("View only"),
        navigationIcon = navigationIcon,
    ) {
        if (preview == null) {
            item(key = "empty") {
                MochiListCard(colors = glassListColors()) {
                    MochiListRow(
                        title = tr("Preview expired"),
                        subtitle = tr("Go back to the list and select a keybox again."),
                    )
                }
            }
            return@MochiLazyCompactTitleScaffold
        }

        // Key actions at the top: Confirm replace / View only are placed in the most prominent position so the user can decide at a glance.
        item(key = "actions") {
            MochiListCard(colors = glassListColors()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    val enabled = preview.canConfirm
                    MochiButton(
                        onClick = { confirmVisible = true },
                        style = MochiButtonStyle.Filled,
                        enabled = enabled,
                    ) {
                        Text(if (enabled) tr("Confirm replacement") else tr("Validation failed; cannot replace"))
                    }
                    Spacer(Modifier.height(10.dp))
                    MochiButton(
                        onClick = {
                            viewModel.savePreviewToDownloads()
                            showToast(tr("Exporting to Downloads"))
                        },
                        style = MochiButtonStyle.Tonal,
                    ) { Text(tr("Save a copy to Downloads")) }
                    Spacer(Modifier.height(10.dp))
                    MochiButton(
                        onClick = {
                            viewModel.cancelPreview()
                            onDone()
                            showToast(tr("Cancelled; the device was not modified"))
                        },
                        style = MochiButtonStyle.Tonal,
                    ) { Text(tr("View only; nothing written")) }
                    if (!enabled) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            tr("Go back to the list and choose another source; content with an invalid structure or mismatched hash will not be written to the device."),
                            style = MochiTheme.textStyles.footnote,
                            color = MochiTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        mochiListSection(colors = glassColors, 
            key = "source",
            header = tr("Source"),
            footer = tr("The downloaded content is kept in memory only and was not written to disk."),
        ) {
            row(key = "origin") {
                MochiListRow(title = tr("Source"), value = preview.origin, subtitle = preview.fileName)
            }
            row(key = "size") {
                MochiListRow(tr("File size"), value = formatBytes(preview.meta.size.toLong()))
            }
            row(key = "sha") {
                MochiListRow(
                    title = "SHA-256",
                    subtitle = preview.meta.sha256,
                    value = if (preview.expectedSha256 == null) tr("Not provided by the source") else tr("Compared"),
                )
            }
        }

        mochiListSection(colors = glassColors, key = "content", header = tr("Content")) {
            row(key = "device") {
                MochiListRow("DeviceID", value = preview.meta.deviceId ?: tr("Not declared"))
            }
            row(key = "algo") {
                MochiListRow(tr("Algorithm"), value = preview.meta.algorithm ?: tr("Not declared"))
            }
            row(key = "certs") {
                MochiListRow(
                    title = tr("Certificates"),
                    subtitle = preview.meta.declaredCertificates?.let { tr("Declared {0}", it) },
                    value = tr("{0}", preview.meta.certificateCount),
                )
            }
            row(key = "expiry") {
                MochiListRow(tr("Earliest expiry"), value = preview.meta.expiryText())
            }
            preview.indexItem?.let { item ->
                row(key = "index") {
                    MochiListRow(
                        title = tr("Index status"),
                        subtitle = tr("Triple green: {0}", greenText(item.green, item.greenDetail)),
                        value = item.statusLabel,
                        destructive = item.status == KeyboxStatus.REVOKED,
                    )
                }
            }
        }

        mochiListSection(colors = glassColors, 
            key = "device-now",
            header = tr("Current device state"),
            footer = tr("Before replacement, the current file is backed up as keybox.xml.bak.<timestamp>; failures roll back automatically."),
        ) {
            row(key = "current") {
                MochiListRow(
                    title = tr("Current file"),
                    subtitle = preview.currentSha?.let { "SHA-256 ${it.take(16)}…" } ?: tr("Cannot read (will create new)"),
                    value = preview.currentMeta?.deviceId ?: "—",
                )
            }
            if (preview.currentMeta != null && preview.meta.valid) {
                row(key = "diff") {
                    MochiListRow(
                        title = tr("Differences"),
                        subtitle = buildString {
                            val currentDevice = preview.currentMeta.deviceId
                            val newDevice = preview.meta.deviceId
                            if (currentDevice != newDevice) {
                                appendLine(tr("DeviceID: {0} → {1}", currentDevice ?: tr("Not declared"), newDevice ?: tr("Not declared")))
                            }
                            appendLine(
                                tr("Certificates: {0} → {1}", preview.currentMeta.certificateCount, preview.meta.certificateCount),
                            )
                            append(
                                tr("Earliest expiry: {0} → {1}", preview.currentMeta.expiryText(), preview.meta.expiryText()),
                            )
                        },
                    )
                }
            }
        }

        mochiListSection(colors = glassColors, 
            key = "target",
            header = tr("Write location"),
            footer = tr("This path is under /data/adb, a system-level directory; writing requires Root permission."),
        ) {
            row(key = "path") {
                MochiListRow(title = tr("Full target path"), subtitle = preview.targetPath)
            }
        }

        if (preview.issues.isNotEmpty()) {
            item(key = "issues") {
                MochiListCard(colors = glassListColors()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                    ) {
                        Text(
                            tr("Cannot continue ({0})", preview.issues.size),
                            style = MochiTheme.textStyles.bodyLarge,
                            color = MochiTheme.colorScheme.error,
                        )
                        preview.issues.forEach { issue ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "· $issue",
                                style = MochiTheme.textStyles.bodyMedium,
                                color = MochiTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        if (preview.warnings.isNotEmpty()) {
            item(key = "warnings") {
                MochiListCard(colors = glassListColors()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                    ) {
                        Text(
                            tr("Note ({0})", preview.warnings.size),
                            style = MochiTheme.textStyles.bodyLarge,
                        )
                        preview.warnings.forEach { warning ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "· $warning",
                                style = MochiTheme.textStyles.bodyMedium,
                                color = MochiTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    MochiDialog(
        visible = confirmVisible,
        onDismissRequest = { confirmVisible = false },
        title = tr("Confirm replacement?"),
        message = buildString {
            appendLine(tr("Target path:"))
            appendLine(preview?.targetPath ?: "—")
            appendLine()
            appendLine(tr("This modifies a system-level file under /data/adb. The app first backs up the current file, then writes and verifies by reading back; failures roll back automatically."))
            if (settings.requireCredential) {
                appendLine()
                append(tr("The next step requires device credential verification."))
            }
        },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Confirm replacement"),
                role = MochiDialogActionRole.Primary,
                onClick = {
                    confirmVisible = false
                    requestInstall()
                },
            ),
        ),
    )
}

private fun greenText(rating: GreenRating, detail: String?): String = when (rating) {
    GreenRating.THREE_GREEN -> tr("Yes (source rating 3/3)")
    GreenRating.NOT_THREE -> tr("No ({0})", detail ?: tr("Source rating below 3/3"))
    GreenRating.UNVERIFIED -> tr("Unverified ({0})", detail ?: tr("Source gave no rating"))
}
