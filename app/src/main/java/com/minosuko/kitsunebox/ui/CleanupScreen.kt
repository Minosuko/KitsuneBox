package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.CleanupItem
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold

/** Cleanup: downloaded packages and on-disk caches, opened as a sub-page from Settings. */
@Composable
fun CleanupScreen(
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
) {
    var cleanupItems by remember { mutableStateOf<List<CleanupItem>>(emptyList()) }
    var pendingCleanup by remember { mutableStateOf<CleanupItem?>(null) }
    val glassColors = glassListColors()

    // Footprints are recomputed every time the page opens and after each cleanup.
    LaunchedEffect(Unit) { viewModel.loadCleanupItems { cleanupItems = it } }

    MochiLazyCompactTitleScaffold(
        title = tr("Cleanup"),
        subtitle = tr("Downloaded packages, caches, and reports"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors, key = "cleanup") {
            if (cleanupItems.isEmpty()) {
                row(key = "cleanup-placeholder") {
                    MochiListRow(title = tr("Checking…"))
                }
            }
            cleanupItems.forEach { item ->
                row(key = "cleanup-${item.id}") {
                    MochiListRow(
                        title = item.title,
                        subtitle = item.detail,
                        leading = { MochiLucideIcon(cleanupIcon(item.id)) },
                        onClick = if (item.hasData) {
                            { pendingCleanup = item }
                        } else {
                            null
                        },
                    )
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }

    // Cleanup confirmation: downloaded packages cannot be recovered; caches are re-fetched when needed.
    MochiDialog(
        visible = pendingCleanup != null,
        onDismissRequest = { pendingCleanup = null },
        title = tr("Cleanup"),
        message = pendingCleanup?.let { item ->
            tr("{0} will be deleted. This cannot be undone.", item.title)
        },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Clean up"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    val item = pendingCleanup
                    pendingCleanup = null
                    if (item != null) viewModel.runCleanup(item.id) { refreshed -> cleanupItems = refreshed }
                },
            ),
        ),
    )
}

private fun cleanupIcon(id: String): String = when (id) {
    "module-downloads" -> "download"
    "catalog-downloads" -> "cloud-download"
    "catalog-cache" -> "folder"
    "github-cache" -> "git-branch"
    "pif-cache" -> "smartphone"
    "rkp-cache" -> "cpu"
    "revocation" -> "server"
    "crash" -> "circle-exclamation-point"
    "dexopt-reports" -> "zap"
    else -> "info"
}
