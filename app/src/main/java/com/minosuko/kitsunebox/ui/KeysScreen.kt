package com.minosuko.kitsunebox.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.data.GreenRating
import com.minosuko.kitsunebox.data.KeyboxItem
import com.minosuko.kitsunebox.data.KeyboxRepository
import com.minosuko.kitsunebox.data.KeyboxStatus
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSkeleton
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.list.rows
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

@Composable
fun KeysScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: (@Composable () -> Unit)?,
    showToast: (String) -> Unit,
    openBrowser: (String) -> Unit,
    showGreenBadge: Boolean = true,
    onOpenPreview: () -> Unit = {},
) {
    LaunchedEffect(Unit) { viewModel.ensureKeysLoaded() }
    val listState = rememberLazyListState()
    val canScroll = listState.canScrollForward || listState.canScrollBackward
    val libraryRefresh: (suspend () -> Unit)? = if (canScroll) ({ viewModel.refreshKeys() }) else null
    var selected by remember { mutableStateOf<KeyboxItem?>(null) }
    var lastShown by remember { mutableStateOf<KeyboxItem?>(null) }
    if (selected != null) lastShown = selected

    var query by remember { mutableStateOf("") }
    // One seconds-level clock for the whole page, shared by the expiry gauges so every row does
    // not start its own timer.
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }

    // Local import: pick an xml, which also goes to the preview page first rather than writing directly.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) viewModel.prepareLocalImport(uri) }

    // Once the preview is ready, jump to the preview page (only once, to avoid repeated pushes on recomposition).
    var previewOpened by remember { mutableStateOf(false) }
    LaunchedEffect(state.preview) {
        if (state.preview != null && !previewOpened) {
            previewOpened = true
            onOpenPreview()
        } else if (state.preview == null) {
            previewOpened = false
        }
    }

    val allItems = state.allItems
    val usableCount = allItems.count { it.usable }

    ShortContentPullRefresh(
        enabled = !canScroll,
        refreshing = state.keysLoading,
        onRefresh = { viewModel.refreshKeys() },
    ) {
    val glassColors = glassListColors()
MochiLazyLargeTitleScaffold(
        title = tr("Keybox"),
        subtitle = if (state.keysLoading) {
            val percent = (state.refreshDone * 100) / state.refreshTotal.coerceAtLeast(1)
            tr("Refreshing {0}% · {1}/{2} sources", percent, state.refreshDone, state.refreshTotal)
        } else {
            tr("{0} available of {1}", usableCount, allItems.size)
        },
        navigationIcon = navigationIcon,
        actions = {
            // Same grouped glass pill as the Home and Modules Repo pages.
            MochiBarGroup(navId = "keybox.actions") {
                MochiBarGroupItem(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    navId = "keybox.actions",
                    contentKey = "import",
                ) { MochiIonicon("document-attach", contentDescription = tr("Import keybox.xml locally")) }
                MochiBarGroupItem(
                    // Kept enabled while loading: a disabled bar button dims its content, which would
                    // wash out the progress ring. loadKeys() itself ignores re-entrant calls.
                    onClick = { if (!state.keysLoading) viewModel.loadKeys() },
                    navId = "keybox.actions",
                    contentKey = "refresh",
                ) {
                    if (state.keysLoading) {
                        MochiActivityIndicator(size = 18.dp)
                    } else {
                        MochiIonicon("refresh", contentDescription = tr("Refresh keybox library"))
                    }
                }
            }
        },
        onRefresh = libraryRefresh,
        listState = listState,
    ) {
        item(key = "mode") {
            MochiSegmentedControl(
                selectedIndex = if (state.showArchived) 1 else 0,
                onSelect = { index ->
                    val wantArchived = index == 1
                    if (wantArchived != state.showArchived) viewModel.toggleArchived()
                },
                items = persistentListOf(tr("Available"), tr("All")),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item(key = "search") {
            MochiSearchBar(
                query = query,
                onQueryChange = { query = it },
                placeholder = tr("Search file name, SHA-256 or features"),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val hasFailure = state.sources.any { it.error != null }
        if (hasFailure && !state.keysLoading) {
            item(key = "retry") {
                MochiListCard(colors = glassListColors()) {
                    MochiListButton(
                        text = tr("Retry failed sources"),
                        onClick = { viewModel.loadKeys() },
                        colors = glassListColors(),
                    )
                }
            }
        }

        if (state.keysLoading && !state.keysLoadedOnce) {
            item(key = "loading") {
                MochiListCard(colors = glassListColors()) {
                    // Skeleton rows are quieter than a spinner plus a line of text, and they do not
                    // look like results that have already arrived.
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        repeat(3) { index ->
                            MochiSkeleton(
                                loading = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) { }
                            if (index < 2) Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }

        val install = state.install
        if (install != null) {
            item(key = "install") {
                MochiListCard(colors = glassListColors()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                    ) {
                        Text(install.name, style = MochiTheme.textStyles.bodyLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(install.phase, style = MochiTheme.textStyles.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                        KitsuneProgressBar(install.fraction)
                        val result = install.result
                        if (result != null) {
                            Spacer(Modifier.height(14.dp))
                            Text(result.title, style = MochiTheme.textStyles.bodyLarge)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                result.detail,
                                style = MochiTheme.textStyles.bodyMedium,
                                color = MochiTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!install.running) {
                            Spacer(Modifier.height(14.dp))
                            MochiButton(
                                onClick = { viewModel.dismissInstall() },
                                style = MochiButtonStyle.Tonal,
                            ) { Text(tr("Close")) }
                        }
                    }
                }
            }
        }

        state.sources.forEach { source ->
            val q = query.trim()
            val visibleRows = allItems
                .filter { it.sourceId == source.sourceId }
                .filter { state.showArchived || it.usable }
                .filter {
                    q.isBlank() ||
                        it.name.contains(q, ignoreCase = true) ||
                        it.uid.contains(q, ignoreCase = true) ||
                        it.sha256.orEmpty().contains(q, ignoreCase = true) ||
                        it.detail.contains(q, ignoreCase = true)
                }
                .sortedWith(compareByDescending<KeyboxItem> { it.usable }.thenByDescending { it.updatedAt ?: 0L })

            mochiListSection(colors = glassColors, 
                key = "source-${source.sourceId}",
                header = "${source.sourceTitle}${tr(" (")}${visibleRows.size}${tr(")")}",
                footer = when (source.sourceId) {
                    KeyboxRepository.KOWX712_ID -> tr("This source's download endpoint requires a Cloudflare CAPTCHA; tapping an entry opens it in the browser.")
                    else -> tr("Tap an entry to preview first; nothing is written until you confirm. The original file is backed up automatically before replacement.")
                },
            ) {
                if (source.error != null) {
                    row(key = "error") {
                        MochiListRow(
                            title = tr("Fetch failed"),
                            subtitle = source.error,
                            destructive = true,
                            leading = { MochiIonicon("alert-circle") },
                        )
                    }
                } else if (visibleRows.isEmpty()) {
                    row(key = "empty") {
                        MochiEmptyState(
                            title = when {
                                q.isNotBlank() -> tr("No matching keyboxes")
                                state.showArchived -> tr("No entries")
                                else -> tr("No usable keyboxes")
                            },
                            message = when {
                                q.isNotBlank() -> tr("Try another keyword, or clear the search")
                                state.showArchived -> tr("This source returned no entries this time")
                                else -> tr("Switch to \"All\" to view expired and revoked archives")
                            },
                            icon = { MochiIonicon("key") },
                            action = {
                                if (q.isNotBlank()) {
                                    MochiButton(
                                        onClick = { query = "" },
                                        style = MochiButtonStyle.Tonal,
                                    ) { Text(tr("Clear search")) }
                                } else {
                                    MochiButton(
                                        onClick = { viewModel.loadKeys() },
                                        style = MochiButtonStyle.Tonal,
                                    ) { Text(tr("Fetch again")) }
                                }
                            },
                        )
                    }
                } else {
                    rows(visibleRows, key = { it.uid }) { item ->
                        // Colors must be resolved in a Composable context first: drawWithContent's
                        // lambda is not @Composable.
                        val barColor = statusBarColor(item)
                        Column(Modifier.fillMaxWidth()) {
                            MochiListRow(
                                title = item.name,
                                subtitle = subtitleOf(item),
                                modifier = Modifier.drawWithContent {
                                    drawContent()
                                    // 3dp status bar on the left edge: quieter than a colored pill,
                                    // and much easier to scan at a glance.
                                    drawRect(
                                        color = barColor,
                                        size = Size(3.dp.toPx(), size.height),
                                    )
                                },
                                leading = { MochiIonicon("key") },
                                status = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (showGreenBadge) GreenChip(item.green)
                                        StatusChip(item)
                                    }
                                },
                                onClick = { selected = item },
                            )
                            item.expiresAt?.let { expiry ->
                                ExpiryGauge(
                                    expiresAt = expiry,
                                    nowMs = nowMs,
                                    modifier = Modifier
                                        .padding(horizontal = 18.dp)
                                        .padding(bottom = 12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

    }
    }

    val dialogItem = lastShown
    MochiDialog(
        visible = selected != null,
        onDismissRequest = { selected = null },
        title = dialogItem?.name.orEmpty(),
        message = dialogItem?.let { describe(it) },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = if (dialogItem?.downloadUrl != null) tr("Preview install") else tr("Open in browser"),
                role = MochiDialogActionRole.Primary,
                onClick = {
                    val target = dialogItem
                    if (target != null) {
                        if (target.downloadUrl != null) {
                            // Only download and generate the preview; nothing is written to the device; the confirmation action happens on the preview page.
                            viewModel.prepareInstall(target)
                        } else {
                            openBrowser(target.sourcePageUrl)
                            showToast(tr("Browser opened; complete the verification and download manually"))
                        }
                    }
                    selected = null
                },
            ),
        ),
    )
}

private fun subtitleOf(item: KeyboxItem): String {
    val updated = item.updatedAt?.let { tr("{0} update(s)", formatDateTime(it)) } ?: tr("Update time unknown")
    val expires = item.expiresAt?.let { tr("Expires {0}", formatDate(it)) }
    return if (expires != null) "$updated${tr(",")}$expires" else updated
}

/** Status bar color: revoked/expired use the error color, usable the primary color, unknown outline. */
@Composable
private fun statusBarColor(item: KeyboxItem): Color {
    val scheme = MochiTheme.colorScheme
    return when (item.status) {
        KeyboxStatus.REVOKED -> scheme.error
        KeyboxStatus.EXPIRED -> scheme.error.copy(alpha = 0.65f)
        KeyboxStatus.USABLE -> scheme.primary
        else -> scheme.outline.copy(alpha = 0.45f)
    }
}

private fun describe(item: KeyboxItem): String {
    val greenText = when (item.green) {
        GreenRating.THREE_GREEN -> tr("Yes (source rating 3/3)")
        GreenRating.NOT_THREE -> tr("No ({0})", item.greenDetail ?: tr("Source rating below 3/3"))
        GreenRating.UNVERIFIED -> tr("Cannot determine ({0})", item.greenDetail ?: tr("Source gave no rating"))
    }
    return buildString {
        appendLine(tr("Source: {0}", item.sourceTitle))
        appendLine(tr("Status: {0}", item.statusLabel))
        appendLine(tr("Triple green: {0}", greenText))
        appendLine(tr("Updated: {0} ({1})", formatDateTime(item.updatedAt), relativeTime(item.updatedAt)))
        appendLine(tr("Expires: {0}", formatDate(item.expiresAt)))
        if (item.detail.isNotBlank()) appendLine(tr("Features: {0}", item.detail))
        item.sha256?.let { appendLine("SHA-256: ${it.take(24)}…") }
        if (item.downloadUrl == null) {
            appendLine()
            append(tr("This source requires a CAPTCHA for downloads; you can only open it in a browser and download manually."))
        }
    }
}
