package com.minosuko.kitsunebox.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.BuildConfig
import com.minosuko.kitsunebox.data.AppSettings
import com.minosuko.kitsunebox.data.DarkMode
import com.minosuko.kitsunebox.data.SeedColors
import com.minosuko.kitsunebox.i18n.AppLanguage
import com.minosuko.kitsunebox.i18n.I18n
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiChipGroup
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiSlider
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

@Composable
fun SettingsScreen(
    settings: AppSettings,
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: (@Composable () -> Unit)?,
    onOpenTargets: () -> Unit,
    onOpenLanguage: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    var showRevocationDialog by remember { mutableStateOf(false) }
    val glassColors = glassListColors()
    val darkActive = when (settings.darkMode) {
        DarkMode.SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }

    // Custom background image picker: the chosen image is copied into app storage by the ViewModel.
    val context = LocalContext.current
    val pickBackground = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.importCustomBackground(context, uri)
    }

    MochiLazyLargeTitleScaffold(
        title = tr("Settings"),
        subtitle = tr("Appearance and behavior"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors,
            key = "appearance",
            header = tr("Appearance"),
            footer = if (settings.monet) tr("When wallpaper colors are enabled, the theme color has no effect.") else tr("Light and dark modes share the same theme color."),
        ) {
            row(key = "mode") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    MochiSegmentedControl(
                        selectedIndex = when (settings.darkMode) {
                            DarkMode.SYSTEM -> 0
                            DarkMode.LIGHT -> 1
                            DarkMode.DARK -> 2
                        },
                        onSelect = { index ->
                            viewModel.setDarkMode(
                                when (index) {
                                    1 -> DarkMode.LIGHT
                                    2 -> DarkMode.DARK
                                    else -> DarkMode.SYSTEM
                                },
                            )
                        },
                        items = persistentListOf(tr("Follow system"), tr("Light"), tr("Dark")),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (darkActive) {
                row(key = "amoled") {
                    MochiListRow(
                        title = tr("AMOLED dark"),
                        subtitle = tr("Use pure black backgrounds to save power on AMOLED screens"),
                        trailing = { MochiSwitch(settings.amoledDark, { viewModel.setAmoledDark(it) }) },
                    )
                }
            }
            row(key = "text-scale") {
                // Same control style as the theme switch above: a segmented selection.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Text(tr("Text size"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    MochiSegmentedControl(
                        selectedIndex = TextScalePresets.indices
                            .minByOrNull { kotlin.math.abs(TextScalePresets[it].first - settings.textScale) }
                            ?: 1,
                        onSelect = { index -> viewModel.setTextScale(TextScalePresets[index].first) },
                        items = persistentListOf(*TextScalePresets.map { tr(it.second) }.toTypedArray()),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            row(key = "monet") {
                MochiListRow(
                    title = tr("Wallpaper colors"),
                    subtitle = tr("Generate colors automatically from the system wallpaper"),
                    trailing = { MochiSwitch(settings.monet, { viewModel.setMonet(it) }) },
                )
            }
            row(key = "liquid-glass") {
                MochiListRow(
                    title = tr("Liquid glass"),
                    subtitle = tr("Bars, menus and alerts use iOS liquid glass."),
                    trailing = { MochiSwitch(settings.liquidGlass, { viewModel.setLiquidGlass(it) }) },
                )
            }
            if (settings.liquidGlass) {
                row(key = "glass-blur-only") {
                    MochiListRow(
                        title = tr("Efficiency mode"),
                        subtitle = tr("Keeps blur and tint only; disables refraction, dispersion and optical edges."),
                        trailing = { MochiSwitch(settings.glassBlurOnly, { viewModel.setGlassBlurOnly(it) }) },
                    )
                }
            }
            row(key = "custom-background") {
                MochiListRow(
                    title = tr("Background image"),
                    subtitle = tr("Draw the bundled Kitsune.jpg or your own image behind the interface"),
                    trailing = { MochiSwitch(settings.customBackground, { viewModel.setCustomBackground(it) }) },
                )
            }
            if (settings.customBackground) {
                row(key = "background-pick") {
                    MochiListRow(
                        title = tr("Choose image"),
                        subtitle = if (settings.backgroundPath == null) {
                            tr("Stock: Kitsune.jpg")
                        } else {
                            tr("Custom image selected")
                        },
                        leading = { MochiIonicon("image") },
                        onClick = { pickBackground.launch("image/*") },
                    )
                }
                if (settings.backgroundPath != null) {
                    row(key = "background-stock") {
                        MochiListRow(
                            title = tr("Reset to stock"),
                            subtitle = tr("Use the bundled Kitsune.jpg again"),
                            leading = { MochiIonicon("refresh") },
                            onClick = { viewModel.useStockBackground() },
                        )
                    }
                }
                row(key = "background-gradient") {
                    MochiListRow(
                        title = tr("Background gradient"),
                        subtitle = tr("Fade the image into the theme colors so content stays readable"),
                        trailing = { MochiSwitch(settings.backgroundGradient, { viewModel.setBackgroundGradient(it) }) },
                    )
                }
            }
            row(key = "seeds") {
                MochiChipGroup(
                    modifier = Modifier.fillMaxWidth(),
                    wrap = true,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    SeedColors.forEach { (name, value) ->
                        MochiChip(
                            label = tr(name),
                            selected = settings.keyColor == value,
                            enabled = !settings.monet,
                            onClick = { viewModel.setKeyColor(value) },
                            leadingIcon = {
                                Canvas(Modifier.size(10.dp)) { drawCircle(Color(value)) }
                            },
                        )
                    }
                }
            }
            if (settings.keyColor != null && !settings.monet) {
                row(key = "reset-color") {
                    MochiListRow(tr("Restore default theme color"), onClick = { viewModel.setKeyColor(null) })
                }
            }
        }

        mochiListSection(colors = glassColors,
            key = "language",
            header = tr("Language"),
            footer = tr("The interface refreshes immediately after changing the language."),
        ) {
            row(key = "language-select") {
                MochiListRow(
                    title = tr("Language"),
                    value = currentLanguageName(),
                    chevron = true,
                    leading = { MochiIonicon("language") },
                    onClick = onOpenLanguage,
                )
            }
        }

        mochiListSection(colors = glassColors,key = "general", header = tr("General")) {
            row(key = "auto-root") {
                MochiListRow(
                    title = tr("Check on launch"),
                    subtitle = tr("Check Root and keybox only when the app is reopened; not when returning from the background"),
                    trailing = { MochiSwitch(settings.autoCheckRoot, { viewModel.setAutoCheckRoot(it) }) },
                )
            }
            row(key = "archived") {
                MochiListRow(
                    title = tr("Show archive by default"),
                    subtitle = tr("Show expired and revoked entries in the keybox library by default"),
                    trailing = {
                        MochiSwitch(settings.showArchivedByDefault, { viewModel.setShowArchivedDefault(it) })
                    },
                )
            }
        }

        mochiListSection(colors = glassColors,key = "interaction", header = tr("Interaction")) {
            row(key = "predictive") {
                MochiListRow(
                    title = tr("Predictive back gesture"),
                    subtitle = tr("Scale the page with the gesture when going back"),
                    trailing = { MochiSwitch(settings.predictiveBack, { viewModel.setPredictiveBack(it) }) },
                )
            }
            row(key = "green-badge") {
                MochiListRow(
                    title = tr("Show triple-green badges"),
                    subtitle = tr("Mark triple-green ratings in the keybox list"),
                    trailing = { MochiSwitch(settings.showGreenBadge, { viewModel.setShowGreenBadge(it) }) },
                )
            }
        }

        mochiListSection(colors = glassColors,key = "keybox", header = tr("Key")) {
            row(key = "target") {
                MochiListRow(
                    title = tr("Target"),
                    subtitle = tr("Determines where keybox.xml is written"),
                    value = tr("View"),
                    chevron = true,
                    onClick = onOpenTargets,
                )
            }
            row(key = "keep-backups") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(tr("Keep latest N backups"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tr("Keep only the latest N .bak files during bulk cleanup"),
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                    )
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
                        ) { MochiIonicon("remove", contentDescription = tr("Decrease")) }
                        Text(tr("{0} items", settings.keepBackups), style = MochiTheme.textStyles.bodyLarge)
                        MochiIconButton(
                            onClick = { viewModel.setKeepBackups(settings.keepBackups + 1) },
                            style = MochiButtonStyle.Tonal,
                            size = 36.dp,
                        ) { MochiIonicon("add", contentDescription = tr("Increase")) }
                    }
                }
            }
        }

        mochiListSection(colors = glassColors,
            key = "revocation",
            header = tr("Revocation list"),
            footer = tr("Data comes from Google's official endpoint and is cached locally. After 24 hours, the Key Check page prompts for an update; accessing Google from mainland China may require a VPN."),
        ) {
            row(key = "revocation-info") {
                MochiListRow(
                    title = tr("Last updated"),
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
        }

        mochiListSection(colors = glassColors,
            key = "security",
            header = tr("Security"),
            footer = tr("When enabled, device lock-screen credentials are verified before every actual write."),
        ) {
            row(key = "credential") {
                MochiListRow(
                    title = tr("Verify device credentials before writing"),
                    subtitle = tr("Use lock-screen PIN / pattern / biometrics"),
                    trailing = { MochiSwitch(settings.requireCredential, { viewModel.setRequireCredential(it) }) },
                )
            }
            row(key = "auto-accessibility") {
                MochiListRow(
                    title = tr("Auto-restore keep-alive service"),
                    subtitle = tr("Re-enable the accessibility keep-alive after reboot (requires Root)"),
                    trailing = { MochiSwitch(settings.autoRestoreAccessibility, { viewModel.setAutoRestoreAccessibility(it) }) },
                )
            }
            row(key = "secure-screen") {
                MochiListRow(
                    title = tr("Block screen capture"),
                    subtitle = tr("Prevents screenshots, recording, and a visible recents thumbnail (FLAG_SECURE)"),
                    trailing = { MochiSwitch(settings.secureScreen, { viewModel.setSecureScreen(it) }) },
                )
            }
        }

        mochiListSection(colors = glassColors,
            key = "attestation",
            header = tr("Key Check"),
            footer = tr("Use Android's official key attestation: generate a one-time key, validate the certificate chain to a Google attestation root, and check the revocation list. No Root required."),
        ) {
            row(key = "details") {
                MochiListRow(
                    title = tr("Show certificate chain and details"),
                    subtitle = tr("When off, only the \"Valid / Invalid\" verdict is shown"),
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
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tr("Some devices' Keystore may hang; after the timeout, \"Cannot check\" is shown"),
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                    )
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
            key = "info",
            header = tr("About"),
        ) {
            row(key = "about") {
                MochiListRow(
                    title = tr("KitsuneBox"),
                    subtitle = tr("Version {0}", BuildConfig.VERSION_NAME),
                    leading = { MochiIonicon("information-circle") },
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

/** Preset text scales for the segmented control (scale factor to label). */
private val TextScalePresets: List<Pair<Float, String>> = listOf(
    0.85f to "Small",
    1f to "Default",
    1.15f to "Large",
    1.3f to "Larger",
)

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
