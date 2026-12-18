package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.PifUi
import com.minosuko.kitsunebox.core.PifConfig
import com.minosuko.kitsunebox.core.PifConfigEditor
import com.minosuko.kitsunebox.core.PifVariant
import com.minosuko.kitsunebox.core.PifVariantKind
import com.minosuko.kitsunebox.data.PifChannel
import com.minosuko.kitsunebox.data.PixelDevice
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiDialogScrollContent
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListColors
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

/** Built-in switch keys shown as toggles rather than editable property rows. */
private val PifDisplayedToggleKeys = setOf(
    "spoofBuild",
    "spoofProps",
    "spoofProvider",
    "spoofSignature",
    "spoofVendingBuild",
    "spoofVendingSdk",
)

/**
 * Play Integrity Fix management: which flavour is installed, which configuration file it reads,
 * and the Fingerprint subtab for picking a Pixel build from Google or editing the fields manually.
 */
@Composable
fun PifScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
    onOpenFingerprint: () -> Unit,
) {
    val glassColors = glassListColors()
    val ui = state.pif
    val scan = ui.scan
    val config = ui.config
    var confirmDiscard by remember { mutableStateOf(false) }
    var patchAdvanced by remember { mutableStateOf(false) }
    val propEditor = remember { PifPropEditorState() }

    // The device catalog comes from Google's download pages; cached on disk once loaded.
    LaunchedEffect(Unit) {
        if (state.pif.scan == null && !state.pif.scanning) viewModel.refreshPifConfig()
        viewModel.loadPifGoogleDevices()
    }

    MochiLazyCompactTitleScaffold(
        title = tr("Play Integrity Fix"),
        subtitle = scan?.variants?.firstOrNull()?.kind?.let(::variantName),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(
            colors = glassColors,
            key = "variant",
            header = tr("Detected module"),
        ) {
            if (scan == null) {
                row(key = "none") {
                    MochiListRow(
                        title = if (ui.scanning) tr("Scanning…") else tr("Root permission required"),
                        subtitle = if (ui.scanning) null else tr("Root permission not granted; cannot read /data/adb"),
                    )
                }
            } else if (scan.variants.isEmpty()) {
                row(key = "none") {
                    MochiListRow(
                        title = tr("No Play Integrity Fix module found"),
                        subtitle = tr("Install a PIF flavour (Fork, Inject, or classic) to manage its configuration."),
                    )
                }
            } else {
                rows(scan.variants, key = { it.moduleId }) { variant ->
                    MochiListRow(
                        title = variant.name ?: variant.moduleId,
                        subtitle = buildString {
                            append(variantAuthor(variant))
                            append("\n")
                            append(variant.installDir)
                        },
                        value = variant.version?.takeIf { it.isNotBlank() } ?: tr("Installed"),
                        status = {
                            StatusPill(
                                variantName(variant.kind),
                                MochiTheme.colorScheme.primaryContainer,
                                MochiTheme.colorScheme.onPrimaryContainer,
                            )
                        },
                    )
                }
            }
            rows(scan?.companions.orEmpty(), key = { it.moduleId }) { companion ->
                MochiListRow(
                    title = companion.name ?: companion.moduleId,
                    subtitle = tr("Fingerprint downloader"),
                    value = companion.version?.takeIf { it.isNotBlank() } ?: tr("Installed"),
                )
            }
            row(key = "rescan") {
                MochiListButton(tr("Rescan"), onClick = { viewModel.refreshPifConfig() }, colors = glassColors)
            }
        }

        if (scan != null) {
            mochiListSection(
                colors = glassColors,
                key = "files",
                header = tr("Configuration file"),
            ) {
                val files = scan.files
                if (files.isEmpty()) {
                    row(key = "none") {
                        MochiListRow(
                            title = tr("No configuration file found"),
                            subtitle = scan.recommendedPath?.let { tr("Will be created at {0}", it) }
                                ?: tr("Unknown path"),
                        )
                    }
                }
                rows(files, key = { it.path }) { file ->
                    MochiListRow(
                        title = file.path.substringAfterLast('/'),
                        subtitle = buildString {
                            append(file.path)
                            append("\n")
                            append(formatBytes(file.size))
                            append(" · ")
                            append(formatDateTime(file.modifiedAt))
                            if (file.custom) {
                                append(" · ")
                                append(tr("Custom override"))
                            }
                        },
                        checked = file.path == config?.path,
                        status = if (file.path == scan.activePath) {
                            {
                                StatusPill(
                                    if (scan.activeCustom) tr("Custom PIF") else tr("Module PIF"),
                                    MochiTheme.colorScheme.primaryContainer,
                                    MochiTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = { viewModel.selectPifPath(file.path) },
                    )
                }
                val recommended = scan.recommendedPath
                if (recommended != null && files.none { it.path == recommended }) {
                    row(key = "create") {
                        MochiListRow(
                            title = tr("Create a configuration"),
                            subtitle = recommended,
                            value = tr("New"),
                            chevron = true,
                            onClick = { viewModel.selectPifPath(recommended) },
                        )
                    }
                }
            }
        }

        if (config != null) {
            val google = ui.google
            val selectedDevice = google.devices.firstOrNull { it.codename == google.selectedDevice }
            val propFp = config.value("FINGERPRINT").orEmpty()
            val fpParts = propFp.split('/')
            val fpBrand = fpParts.getOrNull(0)?.takeIf { it.isNotBlank() }
            val fpProduct = fpParts.getOrNull(1)?.takeIf { it.isNotBlank() }
            val fpDevice = fpParts.getOrNull(2)?.substringBefore(':')?.takeIf { it.isNotBlank() }
            val propBrand = config.value("BRAND") ?: fpBrand
            val propModel = config.value("MODEL")
            val propProduct = config.value("PRODUCT") ?: fpProduct
            val propDevice = config.value("DEVICE") ?: fpDevice
            val hasPropDevice = propModel != null || propDevice != null || propFp.isNotBlank()
            val propDeviceText = listOfNotNull(propBrand, propModel ?: propProduct, propDevice)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(" · ")
            mochiListSection(
                colors = glassColors,
                key = "fingerprint",
                header = tr("Fingerprint"),
            ) {
                row(key = "device") {
                    MochiListRow(
                        title = tr("Device"),
                        subtitle = if (hasPropDevice && propDeviceText.isNotEmpty()) {
                            propDeviceText
                        } else {
                            selectedDevice?.codename
                                ?: google.selectedDevice
                                ?: when {
                                    google.devicesLoading -> tr("Loading…")
                                    else -> tr("Select")
                                }
                        },
                        value = if (hasPropDevice) null else selectedDevice?.model,
                        chevron = true,
                        onClick = onOpenFingerprint,
                    )
                }
            }

            pifPropertiesSection(
                ui = ui,
                config = config,
                viewModel = viewModel,
                colors = glassColors,
                editor = propEditor,
            )
            pifSecurityPatchSection(
                ui = ui,
                viewModel = viewModel,
                colors = glassColors,
                patchAdvanced = patchAdvanced,
                onPatchAdvancedChange = { patchAdvanced = it },
            )
            pifSpoofTogglesSection(
                ui = ui,
                viewModel = viewModel,
                colors = glassColors,
            )

            mochiListSection(colors = glassColors, key = "save") {
                row(key = "actions") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                    ) {
                        if (ui.lastSaved?.success == true) {
                            Text(
                                ui.lastSaved.title,
                                style = MochiTheme.textStyles.footnote,
                                color = MochiTheme.colorScheme.primary,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        MochiButton(
                            onClick = { viewModel.savePifConfig() },
                            style = MochiButtonStyle.Filled,
                            enabled = ui.dirty && !ui.saving,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (ui.saving) tr("Saving…") else tr("Save configuration"))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth()) {
                            MochiButton(
                                onClick = {
                                    if (ui.dirty) confirmDiscard = true else viewModel.refreshPifConfig()
                                },
                                style = MochiButtonStyle.Tonal,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (ui.dirty) tr("Discard changes") else tr("Reload"))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        MochiButton(
                            onClick = { viewModel.restartPifProcesses() },
                            style = MochiButtonStyle.Tonal,
                            enabled = !ui.restartingProcesses && !ui.saving,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (ui.restartingProcesses) tr("Restarting…") else tr("Restart Play services & Store"))
                        }
                        ui.error?.let { message ->
                            Spacer(Modifier.height(10.dp))
                            Text(
                                message,
                                style = MochiTheme.textStyles.footnote,
                                color = MochiTheme.colorScheme.error,
                            )
                        }
                        if (ui.dirty) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                tr("Unsaved changes"),
                                style = MochiTheme.textStyles.footnote,
                                color = MochiTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        bottomSpace()
    }

    if (confirmDiscard) {
        MochiDialog(
            visible = true,
            onDismissRequest = { confirmDiscard = false },
            title = tr("Discard unsaved changes?"),
            message = tr("Your edits have not been written to the device."),
            actions = persistentListOf(
                MochiDialogAction(tr("Keep editing"), MochiDialogActionRole.Cancel),
                MochiDialogAction(
                    label = tr("Discard"),
                    role = MochiDialogActionRole.Destructive,
                    onClick = {
                        confirmDiscard = false
                        viewModel.resetPifDraft()
                        showToast(tr("Changes discarded"))
                    },
                ),
            ),
        )
    }

    PifPropEditorDialog(ui, config, viewModel, propEditor)
}

/**
 * Fingerprint subtab: the list of Pixel devices Google publishes on its Android download pages.
 * Tapping a device opens a modal to choose Release / Beta / Canary and fetches that build;
 * [PifFingerprintDeviceScreen] hosts the manual custom fingerprint editor.
 */
@Composable
fun PifFingerprintDevicesScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenCustom: () -> Unit,
) {
    val glassColors = glassListColors()
    val ui = state.pif
    val google = ui.google
    var channelDevice by remember { mutableStateOf<PixelDevice?>(null) }

    LaunchedEffect(Unit) {
        if (state.pif.scan == null && !state.pif.scanning) viewModel.refreshPifConfig()
        viewModel.loadPifGoogleDevices()
    }

    MochiLazyCompactTitleScaffold(
        title = tr("Fingerprint"),
        subtitle = tr("Pixel devices"),
        navigationIcon = navigationIcon,
    ) {
        // One card with two rows: enable/disable custom mode, then open the editor.
        mochiListSection(colors = glassColors, key = "custom-card") {
            row(key = "custom-switch") {
                MochiListRow(
                    title = tr("Custom fingerprint"),
                    subtitle = tr("Enable or disable custom fingerprint spoofing"),
                    trailing = {
                        MochiSwitch(
                            checked = google.customSelected,
                            onCheckedChange = { enabled -> viewModel.setPifCustomSelected(enabled) },
                        )
                    },
                )
            }
            row(key = "open-custom") {
                MochiListRow(
                    title = tr("Edit custom fingerprint"),
                    subtitle = tr("Edit the fingerprint fields manually"),
                    chevron = true,
                    onClick = onOpenCustom,
                )
            }
        }

        if (google.fetching || google.result != null || google.error != null) {
            mochiListSection(
                colors = glassColors,
                key = "google-fetch",
                header = tr("Fingerprint"),
            ) {
                if (google.fetching) {
                    row(key = "fetching") {
                        MochiListRow(
                            title = tr("Fetching…"),
                            subtitle = google.selectedDevice,
                        )
                    }
                }
                google.result?.let { build ->
                    row(key = "result") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                        ) {
                            Text(
                                "${build.model} · ${channelLabel(build.channel)} · ${build.track}",
                                style = MochiTheme.textStyles.body,
                                color = MochiTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "${build.buildId} · ${build.securityPatch}",
                                style = MochiTheme.textStyles.footnote,
                                color = MochiTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (google.resultFromCache) {
                                    tr("Cached") + " · " + tr("Updated {0}", formatDateTime(google.resultFetchedAt))
                                } else {
                                    tr("Updated {0}", formatDateTime(google.resultFetchedAt))
                                },
                                style = MochiTheme.textStyles.footnote,
                                color = MochiTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                google.error?.let { message ->
                    row(key = "error") {
                        MochiListRow(
                            title = message,
                            destructive = true,
                        )
                    }
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "devices",
            header = tr("Pixel devices"),
        ) {
            if (google.devicesLoading && google.devices.isEmpty()) {
                row(key = "devices-loading") {
                    MochiListRow(title = tr("Loading Pixel devices…"))
                }
            }
            google.devicesError?.let { message ->
                row(key = "devices-error") {
                    MochiListRow(
                        title = tr("Could not load Pixel devices"),
                        subtitle = message,
                        value = tr("Retry"),
                        chevron = true,
                        onClick = { viewModel.loadPifGoogleDevices(force = true) },
                    )
                }
            }
            rows(google.devices, key = { "device-" + it.codename }) { device ->
                MochiListRow(
                    title = device.model,
                    subtitle = device.codename,
                    checked = !google.customSelected && device.codename == google.selectedDevice,
                    chevron = true,
                    onClick = {
                        viewModel.selectPifGoogleDevice(device.codename)
                        channelDevice = device
                    },
                )
            }
        }

        bottomSpace()
    }

    channelDevice?.let { device ->
        val channels = listOf(PifChannel.RELEASE, PifChannel.BETA, PifChannel.CANARY)
        MochiDialog(
            visible = true,
            onDismissRequest = { channelDevice = null },
            title = device.model,
            message = device.codename,
            actions = persistentListOf(
                MochiDialogAction(
                    tr("Cancel"),
                    MochiDialogActionRole.Cancel,
                    onClick = { channelDevice = null },
                ),
            ),
            content = {
                channels.forEach { channel ->
                    MochiListRow(
                        title = channelLabel(channel),
                        subtitle = channelSummary(channel),
                        checked = !google.customSelected &&
                            google.selectedDevice == device.codename &&
                            google.channel == channel,
                        onClick = {
                            channelDevice = null
                            viewModel.selectPifGoogleDevice(device.codename)
                            viewModel.selectPifGoogleChannel(channel)
                        },
                    )
                }
            },
        )
    }

    val pendingBuild = google.result
    if (google.previewPending && pendingBuild != null) {
        val previewText = pendingBuild.fields.entries.joinToString("\n") { (key, value) -> "$key=$value" }
        val previewMeta = buildString {
            append("${pendingBuild.model} · ${channelLabel(pendingBuild.channel)} · ${pendingBuild.track}")
            if (google.resultFromCache) append(" · ${tr("Cached")}")
        }
        MochiDialog(
            visible = true,
            onDismissRequest = { viewModel.dismissPifGooglePreview() },
            title = tr("Preview prop"),
            message = previewMeta,
            actions = persistentListOf(
                MochiDialogAction(
                    tr("Cancel"),
                    MochiDialogActionRole.Cancel,
                    onClick = { viewModel.dismissPifGooglePreview() },
                ),
                MochiDialogAction(
                    label = tr("Apply"),
                    role = MochiDialogActionRole.Primary,
                    onClick = { viewModel.applyPifGooglePreview() },
                ),
            ),
            content = {
                MochiDialogScrollContent {
                    Text(
                        previewText,
                        style = MochiTheme.textStyles.footnote.copy(fontFamily = FontFamily.Monospace),
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }
}

/**
 * Manual custom fingerprint editor: an import card at the top, then the editable build
 * fields, then the spoof toggles below the fields.
 */
@Composable
fun PifFingerprintDeviceScreen(
    state: AppState,
    viewModel: AppViewModel,
    codename: String,
    navigationIcon: @Composable () -> Unit,
) {
    val glassColors = glassListColors()
    val ui = state.pif
    val config = ui.config
    val device = ui.google.devices.firstOrNull { it.codename == codename }

    val importPifFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.importPifProp(uri)
    }

    LaunchedEffect(Unit) {
        if (state.pif.scan == null && !state.pif.scanning && config == null) viewModel.refreshPifConfig()
        viewModel.loadPifGoogleDevices()
        viewModel.setPifCustomSelected(true)
    }

    MochiLazyCompactTitleScaffold(
        title = tr("Custom fingerprint"),
        subtitle = device?.model ?: codename.takeIf { it != "custom" },
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors, key = "pif-import") {
            row(key = "import-file") {
                MochiListButton(
                    text = tr("Import from file"),
                    onClick = { importPifFile.launch("*/*") },
                    colors = glassColors,
                )
            }
        }

        if (config != null) {
            val customFields = listOf(
                Triple("MANUFACTURER", tr("Manufacturer"), ""),
                Triple("MODEL", tr("Model"), ""),
                Triple(
                    "FINGERPRINT",
                    tr("Fingerprint"),
                    tr("google/panther_beta/panther:CANARY/…/user/release-keys"),
                ),
                Triple("BRAND", tr("Brand"), ""),
                Triple("PRODUCT", tr("Product"), ""),
                Triple("DEVICE", tr("Device"), ""),
                Triple("RELEASE", tr("Release"), ""),
                Triple("ID", tr("Build ID"), ""),
                Triple("INCREMENTAL", tr("Incremental"), ""),
                Triple("TYPE", tr("Build type"), ""),
                Triple("TAGS", tr("Tags"), ""),
                Triple("DEVICE_INITIAL_SDK_INT", tr("Device initial SDK int"), ""),
            )
            mochiListSection(
                colors = glassColors,
                key = "custom-fingerprint",
                header = tr("Custom fingerprint"),
            ) {
                customFields.forEach { (field, label, placeholder) ->
                    row(key = "field-$field") {
                        LabeledField(
                            label = label,
                            value = ui.valueOf(field),
                            placeholder = placeholder,
                            onValueChange = { viewModel.setPifDraft(field, it) },
                        )
                    }
                }
            }

            pifSpoofTogglesSection(
                ui = ui,
                viewModel = viewModel,
                colors = glassColors,
            )

            // Edits stay in memory only; the main PIF page's Save button writes them to the device.
            mochiListSection(colors = glassColors, key = "custom-save") {
                row(key = "save") {
                    MochiButton(
                        onClick = { viewModel.savePifDraftToMemory() },
                        style = MochiButtonStyle.Filled,
                        enabled = ui.dirty,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(tr("Save to memory"))
                    }
                }
            }
        }

        bottomSpace()
    }
}

private class PifPropEditorState {
    var dialogOpen by mutableStateOf(false)
    var originalKey by mutableStateOf<String?>(null)
    var key by mutableStateOf("")
    var value by mutableStateOf("")
    var error by mutableStateOf<String?>(null)

    fun open(original: String?, initialValue: String) {
        originalKey = original
        key = original.orEmpty()
        value = initialValue
        error = null
        dialogOpen = true
    }
}

private fun LazyListScope.pifSecurityPatchSection(
    ui: PifUi,
    viewModel: AppViewModel,
    colors: MochiListColors,
    patchAdvanced: Boolean,
    onPatchAdvancedChange: (Boolean) -> Unit,
) {
    val config = ui.config
    val patchValue = ui.valueOf(PifConfigEditor.SecurityPatchKey)
    // Only a non-blank date counts as enabled; an explicit empty draft means the user turned it off.
    val patchEnabled = patchValue.isNotBlank()
    val derivedPatch = PifConfigEditor.securityPatchFromFingerprint(ui.valueOf("FINGERPRINT"))
    val autoPatch = config?.securityPatch ?: derivedPatch
    val autoSubtitle = when {
        config?.securityPatch != null -> tr("Automatically selected from the prop")
        derivedPatch != null -> tr("Auto from fingerprint")
        else -> null
    }
    mochiListSection(
        colors = colors,
        key = "security-patch",
        header = tr("Security patch date"),
    ) {
        row(key = "patch-toggle") {
            MochiListRow(
                title = tr("Spoof the security patch date"),
                subtitle = autoSubtitle,
                trailing = {
                    MochiSwitch(
                        checked = patchEnabled,
                        onCheckedChange = { viewModel.setPifSecurityPatchEnabled(it) },
                    )
                },
            )
        }
        if (patchEnabled) {
            if (patchAdvanced) {
                row(key = "patch-date") {
                    LabeledField(
                        label = tr("Security patch date"),
                        value = patchValue,
                        placeholder = autoPatch ?: "2026-12-05",
                        error = ui.dateError,
                        onValueChange = { viewModel.setPifSecurityPatchDate(it) },
                    )
                }
            } else {
                val shownPatch = autoPatch ?: patchValue
                row(key = "patch-auto") {
                    MochiListRow(
                        title = tr("Security patch date"),
                        subtitle = autoSubtitle ?: tr("Automatically selected from the prop"),
                        value = if (shownPatch.isBlank()) tr("Not set") else tr("Auto: {0}", shownPatch),
                    )
                }
            }
            row(key = "patch-advanced") {
                MochiListRow(
                    title = tr("Advanced"),
                    subtitle = tr("Edit the security patch date manually"),
                    trailing = {
                        MochiSwitch(
                            checked = patchAdvanced,
                            onCheckedChange = { enabled ->
                                onPatchAdvancedChange(enabled)
                                if (!enabled) {
                                    val auto = autoPatch ?: patchValue
                                    if (PifConfigEditor.isValidDate(auto)) {
                                        viewModel.setPifSecurityPatchAuto(auto)
                                    }
                                }
                            },
                        )
                    },
                )
            }
        }
    }
}

private fun LazyListScope.pifSpoofTogglesSection(
    ui: PifUi,
    viewModel: AppViewModel,
    colors: MochiListColors,
) {
    val toggles = listOf(
        "spoofBuild" to tr("Spoof build"),
        "spoofProps" to tr("Spoof props"),
        "spoofProvider" to tr("Spoof provider"),
        "spoofSignature" to tr("Spoof signature"),
        "spoofVendingBuild" to tr("Spoof vending build"),
        "spoofVendingSdk" to tr("Spoof vending SDK"),
    )
    mochiListSection(
        colors = colors,
        key = "spoof-toggles",
        header = tr("Sproof"),
    ) {
        rows(toggles, key = { "toggle-" + it.first }) { (key, label) ->
            MochiListRow(
                title = label,
                subtitle = toggleSummary(key),
                trailing = {
                    MochiSwitch(
                        checked = ui.toggleOf(key) == true,
                        onCheckedChange = { viewModel.setPifToggle(key, it) },
                    )
                },
            )
        }
    }
}

private fun LazyListScope.pifPropertiesSection(
    ui: PifUi,
    config: PifConfig,
    viewModel: AppViewModel,
    colors: MochiListColors,
    editor: PifPropEditorState,
) {
    val propertyKeys = LinkedHashSet<String>()
    config.entries.forEach {
        if (it.key != PifConfigEditor.SecurityPatchKey && it.key !in PifDisplayedToggleKeys) {
            propertyKeys.add(it.key)
        }
    }
    ui.draft.keys.forEach {
        if (it != PifConfigEditor.SecurityPatchKey && it !in PifDisplayedToggleKeys) {
            propertyKeys.add(it)
        }
    }
    mochiListSection(
        colors = colors,
        key = "properties",
        header = tr("Properties"),
    ) {
        rows(propertyKeys.toList(), key = { "prop-$it" }) { propName ->
            val pendingRemove = ui.draft.containsKey(propName) && ui.draft[propName].isNullOrBlank()
            val shownValue = ui.draft[propName] ?: config.value(propName).orEmpty()
            MochiListRow(
                title = propName,
                subtitle = when {
                    pendingRemove -> tr("Will be removed on save")
                    shownValue.isBlank() -> tr("Not set")
                    else -> shownValue
                },
                chevron = true,
                onClick = {
                    editor.open(
                        original = propName,
                        initialValue = if (pendingRemove) config.value(propName).orEmpty() else shownValue,
                    )
                },
            )
        }
    }
}

@Composable
private fun PifPropEditorDialog(
    ui: PifUi,
    config: PifConfig?,
    viewModel: AppViewModel,
    editor: PifPropEditorState,
) {
    if (!editor.dialogOpen) return
    val editingExisting = editor.originalKey != null
    val commitProp: () -> Unit = {
        val newKey = editor.key.trim()
        val duplicate = newKey.isNotEmpty() && newKey != editor.originalKey &&
            (config?.has(newKey) == true || ui.draft[newKey]?.isNotEmpty() == true)
        val newValue = if (newKey == PifConfigEditor.SecurityPatchKey) editor.value.trim() else editor.value
        when {
            newKey.isEmpty() -> editor.error = tr("Property name is required")
            duplicate -> editor.error = tr("A property with this name already exists")
            newKey == PifConfigEditor.SecurityPatchKey && newValue.isNotBlank() && !PifConfigEditor.isValidDate(newValue) ->
                editor.error = tr("Use a real date in YYYY-MM-DD format")
            else -> {
                viewModel.putPifProp(editor.originalKey, newKey, newValue)
                editor.dialogOpen = false
            }
        }
    }
    MochiDialog(
        visible = true,
        onDismissRequest = { editor.dialogOpen = false },
        title = if (editingExisting) tr("Edit property") else tr("Add custom property"),
        actions = if (editingExisting) {
            persistentListOf(
                MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel, onClick = { editor.dialogOpen = false }),
                MochiDialogAction(
                    label = tr("Delete"),
                    role = MochiDialogActionRole.Destructive,
                    onClick = {
                        editor.originalKey?.let { viewModel.setPifDraft(it, "") }
                        editor.dialogOpen = false
                    },
                ),
                MochiDialogAction(label = tr("Save"), role = MochiDialogActionRole.Primary, onClick = commitProp),
            )
        } else {
            persistentListOf(
                MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel, onClick = { editor.dialogOpen = false }),
                MochiDialogAction(label = tr("Save"), role = MochiDialogActionRole.Primary, onClick = commitProp),
            )
        },
        content = {
            LabeledField(
                label = tr("Property name"),
                value = editor.key,
                placeholder = "CUSTOM_PROP",
                onValueChange = {
                    editor.key = it
                    editor.error = null
                },
                error = editor.error,
            )
            LabeledField(
                label = tr("Property value"),
                value = editor.value,
                placeholder = "",
                onValueChange = { editor.value = it },
            )
        },
    )
}

/** A label above a text field, matching the module page's edit rows. */
@Composable
private fun LabeledField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    error: String? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Text(label, style = MochiTheme.textStyles.footnote, color = MochiTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        MochiTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            error = error,
            supportingText = error,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun LazyListScope.bottomSpace() {
    item(key = "pif-bottom") {
        Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
    }
}

/** Human-readable label for a PIF flavour. */
fun variantName(kind: PifVariantKind?): String = when (kind) {
    PifVariantKind.FORK -> tr("Play Integrity Fork")
    PifVariantKind.INJECT -> tr("Play Integrity Fix [INJECT]")
    PifVariantKind.CLASSIC -> tr("Play Integrity Fix")
    else -> tr("Play Integrity Fix")
}

private fun channelLabel(channel: PifChannel): String = when (channel) {
    PifChannel.RELEASE -> tr("Release")
    PifChannel.BETA -> tr("Beta")
    PifChannel.CANARY -> tr("Canary")
}

private fun channelSummary(channel: PifChannel): String = when (channel) {
    PifChannel.RELEASE -> tr("Stable Android release")
    PifChannel.BETA -> tr("Public beta preview")
    PifChannel.CANARY -> tr("Canary (alpha) preview")
}

private fun variantAuthor(variant: PifVariant): String = when (variant.kind) {
    PifVariantKind.FORK -> "osm0sis & chiteroman"
    PifVariantKind.INJECT -> "chiteroman & KOWX712 (INJECT)"
    PifVariantKind.CLASSIC -> "chiteroman / JingMatrix"
    PifVariantKind.UNKNOWN -> variant.moduleId
}

private fun toggleSummary(key: String): String = when (key) {
    "spoofBuild" -> tr("Spoof Build fields (fingerprint, model, …)")
    "spoofProps" -> tr("Spoof system properties")
    "spoofProvider" -> tr("Spoof the keystore provider")
    "spoofSignature" -> tr("Spoof the ROM signature (needs classes.dex)")
    "spoofVendingBuild" -> tr("Spoof the Play Store build")
    "spoofVendingFinger" -> tr("Spoof the Play Store fingerprint")
    "spoofVendingSdk" -> tr("Spoof the Play Store SDK level")
    "spoofPatch" -> tr("Spoof the security patch date")
    "spoofPixel" -> tr("Enable Pixel feature spoofing")
    "spoofPhotos" -> tr("Unlimited Google Photos backup")
    "spoofApps" -> tr("Spoof the installed app list")
    else -> key
}
