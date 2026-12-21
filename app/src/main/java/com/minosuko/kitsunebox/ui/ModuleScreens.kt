package com.minosuko.kitsunebox.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.CatalogCategory
import com.minosuko.kitsunebox.core.CatalogModule
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

/**
 * Built-in repo (level 1): categories from the project's modules/index.json (the bundled / cached
 * catalog). Tapping a category opens it as a level-2 sub-screen ([BuiltInCategoryScreen]) instead of
 * filtering in place, so back returns to this list. Local zip installs live in the Manage Module
 * screen's top bar.
 */
@Composable
fun BuiltInRepoScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenCategory: (String) -> Unit,
    onOpenInstallLog: () -> Unit,
    showToast: (String) -> Unit,
) {
    LaunchedEffect(Unit) {
        viewModel.loadBuiltInIndex()
    }
    val bi = state.builtIn
    val glassColors = glassListColors()

    MochiLazyCompactTitleScaffold(
        title = tr("Built-in repo"),
        subtitle = tr("{0} modules · {1}", bi.index.modules.size, tr("Built-in repo")),
        navigationIcon = navigationIcon,
        actions = {
            MochiIconButton(
                onClick = { viewModel.refreshBuiltInIndex() },
                style = MochiButtonStyle.Tonal,
                size = 36.dp,
                enabled = !bi.loadingIndex,
            ) { MochiLucideIcon("rotate-cw", contentDescription = tr("Refresh index")) }
        },
    ) {

        // The built-in repo is the project's own modules/index.json; refreshing it only updates this repo, never the others.
        val grouped = bi.index.grouped()
        if (bi.index.modules.isEmpty()) {
            mochiListSection(colors = glassColors,
                key = "modules",
                header = tr("Modules ({0})", bi.index.modules.size),
                footer = when {
                    bi.loadingIndex -> tr("Updating the index online…")
                    else -> tr("The built-in index is empty")
                },
            ) {
                row(key = "empty") {
                    MochiListRow(
                        title = if (bi.loadingIndex) tr("Loading index…") else tr("No modules"),
                        subtitle = if (bi.loadingIndex) tr("Fetching the module list…") else tr("Tap refresh to reload the built-in repository"),
                    )
                }
            }
        } else {
            // Every category (and "All") opens a level-2 sub-screen; the module lists live there.
            mochiListSection(colors = glassColors, key = "categories", header = tr("Categories")) {
                row(key = "cat-all") {
                    MochiListRow(
                        title = tr("All"),
                        subtitle = tr("{0} modules", bi.index.modules.size),
                        leading = { MochiLucideIcon("layout-grid", contentDescription = null) },
                        onClick = { onOpenCategory("all") },
                    )
                }
                grouped.forEach { (category, modules) ->
                    row(key = "cat-row-${category.id}") {
                        MochiListRow(
                            title = tr(category.title),
                            subtitle = tr("{0} modules", modules.size),
                            leading = { MochiLucideIcon(categoryIcon(category.id), contentDescription = null) },
                            onClick = { onOpenCategory(category.id) },
                        )
                    }
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

/**
 * Built-in repo category (level 2): the modules of one category of the built-in index, or all of
 * them grouped when [categoryId] is "all". Opened from the Built-in repo's category list so back
 * returns there instead of filtering in place.
 */
@Composable
fun BuiltInCategoryScreen(
    categoryId: String,
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenInstallLog: () -> Unit,
    showToast: (String) -> Unit,
) {
    val bi = state.builtIn
    val catalog = state.catalog
    val glassColors = glassListColors()
    val grouped = bi.index.grouped()
    val categoryGroups = if (categoryId == "all") grouped else grouped.filter { it.first.id == categoryId }
    val title = if (categoryId == "all") tr("All") else tr(categoryGroups.firstOrNull()?.first?.title ?: "All")
    var query by rememberSaveable(categoryId) { mutableStateOf("") }
    val matches = if (query.isBlank()) emptyList() else {
        val allowedIds = categoryGroups.flatMap { it.second }.mapTo(hashSetOf()) { it.id }
        bi.index.search(query).filter { it.id in allowedIds }
    }
    val groups = when {
        query.isBlank() -> categoryGroups
        matches.isEmpty() -> emptyList()
        else -> listOf(CatalogCategory("results", title, 0) to matches)
    }

    MochiLazyCompactTitleScaffold(
        title = title,
        subtitle = tr("{0} modules", groups.sumOf { it.second.size }),
        navigationIcon = navigationIcon,
    ) {
        item(key = "search") {
            MochiTextField(
                query,
                { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                placeholder = tr("Search modules…"),
            )
        }
        if (groups.isEmpty()) {
            mochiListSection(colors = glassColors, key = "empty") {
                row(key = "empty-row") {
                    MochiListRow(
                        title = if (query.isBlank()) tr("No modules") else tr("No modules found"),
                        subtitle = if (query.isBlank()) tr("Tap refresh to reload the built-in repository") else tr("Try a different keyword"),
                    )
                }
            }
        } else {
            groups.forEach { (category, modules) ->
                mochiListSection(colors = glassColors,
                    key = "cat-${category.id}",
                    // Only label the section when several categories share the screen ("All").
                    header = when {
                        query.isNotBlank() -> tr("{0} results", modules.size)
                        categoryId == "all" -> tr("{0} ({1})", tr(category.title), modules.size)
                        else -> null
                    },
                ) {
                    modules.forEach { module ->
                        item(key = module.id) {
                            ModuleCardRow(
                                module = module,
                                release = bi.releases[module.repo],
                                progress = catalog.downloading[module.id],
                                file = catalog.files.firstOrNull { it.name.startsWith("${module.id}-") },
                                onDownload = { viewModel.downloadCatalogModule(module) },
                                onCancel = { viewModel.cancelCatalogDownload(module.id) },
                                onInstall = { file ->
viewModel.installModuleZip(file.path) { onOpenInstallLog() }
                                },
                                showCategory = false,
                            )
                        }
                    }
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

/** Online module search (mmrl.dev repository) with icons and skeleton loading while searching. */
@Composable
fun OnlineModuleSearchScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenInstallLog: () -> Unit,
    showToast: (String) -> Unit,
) {
    val ui = state.catalog
    val glassColors = glassListColors()
    var query by remember { mutableStateOf(ui.searchQuery) }

    // Debounced search: each keystroke waits briefly, then runs the online search from mmrl.dev.
    LaunchedEffect(query) {
        if (query.isBlank()) {
            viewModel.searchOnlineModules("")
            return@LaunchedEffect
        }
        delay(400)
        viewModel.searchOnlineModules(query)
    }

    MochiLazyCompactTitleScaffold(
        title = tr("Online Modules"),
        subtitle = tr("Search the mmrl.dev module repository"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors, key = "search") {
            row(key = "input") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    MochiTextField(
                        query,
                        { query = it },
                        placeholder = tr("Search modules…"),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        tr("Modules are fetched from the mmrl.dev repository. Icons follow each module's category."),
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (ui.searching) {
            // Skeleton rows shown while the online search is running.
            mochiListSection(colors = glassColors, key = "loading") {
                repeat(5) { index ->
                    row(key = "skeleton-$index") {
                        SkeletonSearchRow()
                    }
                }
            }
        } else if (ui.searchDone && query.isNotBlank()) {
            mochiListSection(colors = glassColors,
                key = "results",
                header = tr("{0} results", ui.searchResults.size),
            ) {
                if (ui.searchResults.isEmpty()) {
                    row(key = "empty") {
                        MochiListRow(
                            title = tr("No modules found"),
                            subtitle = tr("Try a different keyword"),
                            leading = { MochiLucideIcon("search") },
                        )
                    }
                }
                ui.searchResults.forEach { module ->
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
        } else {
            mochiListSection(colors = glassColors, key = "hint") {
                row(key = "hint") {
                    MochiListRow(
                        title = tr("Type a keyword to search"),
                        subtitle = tr("Search across the mmrl.dev repository for modules by name or description"),
                        leading = { MochiLucideIcon("search") },
                    )
                }
            }
        }
    }
}

/** Skeleton placeholder row shown while the online search is running. */
@Composable
fun SkeletonSearchRow() {
    val scheme = MochiTheme.colorScheme
    val bar = scheme.surfaceVariant
    val shape = RoundedCornerShape(6.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(bar, shape))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(0.6f).height(14.dp).background(bar, shape))
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.35f).height(12.dp).background(bar, shape))
        }
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(60.dp).height(32.dp).background(bar, RoundedCornerShape(16.dp)))
    }
}

/** Live install log (Magisk / KernelSU / APatch style): streams each command + output as it runs. */
@Composable
fun InstallLogScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onClose: () -> Unit,
) {
    val log = state.installLog
    val active = state.installLogActive
    val listState = rememberLazyListState()
    val glassColors = glassListColors()

    // Auto-scroll to the newest line as the log grows.
    LaunchedEffect(log.size) {
        if (log.isNotEmpty()) listState.animateScrollToItem(log.lastIndex)
    }

    MochiLazyCompactTitleScaffold(
        title = tr("Install log"),
        subtitle = if (active) tr("Installing…") else tr("{0} lines", log.size),
        navigationIcon = navigationIcon,
        listState = listState,
    ) {
        mochiListSection(colors = glassColors, key = "log") {
            if (log.isEmpty()) {
                row(key = "empty") {
                    MochiListRow(
                        title = tr("No install log yet"),
                        subtitle = tr("Install a module package to see the log here"),
                    )
                }
            } else {
                // Render the whole log as ONE contiguous text block. Rendering every line as its own
                // list row inserted padding/dividers between lines ("line between line"); a single
                // annotated string keeps the terminal-like, one-line-per-line look.
                row(key = "log-text") {
                    val errorColor = MochiTheme.colorScheme.error
                    val normalColor = MochiTheme.colorScheme.onSurfaceVariant
                    val text = buildAnnotatedString {
                        log.forEachIndexed { index, line ->
                            if (index > 0) append('\n')
                            withStyle(SpanStyle(color = if (line.error) errorColor else normalColor)) {
                                append(line.text)
                            }
                        }
                    }
                    BasicText(
                        text,
                        style = MochiTheme.textStyles.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        softWrap = true,
                    )
                }
            }
        }

        if (active) {
            item(key = "spinner") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) {
                    MochiActivityIndicator(size = 26.dp)
                }
            }
        } else {
            item(key = "done") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    MochiButton(
                        onClick = onClose,
                        style = MochiButtonStyle.Filled,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("Close")) }
                    Spacer(Modifier.height(8.dp))
                    // Copy the whole log to the clipboard (handy for bug reports).
                    val clipboard = LocalClipboard.current
                    val copyScope = rememberCoroutineScope()
                    val toastContext = LocalContext.current
                    var confirmReboot by remember { mutableStateOf(false) }
                    MochiButton(
                        onClick = {
                            val text = log.joinToString("\n") { it.text }
                            copyScope.launch {
                                clipboard.setClipEntry(ClipEntry(android.content.ClipData.newPlainText("log", text)))
                            }
                            android.widget.Toast.makeText(
                                toastContext,
                                tr("Log copied to clipboard"),
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        },
                        style = MochiButtonStyle.Tonal,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("Copy log")) }
                    Spacer(Modifier.height(8.dp))
                    MochiButton(
                        onClick = { confirmReboot = true },
                        style = MochiButtonStyle.Tonal,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("Reboot")) }
                    if (confirmReboot) {
                        MochiDialog(
                            visible = true,
                            onDismissRequest = { confirmReboot = false },
                            title = tr("Reboot device"),
                            message = tr("Reboot now to activate freshly installed modules?"),
                            actions = persistentListOf(
                                MochiDialogAction(
                                    label = tr("Cancel"),
                                    role = MochiDialogActionRole.Cancel,
                                    onClick = { confirmReboot = false },
                                ),
                                MochiDialogAction(
                                    label = tr("Reboot"),
                                    role = MochiDialogActionRole.Destructive,
                                    onClick = {
                                        confirmReboot = false
                                        viewModel.rebootDevice()
                                    },
                                ),
                            ),
                        )
                    }
                }
            }
        }
        item(key = "bottom-space") {
            Spacer(Modifier.height(ui.feice.mochi.navigation.LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}
