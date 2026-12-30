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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.KeyboxSecurityState
import com.minosuko.kitsunebox.core.KeyboxSecurityLevel
import com.minosuko.kitsunebox.data.GreenRating
import com.minosuko.kitsunebox.data.KeyboxItem
import com.minosuko.kitsunebox.data.KeyboxRepository
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiChipGroup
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
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.list.rows
import ui.feice.mochi.theme.MochiMaterials
import ui.feice.mochi.anim.mochiReduceMotion
import ui.feice.mochi.effect.scroll.mochiVelocityBlur
import ui.feice.mochi.theme.MochiMaterialsScope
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
    scrollBlur: Boolean = false,
    onOpenPreview: () -> Unit = {},
) {
    LaunchedEffect(Unit) { viewModel.ensureKeysLoaded() }
    val listState = rememberLazyListState()
    val blurRows = scrollBlur && !mochiReduceMotion()
    val canScroll = listState.canScrollForward || listState.canScrollBackward
    val libraryRefresh: (suspend () -> Unit)? = if (canScroll) ({ viewModel.refreshKeys() }) else null
    var selected by remember { mutableStateOf<KeyboxItem?>(null) }
    var lastShown by remember { mutableStateOf<KeyboxItem?>(null) }
    if (selected != null) lastShown = selected

    var query by remember { mutableStateOf("") }
    // Security-level filter: TEE / StrongBox are mutually exclusive; tapping again clears it.
    var securityFilter by remember { mutableStateOf<KeyboxSecurityLevel?>(null) }
    val hasActiveFilters = securityFilter != null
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
        val cardCorner = MochiListDefaults.SectionCorner
        MochiLazyLargeTitleScaffold(
            title = tr("Keybox"),
        subtitle = if (state.keysLoading) {
            if (state.keysTotal > 0) {
                tr("Loading {0}/{1} keys…", state.keysReady, state.keysTotal)
            } else {
                tr("Fetching key sources {0}/{1}", state.refreshDone, state.refreshTotal.coerceAtLeast(1))
            }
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
                ) { MochiLucideIcon("paperclip", contentDescription = tr("Import keybox.xml locally")) }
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
                        MochiLucideIcon("rotate-cw", contentDescription = tr("Refresh keybox library"))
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
            // MochiSearchBar asks the mochi glass engine for a real backdrop-sampling field. That
            // surface renders wrong (and is the known GPU crash path on Adreno 6xx), so the field
            // is pinned to the plain translucent capsule here; the page keeps the app's own
            // self-drawn glass look instead.
            MochiMaterialsScope(MochiMaterials()) {
                MochiSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = tr("Search file name, brand, SHA-256 or features"),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item(key = "security-filter") {
            MochiChipGroup(
                modifier = Modifier.fillMaxWidth(),
                wrap = true,
            ) {
                MochiChip(
                    label = "TEE",
                    selected = securityFilter == KeyboxSecurityLevel.TEE,
                    onClick = {
                        securityFilter = if (securityFilter == KeyboxSecurityLevel.TEE) null else KeyboxSecurityLevel.TEE
                    },
                )
                MochiChip(
                    label = "StrongBox",
                    selected = securityFilter == KeyboxSecurityLevel.STRONGBOX,
                    onClick = {
                        securityFilter = if (securityFilter == KeyboxSecurityLevel.STRONGBOX) null else KeyboxSecurityLevel.STRONGBOX
                    },
                )
            }
        }

        val hasFailure = state.sources.any { it.error != null }
        if (hasFailure && !state.keysLoading) {
            item(key = "retry") {
                MochiListCard(
                    modifier = Modifier.liquidGlassSheen(cardCorner),
                    colors = glassColors,
                ) {
                    MochiListButton(
                        text = tr("Retry failed sources"),
                        onClick = { viewModel.loadKeys() },
                        colors = glassColors,
                    )
                }
            }
        }

        // First load after a cold start shows one centered progress card; the list and all device
        // sources appear together. Later refreshes keep the old list until the new data is ready.
        if (!state.keysLoadedOnce) {
            item(key = "loading") {
                MochiListCard(
                    modifier = Modifier.liquidGlassSheen(cardCorner),
                    colors = glassColors,
                ) {
                    val total = state.keysTotal
                    val ready = state.keysReady.coerceAtMost(total)
                    val progressText = if (total > 0) {
                        tr("Loaded {0} / {1}", ready, total)
                    } else {
                        tr("Fetching key sources {0}/{1}", state.refreshDone, state.refreshTotal.coerceAtLeast(1))
                    }
                    val hint = if (total > 0) {
                        tr("Parsing device sources and security levels")
                    } else {
                        tr("Fetching key list…")
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        MochiActivityIndicator(size = 32.dp)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = progressText,
                            style = MochiTheme.textStyles.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = hint,
                            style = MochiTheme.textStyles.footnote,
                            color = MochiTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        val install = state.install
        if (install != null) {
            item(key = "install") {
                MochiListCard(
                    modifier = Modifier.liquidGlassSheen(cardCorner),
                    colors = glassColors,
                ) {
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
                    securityFilter == null ||
                        (state.keyboxSecurity[it.favoriteKey] as? KeyboxSecurityState.Resolved)?.level == securityFilter
                }
                .filter {
                    q.isBlank() ||
                        it.name.contains(q, ignoreCase = true) ||
                        it.uid.contains(q, ignoreCase = true) ||
                        it.sha256.orEmpty().contains(q, ignoreCase = true) ||
                        it.rkpBrand?.name.orEmpty().contains(q, ignoreCase = true) ||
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
                            leading = { MochiLucideIcon("circle-exclamation-point") },
                        )
                    }
                } else if (visibleRows.isEmpty()) {
                    row(key = "empty") {
                        MochiEmptyState(
                            title = when {
                                q.isNotBlank() -> tr("No matching keyboxes")
                                hasActiveFilters -> tr("No keyboxes match the filters")
                                state.showArchived -> tr("No entries")
                                else -> tr("No usable keyboxes")
                            },
                            message = when {
                                q.isNotBlank() -> tr("Try another keyword, or clear the search")
                                hasActiveFilters -> tr("Try another keyword or filter")
                                state.showArchived -> tr("This source returned no entries this time")
                                else -> tr("Switch to \"All\" to view expired and revoked archives")
                            },
                            icon = { MochiLucideIcon("key") },
                            action = {
                                if (q.isNotBlank() || hasActiveFilters) {
                                    MochiButton(
                                        onClick = {
                                            query = ""
                                            securityFilter = null
                                        },
                                        style = MochiButtonStyle.Tonal,
                                    ) { Text(tr("Clear search and filters")) }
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
                        val brand = item.rkpBrand
                        val securityState = state.keyboxSecurity[item.favoriteKey]
                        val titleTrailing: (@Composable () -> Unit)? = when {
                            brand != null -> {
                                {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        RkpBrandPill(brand = brand, compact = true)
                                        if (item.sourceId == KeyboxRepository.EVOKER_ID) {
                                            KeyboxSecurityBadge(state = securityState)
                                        }
                                    }
                                }
                            }
                            item.sourceId == KeyboxRepository.EVOKER_ID -> {
                                { KeyboxSecurityBadge(state = securityState) }
                            }
                            else -> null
                        }
                         Column(
                             Modifier.fillMaxWidth().then(
                                 if (blurRows) {
                                     Modifier.mochiVelocityBlur(
                                         state = listState,
                                         maxBlur = 5.dp,
                                         deadZoneVelocity = 1200.dp,
                                         fullBlurVelocity = 4200.dp,
                                     )
                                 } else {
                                     Modifier
                                 },
                             ),
                         ) {
                            MochiListRow(
                                title = item.name,
                                subtitle = subtitleOf(item),
                                leading = { MochiLucideIcon("key") },
                                titleTrailing = titleTrailing,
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
        message = dialogItem?.let { describe(it, state.keyboxSecurity[it.favoriteKey]) },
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

private fun describeSecurityLevel(state: KeyboxSecurityState?): String = when (state) {
    KeyboxSecurityState.Loading -> tr("Checking")
    is KeyboxSecurityState.Resolved -> state.level?.label ?: tr("Unrecognized")
    null -> tr("Unknown")
}

@Composable
private fun KeyboxSecurityBadge(state: KeyboxSecurityState?) {
    val level = (state as? KeyboxSecurityState.Resolved)?.level
    val scheme = MochiTheme.colorScheme
    val container = when (level) {
        KeyboxSecurityLevel.TEE -> scheme.tertiaryContainer
        KeyboxSecurityLevel.STRONGBOX -> scheme.secondaryContainer
        null -> scheme.surfaceVariant
    }
    val content = when (level) {
        KeyboxSecurityLevel.TEE -> scheme.onTertiaryContainer
        KeyboxSecurityLevel.STRONGBOX -> scheme.onSecondaryContainer
        null -> scheme.onSurfaceVariant
    }
    StatusPill(
        text = when (state) {
            KeyboxSecurityState.Loading -> tr("Checking")
            is KeyboxSecurityState.Resolved -> level?.label ?: tr("Unrecognized")
            null -> tr("Unknown")
        },
        containerColor = container,
        contentColor = content,
        compact = true,
    )
}

private fun subtitleOf(item: KeyboxItem): String {
    val updated = item.updatedAt?.let { tr("{0} update(s)", formatDateTime(it)) } ?: tr("Update time unknown")
    val expires = item.expiresAt?.let { tr("Expires {0}", formatDate(it)) }
    return if (expires != null) "$updated${tr(",")}$expires" else updated
}

private fun describe(item: KeyboxItem, securityState: KeyboxSecurityState? = null): String {
    val greenText = when (item.green) {
        GreenRating.THREE_GREEN -> tr("Yes (source rating 3/3)")
        GreenRating.NOT_THREE -> tr("No ({0})", item.greenDetail ?: tr("Source rating below 3/3"))
        GreenRating.UNVERIFIED -> tr("Cannot determine ({0})", item.greenDetail ?: tr("Source gave no rating"))
    }
    return buildString {
        appendLine(tr("Source: {0}", item.sourceTitle))
        item.rkpBrand?.let { appendLine(tr("Device source: {0}", it.name)) }
        appendLine(tr("Status: {0}", item.statusLabel))
        if (item.sourceId == KeyboxRepository.EVOKER_ID) {
            appendLine(tr("Security level: {0}", describeSecurityLevel(securityState)))
        }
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
