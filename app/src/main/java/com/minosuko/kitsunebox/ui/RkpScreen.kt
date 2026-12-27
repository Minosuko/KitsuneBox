package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.RkpAttempt
import com.minosuko.kitsunebox.core.RkpProtocol
import com.minosuko.kitsunebox.core.RkpRunResult
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiChipGroup
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

/**
 * Device RKP keybox self-signing (experimental).
 *
 * Calls the bundled Duck ToolBox device RKP signing component; the screen only shows whether it
 * succeeded, per-protocol attempts, optional current-keybox overwrite results and the sanitized
 * live log. The full keybox is never displayed directly.
 */
@Composable
fun RkpScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
) {
    val glassColors = glassListColors()
    val rkp = state.rkp
    val result = rkp.result
    val scheme = MochiTheme.colorScheme
    val context = LocalContext.current
    var showConfirm by rememberSaveable { mutableStateOf(false) }

    MochiLazyCompactTitleScaffold(
        title = tr("Keybox self-sign (experimental)"),
        subtitle = tr("Generate keybox with device RKP"),
        navigationIcon = navigationIcon,
    ) {
        item(key = "rkp-start") {
            MochiListCard(colors = glassColors) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(MochiTheme.shapes.large)
                                .background(scheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            MochiLucideIcon("shield-check", tint = scheme.onPrimaryContainer, size = 24.dp)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                tr("Device RKP self-signing"),
                                style = MochiTheme.textStyles.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                tr("Only some devices support this; generating requires network access. Failure does not modify the current keybox."),
                                style = MochiTheme.textStyles.bodySmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    MochiButton(
                        onClick = { showConfirm = true },
                        style = MochiButtonStyle.Filled,
                        enabled = !rkp.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (rkp.running) {
                            MochiActivityIndicator(size = 16.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (rkp.running) tr("Self-signing…") else tr("Start self-signing"))
                    }
                }
            }
        }

        if (rkp.running) {
            item(key = "rkp-running") {
                RkpStatusCard(
                    icon = "refresh-cw",
                    title = tr("Self-signing…"),
                    summary = tr("Requesting a certificate from device RKP and Google. Please wait…"),
                    container = glassContainerColor(),
                    content = scheme.onSurfaceVariant,
                    trailing = { MochiActivityIndicator(size = 22.dp) },
                )
            }
        }

        if (result != null) {
            item(key = "rkp-result") {
                RkpResultBanner(result = result)
            }

            result.install?.let { installed ->
                item(key = "rkp-install") {
                    RkpStatusCard(
                        icon = if (installed.success) "circle-check" else "circle-exclamation-point",
                        title = installed.title,
                        summary = installed.detail,
                        container = if (installed.success) {
                            scheme.primaryContainer
                        } else {
                            scheme.errorContainer
                        },
                        content = if (installed.success) {
                            scheme.onPrimaryContainer
                        } else {
                            scheme.onErrorContainer
                        },
                    )
                }
            }

            if (!result.success && result.attempts.isNotEmpty()) {
                mochiListSection(
                    colors = glassColors,
                    key = "rkp-attempts",
                    header = tr("Per-protocol results"),
                ) {
                    result.attempts.forEachIndexed { index, attempt ->
                        row(key = "rkp-attempt-$index") {
                            RkpAttemptRow(attempt)
                        }
                    }
                }
            }

            if (result.success) {
                val saveFooter = when {
                    !rkp.autoOverwrite -> tr("Auto-overwrite is off; the keybox will not be written to the device. Export or share to save it.")
                    result.install?.success == false -> tr("Auto-overwrite failed; export or share to keep this keybox.")
                    else -> null
                }
                mochiListSection(
                    colors = glassColors,
                    key = "rkp-save",
                    header = tr("Saved keybox"),
                    footer = saveFooter,
                ) {
                    row(key = "rkp-export") {
                        MochiListRow(
                            title = tr("Export to Download"),
                            subtitle = tr("Save as XML"),
                            leading = { MochiLucideIcon("download") },
                            onClick = { viewModel.saveRkpKeyboxToDownloads() },
                        )
                    }
                    row(key = "rkp-share") {
                        MochiListRow(
                            title = tr("Share keybox"),
                            subtitle = tr("Send to other apps"),
                            leading = { MochiLucideIcon("share") },
                            onClick = {
                                val xml = result.keyboxXml
                                if (xml.isNullOrBlank()) {
                                    showToast(tr("No exportable keybox"))
                                } else {
                                    val ok = shareXmlFile(
                                        context,
                                        xml.toByteArray(Charsets.UTF_8),
                                        "rkp-keybox-${fileStampSeconds()}.xml",
                                        tr("Share keybox"),
                                    )
                                    if (!ok) showToast(tr("No app available to share"))
                                }
                            },
                        )
                    }
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "rkp-protocol",
            header = tr("Signing protocol"),
            footer = if (rkp.protocol == RkpProtocol.AUTO) {
                tr("Automatically tries v2, v1, v1-native in order; fixed options do not fall back.")
            } else {
                tr("Only tries the selected protocol; no fallback on failure.")
            },
        ) {
            row(key = "rkp-protocol-chips") {
                MochiChipGroup(
                    modifier = Modifier.fillMaxWidth(),
                    wrap = true,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    RkpProtocol.entries.forEach { protocol ->
                        MochiChip(
                            label = protocolLabel(protocol),
                            selected = rkp.protocol == protocol,
                            enabled = !rkp.running,
                            onClick = { viewModel.setRkpProtocol(protocol) },
                        )
                    }
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "rkp-write",
            header = tr("After generation"),
            footer = tr("Current target: {0}", state.targetPath ?: tr("Not determined yet")),
        ) {
            row(key = "rkp-auto-overwrite") {
                MochiListRow(
                    title = tr("Auto-overwrite current keybox"),
                    subtitle = tr("Backs up first and rolls back on failure."),
                    leading = { MochiLucideIcon("shield-check") },
                    trailing = {
                        MochiSwitch(
                            checked = rkp.autoOverwrite,
                            onCheckedChange = { viewModel.setRkpAutoOverwrite(it) },
                            enabled = !rkp.running,
                        )
                    },
                    enabled = !rkp.running,
                )
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "rkp-log",
            header = tr("Run log"),
            footer = tr("Logs do not contain keybox or private key content."),
        ) {
            row(key = "rkp-log-copy") {
                MochiListRow(
                    title = tr("Copy log"),
                    leading = { MochiLucideIcon("copy") },
                    enabled = rkp.log.isNotBlank(),
                    onClick = {
                        val copied = copyPlainText(context, rkp.log)
                        showToast(if (copied) tr("Log copied") else tr("Copy failed"))
                    },
                )
            }
            row(key = "rkp-log-text") {
                SelectionContainer {
                    Text(
                        text = rkp.log.ifBlank {
                            tr("No run log yet. Tap ‘Start self-signing’ and progress will appear here live.")
                        },
                        style = MochiTheme.textStyles.footnote.copy(fontFamily = FontFamily.Monospace),
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }

        item(key = "rkp-credits") {
            Text(
                text = tr("Device RKP signing component from Duck ToolBox (MIT)."),
                style = MochiTheme.textStyles.footnote,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }

    if (showConfirm) {
        MochiDialog(
            visible = true,
            onDismissRequest = { showConfirm = false },
            title = tr("Confirm self-signing?"),
            message = buildString {
                append(tr("Only some devices support this; generating requires network access."))
                append("\n")
                append(tr("Make sure the device network can reach Google"))
                if (rkp.autoOverwrite) {
                    append("\n\n")
                    append(tr("On success, the current keybox will be overwritten: backed up first and rolled back on failure."))
                }
            },
            actions = persistentListOf(
                MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
                MochiDialogAction(
                    label = tr("Start"),
                    role = MochiDialogActionRole.Primary,
                    onClick = {
                        showConfirm = false
                        viewModel.runRkpSelfSign()
                    },
                ),
            ),
        )
    }
}

private fun protocolLabel(protocol: RkpProtocol): String = when (protocol) {
    RkpProtocol.AUTO -> tr("Auto")
    RkpProtocol.V2 -> "v2"
    RkpProtocol.V1 -> "v1"
    RkpProtocol.V1_NATIVE -> "v1-native"
}

@Composable
private fun RkpResultBanner(result: RkpRunResult) {
    val scheme = MochiTheme.colorScheme
    val summary = if (result.success) {
        tr("Generated keybox via {0} protocol.", result.protocol ?: "?")
    } else if (result.attempts.isNotEmpty()) {
        tr("All protocols failed (error code: {0})", result.errorCode ?: "all_methods_failed")
    } else {
        buildString {
            append(result.error ?: tr("Unknown error"))
            result.errorCode?.takeIf { it.isNotBlank() }?.let {
                append("\n")
                append(tr("Error code: {0}", it))
            }
        }
    }
    RkpStatusCard(
        icon = if (result.success) "circle-check" else "circle-exclamation-point",
        title = if (result.success) tr("Self-signing succeeded") else tr("Self-signing failed"),
        summary = summary,
        container = if (result.success) scheme.primaryContainer else scheme.errorContainer,
        content = if (result.success) scheme.onPrimaryContainer else scheme.onErrorContainer,
    )
}

@Composable
private fun RkpAttemptRow(attempt: RkpAttempt) {
    MochiListRow(
        title = "RKP ${attempt.method}",
        value = if (attempt.succeeded) tr("Success") else attempt.code ?: tr("Failed"),
        subtitle = if (attempt.succeeded) null else attempt.message,
        leading = {
            MochiLucideIcon(if (attempt.succeeded) "circle-check" else "circle-exclamation-point")
        },
    )
}

/** Top status card, styled after the key check page. */
@Composable
private fun RkpStatusCard(
    icon: String,
    title: String,
    summary: String?,
    container: Color,
    content: Color,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(MochiTheme.shapes.large)
            .background(container)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MochiLucideIcon(icon, tint = content, modifier = Modifier.size(28.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MochiTheme.textStyles.titleMedium, color = content)
            if (!summary.isNullOrBlank()) {
                Text(
                    summary,
                    style = MochiTheme.textStyles.bodySmall,
                    color = content.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        trailing?.invoke()
    }
}
