package com.minosuko.kitsunebox.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.CatalogUi
import com.minosuko.kitsunebox.DownloadProgress
import com.minosuko.kitsunebox.core.CatalogCategory
import com.minosuko.kitsunebox.core.CatalogDownload
import com.minosuko.kitsunebox.core.CatalogModule
import com.minosuko.kitsunebox.core.ModuleCatalogStore
import com.minosuko.kitsunebox.core.ModuleRelease
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.MochiProgressRing
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.mochiNavSource
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text
import coil3.compose.AsyncImage

/**
 * Modules Repo (level 1): the module tab hub. A search bar at the top filters the magiskmodule.com
 * directory (by name / id / description / category). Below it the module list is shown as cards with a
 * thumbnail, trimmed description and a download/install action; only the first batch is shown and more
 * load as you scroll. Tapping a card opens that module's detail sub-screen.
 */
@Composable
fun ModuleCatalogScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenModulesSettings: () -> Unit,
    onOpenBuiltInRepo: () -> Unit,
    onOpenOnlineSearch: () -> Unit,
    onOpenModule: (CatalogModule) -> Unit,
    onOpenInstallLog: () -> Unit,
    showToast: (String) -> Unit,
) {
    LaunchedEffect(Unit) { viewModel.loadCatalog() }
    val ui = state.catalog
    val scheme = MochiTheme.colorScheme
    var query by remember { mutableStateOf(ui.searchQuery) }
    // Pagination: start with the first page of 10, "Load more" / scrolling appends more.
    var visibleCount by remember { mutableIntStateOf(10) }
    val listState = rememberLazyListState()

    // Debounced online search: each keystroke waits briefly, then filters the merged index.
    LaunchedEffect(query) {
        if (query.isBlank()) {
            viewModel.searchOnlineModules("")
            return@LaunchedEffect
        }
        delay(400)
        viewModel.searchOnlineModules(query)
    }
    // Reset pagination only when the query changes. Keying this on the results list too made every
    // load-more append shrink the list back to 10 items, which bounced the view to the top.
    LaunchedEffect(query) { visibleCount = 10 }

    // Automatic "load more": when the user scrolls near the bottom of the list we reveal the next
    // page (or fetch the next server page during an online search) without needing to tap a button.
    // The trigger is armed once per scroll-to-bottom: parking at the bottom must NOT re-fire it
    // page after page (that read as an endless reload loop).
    val totalItems = if (query.isNotBlank()) ui.searchResults.size else ui.index.modules.size
    val searchPaging = query.isNotBlank() && ui.searchHasMore
    val canLoadMore = visibleCount < totalItems || searchPaging
    val nearBottom by derivedStateOf {
        val layout = listState.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
        last >= layout.totalItemsCount - 4 && layout.totalItemsCount > 0
    }
    var autoLoadArmed by remember { mutableStateOf(true) }
    LaunchedEffect(nearBottom) {
        if (!nearBottom) autoLoadArmed = true
    }
    LaunchedEffect(nearBottom, canLoadMore, ui.searching) {
        if (nearBottom && autoLoadArmed && canLoadMore && !ui.searching) {
            autoLoadArmed = false
            if (query.isNotBlank()) viewModel.searchMoreResults()
            else visibleCount += 10
        }
    }

    val glassColors = glassListColors()
    MochiLazyLargeTitleScaffold(
        title = tr("Modules Repo"),
        subtitle = when {
            ui.loadingIndex -> tr("Loading index…")
            ui.loadingReleases -> tr("Querying versions {0}/{1}", ui.releaseChecked, ui.releaseTotal)
            else -> tr("{0} modules · {1}", ui.index.modules.size, tr(ui.indexSource))
        },
        actions = {
            MochiBarGroup(navId = "repo.actions") {
                MochiBarGroupItem(
                    onClick = { viewModel.refreshCatalogIndex() },
                    navId = "repo.actions",
                    contentKey = "refresh",
                ) { MochiLucideIcon("rotate-cw", contentDescription = tr("Refresh index")) }
                MochiBarGroupItem(
                    onClick = onOpenBuiltInRepo,
                    navId = "repo.actions",
                    contentKey = "builtin",
                ) { MochiLucideIcon("box", contentDescription = tr("Built-in repo")) }
                MochiBarGroupItem(
                    onClick = onOpenModulesSettings,
                    navId = "repo.actions",
                    contentKey = "settings",
                ) { MochiLucideIcon("settings", contentDescription = tr("Modules settings")) }
            }
        },
        listState = listState,
    ) {
        // Search bar with a search icon on the right.
        item(key = "search") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MochiTextField(
                    query,
                    { query = it },
                    placeholder = tr("Search modules…"),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                MochiIconButton(
                    onClick = { viewModel.searchOnlineModules(query) },
                    style = MochiButtonStyle.Tonal,
                    size = 40.dp,
                ) { MochiLucideIcon("search", contentDescription = tr("Search")) }
            }
        }

        // Full-list "Searching" placeholder only while there are no results yet: toggling the whole
        // list on every load-more page collapsed it and threw the scroll back to the top.
        if (ui.searching && ui.searchResults.isEmpty()) {
            item(key = "loading") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MochiProgressRing(progress = null, size = 22.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(tr("Searching…"), style = MochiTheme.textStyles.footnote)
                    }
                }
            }
        } else {
            val shown = (if (query.isNotBlank()) ui.searchResults else ui.index.modules).take(visibleCount)
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                    ) {
                        MochiListRow(
                            title = tr("No modules found"),
                            subtitle = tr("Try a different keyword"),
                            leading = { MochiLucideIcon("search") },
                        )
                    }
                }
            } else {
                shown.forEach { module ->
                    item(key = "module-${module.id}") {
                        ModuleCardRow(
                            module = module,
                            release = ui.releases[module.repo],
                            progress = ui.downloading[module.id],
                            file = ui.files.firstOrNull { it.name.startsWith("${module.id}-") },
                            onDownload = { viewModel.downloadCatalogModule(module) },
                            onCancel = { viewModel.cancelCatalogDownload(module.id) },
                            onInstall = { file ->
viewModel.installModuleZip(file.path) { onOpenInstallLog() }
                            },
                            onClick = { onOpenModule(module) },
                            sourceKey = module.id,
                        )
                    }
                }
                // "Load more" when there are more pages to reveal. While searching, the server's next
                // page is fetched; otherwise the locally-cached index is revealed in bigger chunks.
                val total = if (query.isNotBlank()) ui.searchResults.size else ui.index.modules.size
                val searchPaging = query.isNotBlank() && ui.searchHasMore
                if (visibleCount < total || searchPaging) {
                    item(key = "load-more") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                        ) {
                            if (ui.searching) {
                                // Keep the list in place while the next page loads (no collapse).
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    MochiProgressRing(progress = null, size = 20.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(tr("Searching…"), style = MochiTheme.textStyles.footnote)
                                }
                            } else {
                                MochiButton(
                                    onClick = {
                                        if (query.isNotBlank()) viewModel.searchMoreResults()
                                        else visibleCount += 10
                                    },
                                    style = MochiButtonStyle.Tonal,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(tr("Load more")) }
                            }
                        }
                    }
                }
            }
        }

        if (ui.loadingReleases) {
            item(key = "release-progress") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MochiProgressRing(
                            progress = if (ui.releaseTotal > 0) {
                                ui.releaseChecked.toFloat() / ui.releaseTotal.toFloat()
                            } else null,
                            size = 24.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            tr("Query versions {0}/{1}", ui.releaseChecked, ui.releaseTotal),
                            style = MochiTheme.textStyles.footnote,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    if (ui.releaseTotal > 0) {
                        Spacer(Modifier.height(8.dp))
                        KitsuneProgressBar(
                            ui.releaseChecked.toFloat() / ui.releaseTotal.toFloat(),
                        )
                    }
                }
            }
        }

        if (ui.error != null) {
            item(key = "error") {
                MochiListRow(
                    title = tr("Note"),
                    subtitle = ui.error,
                    destructive = true,
                    leading = { MochiLucideIcon("circle-exclamation-point") },
                )
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

/** Module download (level 2): module list under a category, compact rows with the download button on the far right. */
@Composable
fun ModuleCategoryScreen(
    category: CatalogCategory,
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenInstallLog: () -> Unit,
    showToast: (String) -> Unit,
) {
    val ui = state.catalog
    val modules = ui.index.grouped().firstOrNull { it.first.id == category.id }?.second.orEmpty()

    val glassColors = glassListColors()
    MochiLazyCompactTitleScaffold(
        title = tr(category.title),
        subtitle = when {
            ui.loadingReleases -> tr("Querying versions {0}/{1}", ui.releaseChecked, ui.releaseTotal)
            else -> tr("{0} modules", modules.size)
        },
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors, key = "modules") {
            modules.forEach { module ->
                item(key = module.id) {
                    ModuleCardRow(
                        module = module,
                        release = ui.releases[module.repo],
                        progress = ui.downloading[module.id],
                        file = ui.files.firstOrNull { it.name.startsWith("${module.id}-") },
                        onDownload = { viewModel.downloadCatalogModule(module) },
                        onCancel = { viewModel.cancelCatalogDownload(module.id) },
                        onInstall = { file ->
viewModel.installModuleZip(file.path) { onOpenInstallLog() }
                        },
                    )
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

/** Compact row for a single module: name + version at the left, download/open/cancel button at the far right. */
@Composable
fun CatalogModuleRow(
    module: CatalogModule,
    release: ModuleRelease?,
    progress: DownloadProgress?,
    file: CatalogDownload?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: (CatalogDownload) -> Unit,
    leading: (@Composable () -> Unit)? = null,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    // MMRL modules use the version and size built into the index directly; old-format modules consult the GitHub Release query result.
    val version = release?.tag?.takeIf { it.isNotBlank() } ?: module.version
    val size = release?.asset?.size?.takeIf { it > 0 } ?: module.size.takeIf { it > 0 }
    val canDownload = release?.ok == true || module.zipUrl != null

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) {
                Box(Modifier.size(40.dp).padding(end = 10.dp), contentAlignment = Alignment.Center) { leading() }
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(module.name, style = textStyles.bodyMedium)
                    if (module.note != null) {
                        Spacer(Modifier.width(6.dp))
                        StatusPill(
                            text = tr("Plugin"),
                            containerColor = scheme.tertiaryContainer,
                            contentColor = scheme.onTertiaryContainer,
                            compact = true,
                        )
                    }
                }
                Text(
                    buildString {
                        if (module.repo.isNotBlank()) append(module.repo)
                        if (version != null) append("· $version")
                        size?.let { append("· ${formatBytes(it)}") }
                    },
                    style = textStyles.footnote,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
                if (release?.error != null && progress == null && file == null) {
                    Text(
                        release.error,
                        style = textStyles.footnote,
                        color = scheme.error,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            when {
                progress != null -> MochiButton(onClick = onCancel, style = MochiButtonStyle.Tonal) {
                    Text(tr("Cancel"))
                }
                file != null -> MochiButton(
                    onClick = { onInstall(file) },
                    style = MochiButtonStyle.Filled,
                ) { Text(tr("Install")) }
                else -> MochiButton(
                    onClick = onDownload,
                    style = MochiButtonStyle.Filled,
                    enabled = canDownload,
                ) { Text(if (canDownload) tr("Download") else "—") }
            }
        }

        if (progress != null) {
            DownloadBlock(progress)
        }
    }
}

@Composable
private fun DownloadBlock(progress: DownloadProgress) {
    val animated by animateFloatAsState(
        targetValue = progress.fraction.coerceIn(0f, 1f),
        animationSpec = tween(180),
        label = "catalog-download",
    )
    Column(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MochiProgressRing(
                progress = if (progress.total > 0) animated else null,
                size = 22.dp,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                if (progress.total > 0) {
                    "${formatBytes(progress.read)} / ${formatBytes(progress.total)} · ${(animated * 100).toInt()}%"
                } else {
                    tr("{0} downloaded", formatBytes(progress.read))
                },
                style = MochiTheme.textStyles.footnote,
                color = MochiTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        if (progress.total > 0) {
            Spacer(Modifier.height(6.dp))
            KitsuneProgressBar(animated)
        }
    }
}

/**
 * Card-style display for a single module. Puts the module in a rounded, glass-tinted card
 * with a leading category icon, name/version, an optional description and a full-width action.
 */
@Composable
fun ModuleCardRow(
    module: CatalogModule,
    release: ModuleRelease?,
    progress: DownloadProgress?,
    file: CatalogDownload?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: (CatalogDownload) -> Unit,
    onClick: () -> Unit = {},
    /** False when the host already shows the category (e.g. built-in repo grouped sections). */
    showCategory: Boolean = true,
    /** Shared-element source key: the card morphs into the pushed detail screen (like Home cards). */
    sourceKey: String? = null,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val version = release?.tag?.takeIf { it.isNotBlank() } ?: module.version
    val size = release?.asset?.size?.takeIf { it > 0 } ?: module.size.takeIf { it > 0 }
    val canDownload = release?.ok == true || module.zipUrl != null
    val shape = MochiTheme.shapes.large
    val background = glassContainerColor()

    Column(
        Modifier
            .fillMaxWidth()
            // Make the most of the width: minimal outer margin so the card fills the screen, with
            // generous inner padding so its content can grow taller.
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .then(if (sourceKey != null) Modifier.mochiNavSource(sourceKey, 24.dp, background) else Modifier)
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth(), shape = shape) {
            // GlassCard's content is a BoxScope: stack the card body vertically inside a Column.
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                // Title row: module thumbnail, then name + meta on the left, status pill on the right.
                Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Leading thumbnail (with a category-icon fallback) when the repo provides one.
            Box(
                Modifier
                    .size(64.dp)
                    .clip(MochiTheme.shapes.medium)
                    .background(scheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (module.thumbnail != null) {
                    AsyncImage(
                        model = module.thumbnail,
                        contentDescription = module.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    MochiLucideIcon(
                        if (module.category.isNotBlank()) "box" else "layout-grid",
                        style = MochiIconStyle.Filled,
                        size = 32.dp,
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    module.name,
                    style = textStyles.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    buildString {
                        if (showCategory && module.category.isNotBlank()) append(module.category)
                        if (version != null) {
                            if (isNotEmpty()) append("·")
                            append("v").append(version)
                        }
                        size?.let { append("· ${formatBytes(it)}") }
                    },
                    style = textStyles.footnote,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (module.note != null) {
                Spacer(Modifier.width(8.dp))
                StatusPill(
                    text = tr("Plugin"),
                    containerColor = scheme.tertiaryContainer,
                    contentColor = scheme.onTertiaryContainer,
                    compact = true,
                )
            } else if (showCategory && module.category.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                StatusPill(
                    text = module.category,
                    containerColor = scheme.secondaryContainer,
                    contentColor = scheme.onSecondaryContainer,
                    compact = true,
                )
            }
        }

        if (module.description != null) {
            Text(
                trimModuleDescription(module.description),
                style = textStyles.bodyMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 3,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        if (release?.error != null && progress == null && file == null) {
            Text(
                release.error,
                style = textStyles.footnote,
                color = scheme.error,
                maxLines = 1,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        // Hairline divider, as KernelSU separates the card body from its action row.
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(scheme.outlineVariant.copy(alpha = 0.5f)),
        )
        Spacer(Modifier.height(12.dp))

        // Action row (KernelSU-style compact tonal buttons) — one primary action per card. Download
        // and install are deliberately different icons: download = fetch the zip, flash = install the
        // already-downloaded package.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                progress != null -> MochiIconButton(onClick = onCancel, style = MochiButtonStyle.Tonal, size = 44.dp) {
                    MochiLucideIcon("x", style = MochiIconStyle.Filled, contentDescription = tr("Cancel"))
                }
                file != null -> MochiIconButton(onClick = { onInstall(file) }, style = MochiButtonStyle.Filled, size = 44.dp) {
                    MochiLucideIcon("zap", style = MochiIconStyle.Filled, contentDescription = tr("Install"))
                }
                else -> MochiIconButton(onClick = onDownload, style = MochiButtonStyle.Filled, enabled = canDownload, size = 44.dp) {
                    MochiLucideIcon("download", style = MochiIconStyle.Filled, contentDescription = tr("Download"))
                }
            }
        }
        if (progress != null) {
            DownloadBlock(progress)
        }
            }
        }
    }
}

/** Trims a module description to a short teaser for the compact cards, without Markdown markers. */
private fun trimModuleDescription(text: String): String {
    val cleaned = stripMarkdown(text).replace(Regex("\\s+"), " ").trim()
    return if (cleaned.length <= 160) cleaned else cleaned.take(157).trimEnd() + "…"
}

/**
 * Module detail (level 2): a single module's full card opened from the Modules Repo list. Shows the
 * thumbnail, name, version, category and the full description, plus the download / install action and
 * an optional "open WebUI" button.
 */
@Composable
fun ModuleDetailScreen(
    module: CatalogModule,
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenInstallLog: () -> Unit,
    onOpenWebUi: (CatalogModule) -> Unit,
    showToast: (String) -> Unit,
) {
    val ui = state.catalog
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val release = ui.releases[module.repo]
    val progress = ui.downloading[module.id]
    val file = ui.files.firstOrNull { it.name.startsWith("${module.id}-") }
    val version = release?.tag?.takeIf { it.isNotBlank() } ?: module.version
    val size = release?.asset?.size?.takeIf { it > 0 } ?: module.size.takeIf { it > 0 }
    val canDownload = release?.ok == true || module.zipUrl != null

    MochiLazyCompactTitleScaffold(
        title = module.name,
        subtitle = buildString {
            if (module.category.isNotBlank()) append(module.category)
            if (version != null) append("· $version")
            size?.let { append("· ${formatBytes(it)}") }
        },
        navigationIcon = navigationIcon,
    ) {
        // Header card with the thumbnail.
        item(key = "header") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp)
                    .background(glassContainerColor(), MochiTheme.shapes.large)
                    .padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(72.dp)
                            .background(scheme.primaryContainer, MochiTheme.shapes.medium)
                            .clip(MochiTheme.shapes.medium),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (module.thumbnail != null) {
                            AsyncImage(
                                model = module.thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(72.dp),
                            )
                        } else {
                            MochiLucideIcon(
                                categoryIcon(module.category),
                                style = MochiIconStyle.Filled,
                                tint = scheme.onPrimaryContainer,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(module.name, style = textStyles.titleMedium)
                        if (module.repo.isNotBlank()) {
                            Text(
                                module.repo,
                                style = textStyles.footnote,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        // Download / install / cancel action.
        item(key = "action") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
            ) {
                when {
                    progress != null -> MochiButton(
                        onClick = { viewModel.cancelCatalogDownload(module.id) },
                        style = MochiButtonStyle.Tonal,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("Cancel")) }
                    file != null -> MochiButton(
                        onClick = {
viewModel.installModuleZip(file.path) { onOpenInstallLog() }
                        },
                        style = MochiButtonStyle.Filled,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("Install")) }
                    else -> MochiButton(
                        onClick = { viewModel.downloadCatalogModule(module) },
                        style = MochiButtonStyle.Filled,
                        enabled = canDownload,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (canDownload) tr("Download") else tr("Unavailable")) }
                }
                if (progress != null) {
                    DownloadBlock(progress)
                }
            }
        }

        // Full description.
        if (module.description != null) {
            item(key = "description") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 6.dp),
                ) {
                    Text(tr("Description"), style = textStyles.footnote, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    // Module descriptions are Markdown; render them (headings, lists, code, links).
                    MarkdownText(module.description, style = textStyles.bodySmall)
                }
            }
        }

        // Details.
        item(key = "details") {
            MochiListCard(colors = glassListColors()) {
                MochiListRow(
                    title = tr("Module ID"),
                    subtitle = module.id,
                    leading = { MochiLucideIcon("barcode") },
                )
                MochiListRow(
                    title = tr("Category"),
                    subtitle = if (module.category.isNotBlank()) module.category else tr("Uncategorized"),
                    leading = { MochiLucideIcon("folder") },
                )
                if (version != null) {
                    MochiListRow(
                        title = tr("Version"),
                        subtitle = version,
                        leading = { MochiLucideIcon("git-compare") },
                    )
                }
                if (size != null && size > 0) {
                    MochiListRow(
                        title = tr("Size"),
                        subtitle = formatBytes(size),
                        leading = { MochiLucideIcon("box") },
                    )
                }
            }
        }

        // WebUI entry (when a module ships one; wiring added by the caller).
        item(key = "webui") {
            MochiListRow(
                title = tr("Open Web"),
                subtitle = tr("Launch this module's built-in web interface"),
                leading = { MochiLucideIcon("globe") },
                chevron = true,
                onClick = { onOpenWebUi(module) },
            )
        }

        if (release?.error != null && progress == null && file == null) {
            item(key = "error") {
                MochiListRow(
                    title = tr("Note"),
                    subtitle = release.error,
                    destructive = true,
                    leading = { MochiLucideIcon("circle-exclamation-point") },
                )
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

/** Download management: lists the packages in the app private directory, can open / delete / clear all. */
@Composable
fun ModuleDownloadsScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenInstallLog: () -> Unit,
    showToast: (String) -> Unit,
) {
    val glassColors = glassListColors()
    LaunchedEffect(Unit) { viewModel.refreshCatalogFiles() }
    val ui: CatalogUi = state.catalog
    val scheme = MochiTheme.colorScheme

    var pendingDelete by remember { mutableStateOf<CatalogDownload?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    MochiLazyCompactTitleScaffold(
        title = tr("Downloads"),
        subtitle = tr("{0} files · {1}", ui.files.size, formatBytes(ui.files.sumOf { it.size })),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors, 
            key = "files",
            header = tr("Downloaded"),
            footer = tr("Files are stored in the app's private directory and are deleted when the app is uninstalled. \"Install\" flashes the module zip to /data/adb/modules and needs Root permission."),
        ) {
            if (ui.files.isEmpty()) {
                row(key = "empty") {
                    MochiListRow(
                        title = tr("No downloaded files yet"),
                        subtitle = tr("Go to \"Module Downloads\" and pick a module to try"),
                    )
                }
            }
            ui.files.forEach { file ->
                row(key = file.path) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                    ) {
                        Text(file.name, style = MochiTheme.textStyles.bodyMedium)
                        Text(
                            "${formatBytes(file.size)} · ${formatDateTime(file.modifiedAt)}",
                            style = MochiTheme.textStyles.footnote,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Text(
                            if (file.sha256 != null) {
                                "SHA-256 ${file.sha256.take(16)}…"
                            } else {
                                tr("SHA-256 unknown (downloaded by an older build)")
                            },
                            style = MochiTheme.textStyles.footnote,
                            color = scheme.outline,
                        )
                        Row(
                            Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MochiButton(
                                onClick = {
viewModel.installModuleZip(file.path) { onOpenInstallLog() }
                                },
                                style = MochiButtonStyle.Filled,
                            ) { Text(tr("Install")) }
                            MochiButton(
                                onClick = { pendingDelete = file },
                                style = MochiButtonStyle.Tonal,
                            ) { Text(tr("Delete")) }
                        }
                    }
                }
            }
        }

        if (ui.files.isNotEmpty()) {
            item(key = "clear") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    MochiButton(
                        onClick = { confirmClear = true },
                        style = MochiButtonStyle.Tonal,
                    ) { Text(tr("Clear all downloads")) }
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }

    MochiDialog(
        visible = pendingDelete != null,
        onDismissRequest = { pendingDelete = null },
        title = tr("Delete this file?"),
        message = pendingDelete?.let { tr("{0}\n{1}\n\nYou'll need to download it again after deletion.", it.name, formatBytes(it.size)) },
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Delete"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    val file = pendingDelete
                    pendingDelete = null
                    if (file != null) viewModel.deleteCatalogFile(file)
                },
            ),
        ),
    )

    MochiDialog(
        visible = confirmClear,
        onDismissRequest = { confirmClear = false },
        title = tr("Clear all downloads?"),
        message = tr("{0} files totaling {1} will be deleted. You'll need to download them again after deletion.", ui.files.size, formatBytes(ui.files.sumOf { it.size })),
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Empty"),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    confirmClear = false
                    viewModel.clearCatalogFiles()
                },
            ),
        ),
    )
}

/** Modules settings (level 1): hub for module preferences — Downloads and Index source live here. */
@Composable
fun ModulesSettingsScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenIndexSource: () -> Unit,
) {
    val ui = state.catalog
    val glassColors = glassListColors()

    MochiLazyCompactTitleScaffold(
        title = tr("Modules settings"),
        subtitle = tr("Downloads, index source and storage"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(
            colors = glassColors,
            key = "settings",
            header = tr("Settings"),
        ) {
            row(key = "downloads") {
                MochiListRow(
                    title = tr("Downloads"),
                    subtitle = tr("Manage downloaded module packages"),
                    leading = { MochiLucideIcon("folder-open") },
                    chevron = true,
                    onClick = onOpenDownloads,
                )
            }
            row(key = "index-source") {
                MochiListRow(
                    title = tr("Index source"),
                    subtitle = when {
                        ui.loadingIndex -> tr("Updating the index online…")
                        ui.indexAt > 0 -> tr("Updated {0}", formatDateTime(ui.indexAt))
                        else -> tr("Bundled copy; not yet updated online")
                    },
                    value = tr(ui.indexSource),
                    leading = { MochiLucideIcon("server") },
                    chevron = true,
                    onClick = onOpenIndexSource,
                )
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

/** Index source management (level 1): pick which online index sources are enabled and refresh the index. */
@Composable
fun IndexSourceScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
) {
    val ui = state.catalog
    val glassColors = glassListColors()
    val enabledCount = ModuleCatalogStore.INDEX_SOURCES.count { viewModel.isCatalogSourceEnabled(it.id) }

    MochiLazyCompactTitleScaffold(
        title = tr("Index source"),
        subtitle = tr("{0} of {1} sources enabled", enabledCount, ModuleCatalogStore.INDEX_SOURCES.size),
        navigationIcon = navigationIcon,
        actions = {
            MochiIconButton(
                onClick = { viewModel.refreshCatalogIndex() },
                style = MochiButtonStyle.Tonal,
                size = 36.dp,
            ) { MochiLucideIcon("rotate-cw", contentDescription = tr("Refresh index")) }
        },
    ) {
        // List of selectable online sources, each with an on/off switch.
        mochiListSection(
            colors = glassColors,
            key = "sources",
            header = tr("Index source"),
            footer = tr("The index comes from modules/index.json in the project repository; offline, the copy bundled in the app is used. Version numbers are queried from GitHub Releases and cached for 6 hours."),
        ) {
            ModuleCatalogStore.INDEX_SOURCES.forEach { source ->
                row(key = source.id) {
                    MochiListRow(
                        title = source.name,
                        subtitle = source.url,
                        checked = viewModel.isCatalogSourceEnabled(source.id),
                        trailing = {
                            MochiSwitch(
                                checked = viewModel.isCatalogSourceEnabled(source.id),
                                onCheckedChange = { viewModel.setCatalogSourceEnabled(source.id, it) },
                            )
                        },
                    )
                }
            }
        }

        // Built-in bundled copy is always available as the offline fallback.
        mochiListSection(
            colors = glassColors,
            key = "builtin",
            header = tr("Built-in repo"),
            footer = tr("The bundled copy is used automatically when the online index cannot be reached."),
        ) {
            row(key = "info") {
                MochiListRow(
                    title = tr("Always available offline"),
                    subtitle = when {
                        ui.loadingIndex -> tr("Updating the index online…")
                        ui.indexAt > 0 -> tr("Updated {0}", formatDateTime(ui.indexAt))
                        else -> tr("Bundled copy; not yet updated online")
                    },
                    leading = { MochiLucideIcon("box") },
                )
            }
        }

        item(key = "refresh") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                MochiButton(
                    onClick = { viewModel.refreshCatalogIndex() },
                    style = MochiButtonStyle.Filled,
                    enabled = !ui.loadingIndex,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (ui.loadingIndex) tr("Updating the index online…") else tr("Refresh index"))
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

fun categoryIcon(id: String): String {
    // MMRL repos have free-text (English) categories, matched by lowercase name; unrecognized categories fall back to apps.
    val key = id.trim().lowercase()
    return when (key) {
        "root", "magisk", "kernelsu", "apatch" -> "key"
        "zygisk" -> "git-branch"
        "lsposed" -> "box"
        "hide" -> "lock"
        "meta", "mount" -> "layers"
        "tee" -> "shield-check"
        "ad", "adblocking and hosts files" -> "ban"
        "boot", "boot animation" -> "zap"
        "system", "management" -> "folder-open"
        else -> "layout-grid"
    }
}
