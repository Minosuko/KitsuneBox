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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.RkpAttempt
import com.minosuko.kitsunebox.core.RkpCdiResult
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
 * RKP keybox self-signing (experimental): device RKP and the CDI_Leaf seed signer.
 *
 * Both call the bundled Duck ToolBox RKP component; the screen only shows whether they succeeded,
 * per-protocol attempts, optional current-keybox overwrite results and the sanitized live log.
 * Seeds and the full keybox are never displayed directly.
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
    val cdi = state.rkpCdi
    val cdiResult = cdi.result
    val scheme = MochiTheme.colorScheme
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val anyRunning = rkp.running || cdi.running ||
        rkp.installProgress.running || cdi.installProgress.running
    var showConfirm by rememberSaveable { mutableStateOf(false) }
    var showCdiConfirm by rememberSaveable { mutableStateOf(false) }
    // Never saved into instance state: the seed stays in memory only long enough to be stored encrypted.
    var seedInput by remember { mutableStateOf("") }
    var seedFocused by remember { mutableStateOf(false) }
    val showSeedDecoy = cdi.seedSaved && seedInput.isEmpty() && !seedFocused

    MochiLazyCompactTitleScaffold(
        title = tr("RKP"),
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
                        Text(
                            tr("Device RKP self-signing"),
                            style = MochiTheme.textStyles.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    MochiButton(
                        onClick = { showConfirm = true },
                        style = MochiButtonStyle.Filled,
                        enabled = !anyRunning,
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
                mochiListSection(
                    colors = glassColors,
                    key = "rkp-save",
                    header = tr("Saved keybox"),
                ) {
                    if (rkp.installProgress.running) {
                        row(key = "rkp-install-progress") {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    rkp.installProgress.phase,
                                    style = MochiTheme.textStyles.bodyMedium,
                                )
                                Spacer(Modifier.height(8.dp))
                                KitsuneProgressBar(rkp.installProgress.fraction)
                            }
                        }
                    }
                    row(key = "rkp-install-saved") {
                        MochiListRow(
                            title = tr("Install keybox"),
                            leading = { MochiLucideIcon("shield-check") },
                            enabled = !anyRunning,
                            onClick = { viewModel.installRkpKeybox() },
                        )
                    }
                    row(key = "rkp-export") {
                        MochiListRow(
                            title = tr("Export to Download"),
                            leading = { MochiLucideIcon("download") },
                            onClick = { viewModel.saveRkpKeyboxToDownloads() },
                        )
                    }
                    row(key = "rkp-share") {
                        MochiListRow(
                            title = tr("Share keybox"),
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

        item(key = "cdi-start") {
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
                                .background(scheme.secondaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            MochiLucideIcon("key", tint = scheme.onSecondaryContainer, size = 24.dp)
                        }
                        Text(
                            tr("CDI_Leaf seed signer"),
                            style = MochiTheme.textStyles.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    RkpSeedField(
                        value = if (showSeedDecoy) DECOY_SEED else seedInput,
                        onValueChange = { if (it != DECOY_SEED) seedInput = it },
                        placeholder = tr("Paste base64 or hex (32 bytes)"),
                        enabled = !anyRunning,
                        onFocusChanged = { seedFocused = it },
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MochiButton(
                            onClick = {
                                if (viewModel.saveRkpSeed(seedInput)) {
                                    seedInput = ""
                                    seedFocused = false
                                    focusManager.clearFocus()
                                }
                            },
                            style = MochiButtonStyle.Filled,
                            enabled = seedInput.isNotBlank() && !anyRunning,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(tr("Save"))
                        }
                        if (cdi.seedSaved) {
                            MochiButton(
                                onClick = {
                                    seedInput = ""
                                    seedFocused = false
                                    focusManager.clearFocus()
                                    viewModel.clearRkpSeed()
                                },
                                style = MochiButtonStyle.Tonal,
                                enabled = !anyRunning,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(tr("Clear saved seed"))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    MochiButton(
                        onClick = { showCdiConfirm = true },
                        style = MochiButtonStyle.Filled,
                        enabled = cdi.seedSaved && !anyRunning,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (cdi.running) {
                            MochiActivityIndicator(size = 16.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (cdi.running) tr("CDI_Leaf signing…") else tr("Start CDI_Leaf signing"))
                    }
                }
            }
        }

        if (cdi.running) {
            item(key = "cdi-running") {
                RkpStatusCard(
                    icon = "refresh-cw",
                    title = tr("CDI_Leaf signing…"),
                    summary = tr("Requesting a certificate from the RKP server using the saved CDI_Leaf seed. Please wait…"),
                    container = glassContainerColor(),
                    content = scheme.onSurfaceVariant,
                    trailing = { MochiActivityIndicator(size = 22.dp) },
                )
            }
        }

        if (cdiResult != null) {
            item(key = "cdi-result") {
                RkpCdiResultBanner(result = cdiResult)
            }

            cdiResult.install?.let { installed ->
                item(key = "cdi-install") {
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

            if (cdiResult.success) {
                mochiListSection(
                    colors = glassColors,
                    key = "cdi-save",
                    header = tr("Saved keybox"),
                ) {
                    if (cdi.installProgress.running) {
                        row(key = "cdi-install-progress") {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    cdi.installProgress.phase,
                                    style = MochiTheme.textStyles.bodyMedium,
                                )
                                Spacer(Modifier.height(8.dp))
                                KitsuneProgressBar(cdi.installProgress.fraction)
                            }
                        }
                    }
                    row(key = "cdi-install-saved") {
                        MochiListRow(
                            title = tr("Install keybox"),
                            leading = { MochiLucideIcon("shield-check") },
                            enabled = !anyRunning,
                            onClick = { viewModel.installRkpCdiKeybox() },
                        )
                    }
                    row(key = "cdi-export") {
                        MochiListRow(
                            title = tr("Export to Download"),
                            leading = { MochiLucideIcon("download") },
                            onClick = { viewModel.saveRkpCdiKeyboxToDownloads() },
                        )
                    }
                    row(key = "cdi-share") {
                        MochiListRow(
                            title = tr("Share keybox"),
                            leading = { MochiLucideIcon("share") },
                            onClick = {
                                val xml = cdiResult.keyboxXml
                                if (xml.isNullOrBlank()) {
                                    showToast(tr("No exportable keybox"))
                                } else {
                                    val ok = shareXmlFile(
                                        context,
                                        xml.toByteArray(Charsets.UTF_8),
                                        "rkp-cdi-keybox-${fileStampSeconds()}.xml",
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
                            enabled = !anyRunning,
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
        ) {
            row(key = "rkp-auto-overwrite") {
                MochiListRow(
                    title = tr("Auto-overwrite current keybox"),
                    leading = { MochiLucideIcon("shield-check") },
                    trailing = {
                        MochiSwitch(
                            checked = rkp.autoOverwrite,
                            onCheckedChange = { viewModel.setRkpAutoOverwrite(it) },
                            enabled = !anyRunning,
                        )
                    },
                    enabled = !anyRunning,
                )
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "rkp-log",
            header = tr("Run log"),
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

        mochiListSection(
            colors = glassColors,
            key = "cdi-log",
            header = tr("CDI_Leaf log"),
        ) {
            row(key = "cdi-log-copy") {
                MochiListRow(
                    title = tr("Copy log"),
                    leading = { MochiLucideIcon("copy") },
                    enabled = cdi.log.isNotBlank(),
                    onClick = {
                        val copied = copyPlainText(context, cdi.log)
                        showToast(if (copied) tr("Log copied") else tr("Copy failed"))
                    },
                )
            }
            row(key = "cdi-log-text") {
                SelectionContainer {
                    Text(
                        text = cdi.log.ifBlank {
                            tr("No CDI_Leaf run log yet. Save a seed and tap ‘Start CDI_Leaf signing’.")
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

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }

    if (showCdiConfirm) {
        MochiDialog(
            visible = true,
            onDismissRequest = { showCdiConfirm = false },
            title = tr("Confirm CDI_Leaf signing?"),
            message = buildString {
                append(tr("The saved CDI_Leaf seed will be used once to request a keybox over the network."))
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
                        showCdiConfirm = false
                        viewModel.runRkpCdiSign()
                    },
                ),
            ),
        )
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
private fun RkpCdiResultBanner(result: RkpCdiResult) {
    val scheme = MochiTheme.colorScheme
    val summary = if (result.success) {
        tr("Generated keybox with the CDI_Leaf seed.")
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
        title = if (result.success) tr("CDI_Leaf signing succeeded") else tr("CDI_Leaf signing failed"),
        summary = summary,
        container = if (result.success) scheme.primaryContainer else scheme.errorContainer,
        content = if (result.success) scheme.onPrimaryContainer else scheme.onErrorContainer,
    )
}

private const val DECOY_SEED = "000000000000000000000000000000000000000000000000000000000000000z"

/** Masked seed input; the value is only kept in memory until it is stored encrypted. */
@Composable
private fun RkpSeedField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
    onFocusChanged: (Boolean) -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = MochiTheme.textStyles.bodyMedium.copy(
            color = if (enabled) scheme.onSurface else scheme.onSurfaceVariant,
        ),
        visualTransformation = PasswordVisualTransformation(),
        cursorBrush = SolidColor(scheme.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { onFocusChanged(it.isFocused) },
        decorationBox = { innerTextField ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(MochiTheme.shapes.large)
                    .background(scheme.surfaceVariant)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                if (value.isEmpty()) {
                    Text(
                        placeholder,
                        style = MochiTheme.textStyles.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
                innerTextField()
            }
        },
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
