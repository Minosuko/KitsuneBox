package com.minosuko.kitsunebox.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.minosuko.kitsunebox.core.Shell
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.InstalledModule
import com.minosuko.kitsunebox.core.RootInfo
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiButtonStyle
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
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.shape.MochiCapsule
import ui.feice.mochi.theme.MochiTheme

/**
 * Manage Module (level 1 tab): lists the installed modules (read from module.prop files under
 * /data/adb/modules as root), with an enable/disable switch and a remove action on each card.
 *
 * The layout mirrors KernelSU's module screen: a hero banner at the top (root manager + module
 * counts), then one large tonal card per module with the name/version/author, an expandable
 * description, a hairline divider and a compact action row (Open Web / remove).
 */
@Composable
fun ManageModuleScreen(
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onOpenWebUi: (String) -> Unit,
    onOpenActionLog: () -> Unit,
    showToast: (String) -> Unit,
) {
    val ui = state.manageModules
    val textStyles = MochiTheme.textStyles
    var pendingRemove by remember { mutableStateOf<InstalledModule?>(null) }
    // Local filter over the installed modules (name / id / version / author / description).
    var searchQuery by remember { mutableStateOf("") }
    val filteredModules = remember(ui.modules, searchQuery) {
        val needle = searchQuery.trim().lowercase()
        if (needle.isBlank()) ui.modules else ui.modules.filter { m ->
            m.name.contains(needle, true) || m.id.contains(needle, true) ||
                m.version?.contains(needle, true) == true ||
                m.author?.contains(needle, true) == true ||
                m.description?.contains(needle, true) == true
        }
    }

    LaunchedEffect(Unit) { viewModel.refreshInstalledModules() }

    // Install from zip: pick a module package, copy it into the app private dir, flash it and open
    // the live install log. Lives in the top bar so the list stays clean.
    val context = LocalContext.current
    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = java.io.File(context.cacheDir, "import-${System.currentTimeMillis()}.zip")
        val ok = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } != null
        }.getOrDefault(false)
        if (!ok) {
            showToast(tr("Cannot read the selected file"))
            return@rememberLauncherForActivityResult
        }
viewModel.installModuleZip(target.absolutePath) { onOpenActionLog() }
    }

    MochiLazyLargeTitleScaffold(
        title = tr("Manage Module"),
        subtitle = if (ui.loading) tr("Scanning installed modules…") else tr("{0} installed", ui.modules.size),
        navigationIcon = navigationIcon,
        actions = {
            MochiBarGroup(navId = "manage.actions") {
                MochiBarGroupItem(
                    onClick = { if (!state.installingModule) pickZip.launch("*/*") },
                    navId = "manage.actions",
                    contentKey = "zip",
                ) { MochiLucideIcon("archive", contentDescription = tr("Install from zip")) }
            }
        },
    ) {
        // Search bar: filter the installed modules without leaving the tab.
        item(key = "search") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MochiTextField(
                    searchQuery,
                    { searchQuery = it },
                    placeholder = tr("Search modules…"),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                MochiIconButton(
                    onClick = { searchQuery = "" },
                    style = MochiButtonStyle.Tonal,
                    size = 40.dp,
                    enabled = searchQuery.isNotEmpty(),
                ) { MochiLucideIcon("x", style = MochiIconStyle.Filled, contentDescription = tr("Search")) }
            }
        }

        if (ui.loading && ui.modules.isEmpty()) {
            item(key = "loading") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MochiProgressRing(progress = null, size = 22.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(tr("Scanning installed modules…"), style = textStyles.footnote)
                }
            }
        } else if (filteredModules.isEmpty()) {
            item(key = "empty") {
                MochiListRow(
                    title = if (searchQuery.isNotBlank()) tr("No modules found") else tr("No modules installed"),
                    subtitle = if (searchQuery.isNotBlank()) {
                        tr("Try a different keyword")
                    } else {
                        ui.error ?: tr("Install a module from the Modules Repo tab first")
                    },
                    leading = { MochiLucideIcon("box", style = MochiIconStyle.Filled) },
                )
            }
        } else {
            filteredModules.forEach { module ->
                item(key = module.id) {
                    ManagedModuleCard(
                        module = module,
                        onToggle = { viewModel.setModuleEnabled(module, it) },
                        onOpenWebUi = { onOpenWebUi(module.id) },
                        onAction = {
                            viewModel.runModuleAction(module)
                            onOpenActionLog()
                        },
                        onRemove = { pendingRemove = module },
                        onRestore = { viewModel.restoreModule(module) },
                    )
                }
            }
        }

        if (ui.error != null && ui.modules.isNotEmpty()) {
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

    if (pendingRemove != null) {
        val target = pendingRemove!!
        MochiDialog(
            visible = true,
            onDismissRequest = { pendingRemove = null },
            title = tr("Remove module"),
            message = tr("Mark \"{0}\" for removal? It will be removed after the next reboot; you can still restore it before then.", target.name),
            actions = persistentListOf(
                MochiDialogAction(
                    label = tr("Cancel"),
                    role = MochiDialogActionRole.Cancel,
                    onClick = { pendingRemove = null },
                ),
                MochiDialogAction(
                    label = tr("Remove"),
                    role = MochiDialogActionRole.Destructive,
                    onClick = {
                        viewModel.removeModule(target)
                        pendingRemove = null
                    },
                ),
            ),
        )
    }
}

/** The KernelSU-style hero banner: root manager name, total modules and enabled/disabled counts. */
@Composable
private fun ModuleManagerBanner(root: RootInfo?, total: Int, enabled: Int) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val content = scheme.onPrimaryContainer
    val shape = MochiTheme.shapes.extraLarge
    val brush = Brush.linearGradient(listOf(scheme.primaryContainer, scheme.tertiaryContainer))

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .clip(shape)
            .background(brush)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(MochiTheme.shapes.medium)
                    .background(content.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MochiLucideIcon("box", style = MochiIconStyle.Filled, tint = content, size = 28.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    root?.manager?.takeIf { it.isNotBlank() } ?: tr("Root manager"),
                    style = textStyles.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        root == null -> tr("Checking")
                        root.granted -> tr("{0} installed", total)
                        else -> tr("Root permission not granted")
                    },
                    style = textStyles.bodySmall,
                    color = content.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (total > 0) {
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BannerStat(tr("Enabled"), enabled, content)
                BannerStat(tr("Disabled"), total - enabled, content)
            }
        }
    }
}

/** A small translucent count pill used inside the banner. */
@Composable
private fun BannerStat(label: String, value: Int, color: Color) {
    val textStyles = MochiTheme.textStyles
    Row(
        Modifier
            .clip(MochiCapsule)
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            value.toString(),
            style = textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
            color = color,
        )
        Spacer(Modifier.width(6.dp))
        Text(label, style = textStyles.footnote, color = color.copy(alpha = 0.85f))
    }
}

/**
 * A single installed module card, laid out like KernelSU's installed-module item.
 *
 * - Only modules that ship a banner get a decorative header: the banner image sits at the top of the
 *   card and fades into the card's background colour towards the bottom (KernelSU style). The card is
 *   NOT made taller for it.
 * - Modules without a banner use a plain surface card (no gradient).
 * - Action row: Web / Action / restore on the LEFT, delete on the RIGHT, all round icon-only buttons.
 */
@Composable
private fun ManagedModuleCard(
    module: InstalledModule,
    onToggle: (Boolean) -> Unit,
    onOpenWebUi: () -> Unit,
    onAction: () -> Unit,
    onRemove: () -> Unit,
    onRestore: () -> Unit,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    val shape = MochiTheme.shapes.large
    var expanded by remember(module.id) { mutableStateOf(false) }

    val banner = rememberModuleBanner(module)

    // Only banner-bearing modules get the decorative top banner that fades into the card background.
    val hasBanner = banner != null

    Box(
        Modifier
            .fillMaxWidth()
            // Make the most of the width: minimal outer margin so cards fill the screen.
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(shape)
            // Same container alpha as the Modules Repo cards (glassListColors -> glassContainerColor),
            // so both tabs read as one material.
            .glassSurfaceBackground(shape, glassContainerColor()),
    ) {
        if (banner != null) {
            // Banner at the top, alpha-fading into the card toward the bottom: an offscreen layer
            // with a DstIn gradient erases the image's bottom edge, so with the glass/translucent
            // card the background shows through the fade instead of a solid colour patch.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(120.dp),
            ) {
                Image(
                    bitmap = banner,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithCache {
                            val fade = Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent)
                            onDrawWithContent {
                                drawContent()
                                drawRect(brush = fade, blendMode = BlendMode.DstIn)
                            }
                        },
                )
            }
        }

        Column(Modifier.fillMaxWidth()) {
            // Status pills at the top of the card.
            Row(
                Modifier.padding(start = 14.dp, top = if (hasBanner) 10.dp else 12.dp, end = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!module.enabled) {
                    StatusPill(tr("Disabled"), scheme.errorContainer, scheme.onErrorContainer, compact = true)
                }
                if (module.pendingRemove) {
                    StatusPill(tr("Pending reboot"), scheme.errorContainer, scheme.onErrorContainer, compact = true)
                }
                if (module.awaitingReboot) {
                    StatusPill(tr("Awaiting reboot"), scheme.primaryContainer, scheme.onPrimaryContainer, compact = true)
                }
            }

            // Header: name, version/author lines, and the enable switch.
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = if (hasBanner) 10.dp else 12.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        module.name,
                        style = textStyles.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val version = module.version?.takeIf { it.isNotBlank() }
                    val author = module.author?.takeIf { it.isNotBlank() }
                    if (version != null) {
                        Text(
                            tr("Version {0}", version),
                            style = textStyles.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (author != null) {
                        Text(
                            "${tr("Author")}: $author",
                            style = textStyles.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                MochiSwitch(checked = module.enabled, onCheckedChange = onToggle)
            }

            // Description, tap to expand/collapse (KernelSU behaviour).
            val description = module.description
            if (!description.isNullOrBlank()) {
                Text(
                    description,
                    style = textStyles.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(start = 16.dp, top = 10.dp, end = 16.dp),
                )
            }

            Spacer(Modifier.height(10.dp))

            // Hairline divider, then the compact icon-only action row. Web / Action / restore on the
            // LEFT, delete on the RIGHT.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(scheme.outlineVariant.copy(alpha = 0.5f)),
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left group: Web / Action (or restore when pending removal).
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.Start),
                ) {
                    if (!module.pendingRemove) {
                        if (module.hasWebUi) {
                            MochiIconButton(
                                onClick = onOpenWebUi,
                                style = MochiButtonStyle.Tonal,
                                size = 44.dp,
                            ) {
                                MochiLucideIcon("globe", style = MochiIconStyle.Filled)
                            }
                        }
                        if (module.hasAction) {
                            MochiIconButton(
                                onClick = onAction,
                                style = MochiButtonStyle.Tonal,
                                size = 44.dp,
                            ) {
                                MochiLucideIcon("zap", style = MochiIconStyle.Filled)
                            }
                        }
                    }
                }
                // Right: delete.
                MochiIconButton(
                    onClick = if (module.pendingRemove) onRestore else onRemove,
                    style = MochiButtonStyle.Tonal,
                    size = 44.dp,
                ) {
                    MochiLucideIcon(
                        if (module.pendingRemove) "rotate-cw" else "trash",
                        style = MochiIconStyle.Filled,
                        tint = if (module.pendingRemove) scheme.primary else scheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberModuleBanner(module: InstalledModule): ImageBitmap? {
    val path = module.bannerPath ?: return null
    val revision = module.bannerRevision ?: module.versionCode?.toString() ?: module.version.orEmpty()
    return key(path, revision) {
        val cacheKey = "$path\n$revision"
        val bitmap by produceState(remember { ModuleBanners.cached(cacheKey) }) {
            if (value == null) value = ModuleBanners.load(path, cacheKey)
        }
        remember(bitmap) { bitmap?.asImageBitmap() }
    }
}

/** Keeps a bounded, process-wide cache as module cards enter and leave the lazy list. */
private object ModuleBanners {
    private val decode = Mutex()
    private val bitmaps = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun cached(key: String): Bitmap? = bitmaps.get(key)

    suspend fun load(path: String, key: String): Bitmap? = withContext(Dispatchers.IO) {
        decode.withLock {
            cached(key)?.let { return@withLock it }
            val bytes = Shell.suReadBytes(path) ?: return@withLock null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withLock null
            var sample = 1
            while (bounds.outWidth / sample > 1920 || bounds.outHeight / sample > 1080) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.also { bitmaps.put(key, it) }
        }
    }
}
