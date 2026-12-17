package com.minosuko.kitsunebox.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

/**
 * RKP (Remote Key Provisioning) workbench: the CDI_Leaf seed and provisioning token for
 * RKP-signed keyboxes, plus the signing keybox used to sign on this device.
 */
@Composable
fun RkpScreen(
    settings: com.minosuko.kitsunebox.data.AppSettings,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
) {
    val glassColors = glassListColors()
    var seed by remember(settings.rkpSeed) { mutableStateOf(settings.rkpSeed) }
    var token by remember(settings.rkpToken) { mutableStateOf(settings.rkpToken) }

    val pickKeybox = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.importRkpSigningKeybox(uri)
    }

    MochiLazyCompactTitleScaffold(
        title = tr("RKP"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(
            colors = glassColors,
            key = "rkp-config",
            header = tr("RKP config"),
        ) {
            row(key = "seed") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(tr("CDI_Leaf seed"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    MochiTextField(
                        value = seed,
                        onValueChange = { seed = it },
                        placeholder = tr("Paste base64 or hex (32 bytes)"),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (settings.rkpSeed.isNotBlank()) {
                        Text(
                            tr("Saved"),
                            style = MochiTheme.textStyles.footnote,
                            color = MochiTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            row(key = "token") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(tr("Token"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    MochiTextField(
                        value = token,
                        onValueChange = { token = it },
                        placeholder = tr("Provisioning token"),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            row(key = "save") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    MochiButton(
                        onClick = { viewModel.setRkpConfig(seed, token) },
                        style = MochiButtonStyle.Filled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(tr("Save"))
                    }
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "signing",
            header = tr("Signing keybox"),
            footer = tr("The signing keybox is the keybox.xml the module uses to sign. Keep the seed and token on this device; RKP-rooted keyboxes renew themselves every few weeks."),
        ) {
            row(key = "signing-path") {
                MochiListRow(
                    title = tr("Imported signing keybox"),
                    value = settings.rkpSigningKeyboxPath?.substringAfterLast('/') ?: tr("None"),
                    subtitle = settings.rkpSigningKeyboxPath,
                    leading = { MochiLucideIcon("key") },
                )
            }
            row(key = "signing-import") {
                MochiListRow(
                    title = tr("Choose file"),
                    leading = { MochiLucideIcon("cloud-download") },
                    chevron = true,
                    onClick = { pickKeybox.launch("*/*") },
                )
            }
            row(key = "signing-write") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    MochiButton(
                        onClick = { viewModel.writeSigningKeyboxToTarget() },
                        style = MochiButtonStyle.Tonal,
                        enabled = settings.rkpSigningKeyboxPath != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(tr("Write to target"))
                    }
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}
