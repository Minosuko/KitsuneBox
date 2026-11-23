package com.minosuko.kitsunebox.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.minosuko.kitsunebox.BuildConfig
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

@Composable
fun AboutScreen(navigationIcon: @Composable () -> Unit) {
    val context = LocalContext.current
    // Use the system app icon so it matches the desktop logo exactly (adaptive icons are rendered by the system).
    // PackageManager icon reads can block, so run them on the IO thread to avoid stalling the main thread when entering the About page.
    val appIcon by produceState<ImageBitmap?>(initialValue = null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(context.packageName)
                    .toBitmap(192, 192)
                    .asImageBitmap()
            }.getOrNull()
        }
    }
    fun open(url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    val glassColors = glassListColors()
    MochiLazyCompactTitleScaffold(
        title = tr("About"),
        navigationIcon = navigationIcon,
    ) {
        item(key = "hero") {
            MochiListCard(colors = glassListColors()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    appIcon?.let { bitmap ->
                        Image(
                            bitmap = bitmap,
                            contentDescription = "KitsuneBox logo",
                            modifier = Modifier
                                .size(96.dp)
                                .clip(RoundedCornerShape(24.dp)),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("KitsuneBox", style = MochiTheme.textStyles.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("A small toolbox for a rooted device · v{0}", BuildConfig.VERSION_NAME),
                        style = MochiTheme.textStyles.bodyMedium,
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        mochiListSection(colors = glassColors,key = "about", header = tr("About")) {
            row(key = "author") {
                MochiListRow(tr("Author"), value = "Minosuko")
            }
            row(key = "version") {
                MochiListRow(tr("Version"), value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            }
            row(key = "package") {
                MochiListRow(tr("Package name"), value = BuildConfig.APPLICATION_ID)
            }
            row(key = "project") {
                MochiListRow(
                    title = tr("Project URL"),
                    subtitle = "https://github.com/Minosuko/KitsuneBox",
                    value = tr("Open"),
                    chevron = true,
                    leading = { MochiIonicon("logo-github") },
                    onClick = { open("https://github.com/Minosuko/KitsuneBox") },
                )
            }
        }

        mochiListSection(colors = glassColors,
            key = "thanks",
            header = tr("Credits"),
            footer = tr("UI and theme by mochi-compose; key attestation inspired by KeyAttestation."),
        ) {
            row(key = "roottoolbox") {
                MochiListRow(
                    title = "RootToolbox",
                    subtitle = "https://github.com/p90rushb666/RootToolbox",
                    leading = { MochiIonicon("logo-github") },
                    chevron = true,
                    onClick = { open("https://github.com/p90rushb666/RootToolbox") },
                )
            }
            row(key = "keyattestation") {
                MochiListRow(
                    title = "KeyAttestation",
                    subtitle = tr("Reference implementation of key attestation"),
                    leading = { MochiIonicon("logo-github") },
                    chevron = true,
                    onClick = { open("https://github.com/vvb2060/KeyAttestation") },
                )
            }
            row(key = "mochi") {
                MochiListRow(
                    title = "mochi-compose",
                    subtitle = tr("iOS-style Compose theme and component library"),
                    leading = { MochiIonicon("logo-github") },
                    chevron = true,
                    onClick = { open("https://github.com/feice11/mochi-compose") },
                )
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}
