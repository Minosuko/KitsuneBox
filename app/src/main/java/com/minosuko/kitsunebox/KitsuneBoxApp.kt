package com.minosuko.kitsunebox

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.ui.AboutScreen
import com.minosuko.kitsunebox.ui.BackupScreen
import com.minosuko.kitsunebox.ui.DexoptScreen
import com.minosuko.kitsunebox.ui.DiagnosticsScreen
import com.minosuko.kitsunebox.ui.EnvironmentScreen
import com.minosuko.kitsunebox.ui.HomeScreen
import com.minosuko.kitsunebox.ui.InstallPreviewScreen
import com.minosuko.kitsunebox.ui.AttestationScreen
import com.minosuko.kitsunebox.ui.KeysScreen
import com.minosuko.kitsunebox.ui.ModuleScreen
import com.minosuko.kitsunebox.ui.ModuleCatalogScreen
import com.minosuko.kitsunebox.ui.ModuleCategoryScreen
import com.minosuko.kitsunebox.ui.ModuleDetailScreen
import com.minosuko.kitsunebox.ui.ManageModuleScreen
import com.minosuko.kitsunebox.ui.WebUiActivity
import com.minosuko.kitsunebox.ui.ModuleDownloadsScreen
import com.minosuko.kitsunebox.ui.IndexSourceScreen
import com.minosuko.kitsunebox.ui.ModulesSettingsScreen
import com.minosuko.kitsunebox.ui.BuiltInRepoScreen
import com.minosuko.kitsunebox.ui.BuiltInCategoryScreen
import com.minosuko.kitsunebox.ui.OnlineModuleSearchScreen
import com.minosuko.kitsunebox.ui.InstallLogScreen
import com.minosuko.kitsunebox.ui.ModuleUpdateScreen
import com.minosuko.kitsunebox.ui.SettingsScreen
import com.minosuko.kitsunebox.ui.TargetScreen
import com.minosuko.kitsunebox.ui.LanguageScreen
import com.minosuko.kitsunebox.ui.KitsuneTheme
import com.minosuko.kitsunebox.ui.glassBackgroundBrush
import com.minosuko.kitsunebox.core.InstalledModule
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiTabBar
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.MochiProgressRing
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.rememberMochiToastState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import ui.feice.mochi.effect.glass.rememberMochiBackdrop
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import ui.feice.mochi.effect.glass.mochiBackdropSource
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiNavDefaults
import ui.feice.mochi.navigation.MochiNavHost
import ui.feice.mochi.navigation.MochiNavigator
import ui.feice.mochi.navigation.rememberMochiNavigator
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme

/** Duration of the bottom nav bar slide in/out when a module WebUI opens or closes. */
private const val NAV_BAR_SLIDE_MS = 240

private const val RouteHome = "home"
private const val RouteEnvironment = "environment"
private const val RouteModule = "module"
private const val RouteTarget = "target"
private const val RouteDiagnostics = "diagnostics"
private const val RouteAbout = "about"
private const val RouteSettings = "settings"
private const val RouteBackup = "backup"
private const val RouteAttestation = "attestation"
private const val RouteModuleUpdates = "module-updates"
private const val RouteModuleCatalog = "module-catalog"
private const val RouteModuleCategory = "module-category"
private const val RouteModuleDetail = "module-detail"
private const val RouteModuleDownloads = "module-downloads"
private const val RouteDexopt = "dexopt"
private const val RouteKeys = "keys"
private const val RoutePreview = "preview"
private const val RouteLanguage = "language"
private const val RouteBuiltInRepo = "built-in-repo"
private const val RouteOnlineSearch = "online-search"
private const val RouteInstallLog = "install-log"
private const val RouteIndexSource = "index-source"
private const val RouteModulesSettings = "modules-settings"
private const val RouteWebUi = "webui"
private const val RouteManageModule = "manage-module"
private const val RouteBuiltInCategory = "built-in-category"

// Source key for the open transition (mochiNavSource); must match the marker on the HomeScreen card.
private const val SourceEnvironment = "home/environment"
private const val SourceModule = "home/module"
private const val SourceDiagnostics = "home/diagnostics"
private const val SourceAttestation = "home/attestation"
private const val SourceModuleUpdates = "home/module-updates"
private const val SourceDexopt = "home/dexopt"

@Composable
fun KitsuneBoxApp(viewModel: AppViewModel) {
    val settings by viewModel.settings.collectAsState()

    KitsuneTheme(settings) { backdrop ->
        val toast = rememberMochiToastState()
        val context = LocalContext.current
        val state by viewModel.state.collectAsState()

        LaunchedEffect(Unit) {
            // Wait until the first frame is drawn before starting the Root probe / module scan; show the UI first, then do the work.
            withFrameNanos { }
            delay(120)
            viewModel.start()
        }
        // Screen capture guard: with FLAG_SECURE the app cannot be screenshotted / recorded and
        // shows a blank thumbnail in the recents list, so keybox content cannot leak that way.
        LaunchedEffect(settings.secureScreen) {
            val activity = context as? android.app.Activity
            activity?.window?.let { window ->
                if (settings.secureScreen) {
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
        LaunchedEffect(state.message) {
            val message = state.message
            if (message != null) {
                toast.show(message)
                viewModel.consumeMessage()
            }
        }

        // Deliberately not listening to ON_RESUME: per the requirements, switching to background and back does not re-check Root / key,
        // only a cold start (viewModel.start()) or a manual refresh triggers the check.

        val showToast: (String) -> Unit = { message -> toast.show(message) }
        val openBrowser: (String) -> Unit = { url ->
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }

        val selectedTab = rememberSaveable { mutableIntStateOf(2) }
        val tabStateHolder = rememberSaveableStateHolder()
        // True while a module WebUI is open on one of the module tabs; the bottom nav bar is
        // hidden then so the web page gets the full screen. Reset when the tab host closes it.
        var webUiOpen by remember { mutableStateOf(false) }
        val onWebUiOpenChanged: (Boolean) -> Unit = { open ->
            if (webUiOpen != open) webUiOpen = open
        }
        // Material (solid / liquid glass) comes from KitsuneTheme; the glass branch renders
        // blur + refraction + highlight. The bar floats 14dp above the bottom edge.
        // Realigned nav: left = Keybox, Online Module (Modules Repo); center = Home (rounded
        // circle, index 2); right = Manage Module, Settings.
        val tabItems = persistentListOf(
            MochiTabItem(
                label = tr("Keybox"),
                selectedIcon = { tint -> MochiIonicon("key", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiIonicon("key", tint = tint) },
            ),
            MochiTabItem(
                label = tr("Modules Repo"),
                selectedIcon = { tint -> MochiIonicon("archive", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiIonicon("archive", tint = tint) },
            ),
            MochiTabItem(
                label = tr("Home"),
                selectedIcon = { tint -> MochiIonicon("home", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiIonicon("home", tint = tint) },
            ),
            MochiTabItem(
                label = tr("Manage Module"),
                selectedIcon = { tint -> MochiIonicon("cube", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiIonicon("cube", tint = tint) },
            ),
            MochiTabItem(
                label = tr("Settings"),
                selectedIcon = { tint -> MochiIonicon("settings", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiIonicon("settings", tint = tint) },
            ),
        )

        ProvideMochiOverscroll {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (!settings.customBackground) Modifier.background(MochiDefaults.groupedBackground())
                        else Modifier,
                    ),
            ) {
                // The nav bar floats 14dp above the bottom edge; page content keeps clear
                // of the bar height + raise + the navigation-bar inset.
                val bottomInset = WindowInsets.navigationBars
                    .asPaddingValues()
                    .calculateBottomPadding()
                // The reserved space shrinks/expands in step with the bar's own slide, so page
                // content does not jump the moment a WebUI opens or closes.
                val navBarInset by animateDpAsState(
                    targetValue = bottomInset + (if (webUiOpen) 14.dp else 62.dp + 14.dp),
                    animationSpec = tween(durationMillis = NAV_BAR_SLIDE_MS),
                    label = "bottomBarInset",
                )
                CompositionLocalProvider(
                    LocalMochiBottomBarInset provides navBarInset,
                ) {
                    // While the custom background is active the screens' own scaffold backgrounds
                    // go transparent: MochiDefaults.groupedBackground() returns Color.Transparent
                    // while LocalMochiSheetGlass is on (internal to mochi - resolved once below);
                    // without it the scaffold paints an opaque color over the image. The local is
                    // resolved unconditionally so toggling the background takes effect instantly
                    // (a keyless remember kept it stale until the next process restart).
                    val sheetGlass = remember { sheetGlassLocal() }
                    CompositionLocalProvider(
                        *buildList {
                            if (settings.customBackground && sheetGlass != null) add(sheetGlass provides true)
                        }.toTypedArray(),
                    ) {
                        // Page content doubles as the liquid-glass backdrop source (no-op when
                        // glass is off). Only content changes re-record; bar animation never does.
                        Box(Modifier.fillMaxSize().mochiBackdropSource(backdrop)) {
                            // The background is a single layer directly behind the crossfade: with
                            // the sheet-glass override the screens stay transparent, so one copy
                            // shows through on every tab (per-slot copies broke tab switching).
                            if (settings.customBackground) {
                                CustomBackground(
                                    path = settings.backgroundPath,
                                    gradient = settings.backgroundGradient,
                                )
                                // A light veil between the wallpaper and the screen content: without
                                // it, sub-tab transitions show both screens blended over the raw
                                // image (see-through double exposure).
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .background(MochiTheme.colorScheme.surface.copy(alpha = 0.38f)),
                                )
                            }
                            AnimatedContent(
                                targetState = selectedTab.intValue,
                                transitionSpec = {
                                    // Whole-page pager feel: the outgoing screen slides out to the
                                    // left while the incoming one slides in from the right (reversed
                                    // when moving back), both fading as they move.
                                    val dir = if (targetState > initialState) 1 else -1
                                    (slideInHorizontally(tween(durationMillis = 260)) { dir * it } +
                                        fadeIn(tween(durationMillis = 200))) togetherWith
                                        (slideOutHorizontally(tween(durationMillis = 260)) { -dir * it } +
                                            fadeOut(tween(durationMillis = 200)))
                                },
                                label = "tabs",
                                modifier = Modifier.fillMaxSize(),
                            ) { tab ->
                                tabStateHolder.SaveableStateProvider(tab) {
                                    TabScreen(
                                        tab, settings, state, viewModel, showToast,
                                        openBrowser,
                                        onOpenCatalogTab = { selectedTab.intValue = 1 },
                                        onWebUiOpenChanged = onWebUiOpenChanged,
                                    )
                                }
                            }
                        }
                    }
                }


                // While a module WebUI is open the bottom nav bar slides down out of view so the
                // web page gets the full screen; leaving the WebUI slides it back up.
                AnimatedVisibility(
                    visible = !webUiOpen,
                    enter = slideInVertically(
                        animationSpec = tween(durationMillis = NAV_BAR_SLIDE_MS),
                        initialOffsetY = { fullHeight -> fullHeight },
                    ),
                    exit = slideOutVertically(
                        animationSpec = tween(durationMillis = NAV_BAR_SLIDE_MS),
                        targetOffsetY = { fullHeight -> fullHeight },
                    ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    MochiTabBar(
                        selectedIndex = selectedTab.intValue,
                        onSelect = { it ->
                            selectedTab.intValue = it
                            webUiOpen = false
                        },
                        items = tabItems,
                        modifier = Modifier
                            .navigationBarsPadding()
                            .offset(y = (-14).dp),
                    )
                }
            }
            MochiToastHost(toast)
        }
    }
}

/**
 * Pushed sub-screens (anything the user navigated to from a tab's root) carry the wallpaper **on
 * the page itself** while a custom background is active: the push transition then slides a fully
 * formed page (wallpaper + gradient + veil) over the tab's root screen instead of blending two
 * transparent screens — no see-through double exposure. No-op without a custom background.
 */
@Composable
private fun SubScreenCover(
    nav: MochiNavigator,
    customBackground: Boolean,
    backgroundPath: String?,
    backgroundGradient: Boolean,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        if (customBackground && nav.canPop) {
            CustomBackground(path = backgroundPath, gradient = backgroundGradient)
            // The same veil the root uses, so a sub-page reads exactly like the root behind it.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MochiTheme.colorScheme.surface.copy(alpha = 0.38f)),
            )
        } else if (nav.canPop) {
            Box(Modifier.fillMaxSize().background(MochiTheme.colorScheme.surface))
        }
        content()
    }
}

/** The five tabs, shared by both crossfade branches (with and without the sheet-glass override). */
@Composable
private fun TabScreen(
    tab: Int,
    settings: com.minosuko.kitsunebox.data.AppSettings,
    state: AppState,
    viewModel: AppViewModel,
    showToast: (String) -> Unit,
    openBrowser: (String) -> Unit,
    onOpenCatalogTab: () -> Unit,
    onWebUiOpenChanged: (Boolean) -> Unit,
) {
    when (tab) {
        0 -> KeysTab(settings, state, viewModel, showToast, openBrowser)
        1 -> CatalogTab(
            settings, state, viewModel, showToast,
            onWebUiOpenChanged = onWebUiOpenChanged,
        )
        2 -> HomeTab(
            state, settings, viewModel, showToast,
            onOpenCatalogTab = onOpenCatalogTab,
        )
        3 -> ManageModuleTab(settings, state, viewModel, showToast, onWebUiOpenChanged = onWebUiOpenChanged)
        else -> SettingsTab(
            settings, state, viewModel, settings.predictiveBack, showToast,
        )
    }
}

/**
 * The custom background needs mochi's internal `LocalMochiSheetGlass` composition local (it makes
 * the screens' scaffold backgrounds transparent); it has no public accessor, so it is resolved
 * reflectively once and kept in the R8 keep rules.
 */
private fun sheetGlassLocal(): androidx.compose.runtime.ProvidableCompositionLocal<Boolean>? =
    runCatching {
        val getter = Class.forName("ui.feice.mochi.theme.MochiDefaultsKt")
            .getDeclaredMethod("getLocalMochiSheetGlass")
        getter.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        getter.invoke(null) as androidx.compose.runtime.ProvidableCompositionLocal<Boolean>
    }.getOrNull()

/**
 * The custom background image (bundled Kitsune.jpg or a user-picked one) with the optional gradient
 * scrim. Rendered inside each tab's crossfade slot, directly behind that tab's screen, so it always
 * sits in the same layer the screens render in.
 */
@Composable
private fun CustomBackground(path: String?, gradient: Boolean) {
    val appContext = LocalContext.current
    val backgroundModel = remember(path) {
        // A picked image is a real file already; the stock one must be materialized out of the
        // APK assets because Coil cannot open `file:///android_asset/…` URIs as files.
        path?.let { java.io.File(it) }?.takeIf { it.isFile && it.length() > 0L }
            ?: run {
                val stock = java.io.File(appContext.filesDir, "Kitsune.jpg")
                if (!stock.isFile || stock.length() == 0L) {
                    runCatching {
                        appContext.assets.open("Kitsune.jpg").use { input ->
                            stock.outputStream().use { output -> input.copyTo(output) }
                        }
                    }.onFailure { stock.delete() }
                }
                stock.takeIf { it.isFile && it.length() > 0L }
            }
    }
    AsyncImage(
        model = backgroundModel,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
    )
    if (gradient) {
        val scrim = MochiTheme.colorScheme.surface
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    // Top-and-bottom gradient: the theme color fades in at both screen edges
                    // (status bar / header and the tab-bar area stay readable) while the middle
                    // of the wallpaper shows through clearly.
                    Brush.verticalGradient(
                        0f to scrim.copy(alpha = 0.88f),
                        0.45f to scrim.copy(alpha = 0f),
                        0.55f to scrim.copy(alpha = 0f),
                        1f to scrim.copy(alpha = 0.88f),
                    ),
                ),
        )
    }
}

@Composable
private fun HomeTab(
    state: AppState,
    settings: com.minosuko.kitsunebox.data.AppSettings,
    viewModel: AppViewModel,
    showToast: (String) -> Unit,
    onOpenCatalogTab: () -> Unit,
) {
    val nav = rememberMochiNavigator(RouteHome)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize(),
        spec = MochiNavDefaults.spec(
            open = tween(durationMillis = 300),
            close = tween(durationMillis = 260),
            cancel = tween(durationMillis = 260),
            underScale = 1f,
            backScale = 1f,
            scrim = Color.Transparent,
            backdrop = Color.Transparent,
            push = tween(durationMillis = 300),
            pushBackdrop = Color.Transparent,
            openMove = tween(durationMillis = 300),
            closeMove = tween(durationMillis = 260),
        ),
        predictiveBack = settings.predictiveBack,
    ) { route ->
        SubScreenCover(nav, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
        val back: @Composable () -> Unit = { MochiBackButton(history = ::titleFor) }
        when (route) {
            RouteHome -> HomeScreen(
                state = state,
                viewModel = viewModel,
                onOpenEnvironment = { nav.push(RouteEnvironment, from = SourceEnvironment) },
                onOpenModule = { nav.push(RouteModule, from = SourceModule) },
                onOpenDiagnostics = { nav.push(RouteDiagnostics, from = SourceDiagnostics) },
                onOpenAttestation = { nav.push(RouteAttestation, from = SourceAttestation) },
                // The Module Updates screen is hosted in this tab: the Home card pushes it here, so
                // back returns straight to Home instead of switching to the Modules Repo tab.
                onOpenModuleUpdates = { nav.push(RouteModuleUpdates) },
                onOpenDexopt = { nav.push(RouteDexopt, from = SourceDexopt) },
                onOpenAbout = { nav.push(RouteAbout) },
            )

            RouteEnvironment -> EnvironmentScreen(state, viewModel, back)
            RouteModule -> ModuleScreen(
                state = state,
                viewModel = viewModel,
                onOpenTargets = { nav.push(RouteTarget) },
                onOpenBackups = { nav.push(RouteBackup) },
                navigationIcon = back,
                showToast = showToast,
            )
            RouteBackup -> BackupScreen(state, viewModel, back, showToast)
            RouteAttestation -> AttestationScreen(state, settings, viewModel, back, showToast)
            RouteDexopt -> DexoptScreen(state, viewModel, back, showToast)
            RouteTarget -> TargetScreen(state, viewModel, back, showToast)
            RouteDiagnostics -> DiagnosticsScreen(state, viewModel, back, showToast)
            RouteModuleUpdates -> ModuleUpdateScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onOpenInstallLog = { nav.push(RouteInstallLog) },
                showToast = showToast,
            )
            RouteInstallLog -> InstallLogScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onClose = { nav.pop() },
            )
            RouteAbout -> AboutScreen(state, viewModel, back)
        }
    }
}
}

/** Modules (MMRL online repo + module updates): an independent tab; categories, updates and download management are pushed within the tab. */
@Composable
private fun CatalogTab(
    settings: com.minosuko.kitsunebox.data.AppSettings,
    state: AppState,
    viewModel: AppViewModel,
    showToast: (String) -> Unit,
    onWebUiOpenChanged: (Boolean) -> Unit = {},
) {
    val nav = rememberMochiNavigator(RouteModuleCatalog)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize(),
        spec = MochiNavDefaults.spec(
            open = tween(durationMillis = 300),
            close = tween(durationMillis = 260),
            cancel = tween(durationMillis = 260),
            underScale = 1f,
            backScale = 1f,
            scrim = Color.Transparent,
            backdrop = Color.Transparent,
            push = tween(durationMillis = 300),
            pushBackdrop = Color.Transparent,
            openMove = tween(durationMillis = 300),
            closeMove = tween(durationMillis = 260),
        ),
        predictiveBack = settings.predictiveBack,
    ) { route ->
        SubScreenCover(nav, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
        val back: @Composable () -> Unit = { MochiBackButton(history = ::titleFor) }
        when (route) {
            RouteModuleCatalog -> ModuleCatalogScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = { },
                onOpenModulesSettings = { nav.push(RouteModulesSettings) },
                onOpenBuiltInRepo = { nav.push(RouteBuiltInRepo) },
                onOpenOnlineSearch = { nav.push(RouteOnlineSearch) },
                onOpenModule = { m -> nav.push("$RouteModuleDetail:${m.id}", from = m.id) },
                onOpenInstallLog = { nav.push(RouteInstallLog) },
                showToast = showToast,
            )
            RouteModuleDownloads -> ModuleDownloadsScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onOpenInstallLog = { nav.push(RouteInstallLog) },
                showToast = showToast,
            )
            RouteModulesSettings -> ModulesSettingsScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onOpenDownloads = { nav.push(RouteModuleDownloads) },
                onOpenIndexSource = { nav.push(RouteIndexSource) },
            )
            RouteModuleUpdates -> ModuleUpdateScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onOpenInstallLog = { nav.push(RouteInstallLog) },
                showToast = showToast,
            )
            RouteIndexSource -> IndexSourceScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
            )
            RouteBuiltInRepo -> BuiltInRepoScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onOpenCategory = { id -> nav.push("$RouteBuiltInCategory:$id") },
                onOpenInstallLog = { nav.push(RouteInstallLog) },
                showToast = showToast,
            )
            RouteOnlineSearch -> OnlineModuleSearchScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onOpenInstallLog = { nav.push(RouteInstallLog) },
                showToast = showToast,
            )
            RouteInstallLog -> InstallLogScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onClose = { nav.pop() },
            )
            else -> {
                if (route.startsWith("$RouteWebUi:")) {
                    val id = route.substringAfter(":")
                    ModuleWebUiRoute(
                        id = id,
                        state = state,
                        viewModel = viewModel,
                        navigationIcon = back,
                        onWebUiOpenChanged = onWebUiOpenChanged,
                        onExit = { nav.pop() },
                    )
                } else if (route.startsWith("$RouteModuleDetail:")) {
                    val id = route.substringAfter(":")
                    val module = (state.catalog.index.modules + state.catalog.searchResults)
                        .firstOrNull { it.id == id }
                    if (module != null) {
                        ModuleDetailScreen(
                            module = module,
                            state = state,
                            viewModel = viewModel,
                            navigationIcon = back,
                            onOpenInstallLog = { nav.push(RouteInstallLog) },
                            onOpenWebUi = { nav.push("$RouteWebUi:${it.id}") },
                            showToast = showToast,
                        )
                    }
                } else if (route.startsWith("$RouteBuiltInCategory:")) {
                    // Built-in repo category: opened from the Built-in repo's category list; "all"
                    // shows every category grouped.
                    BuiltInCategoryScreen(
                        categoryId = route.substringAfter(":"),
                        state = state,
                        viewModel = viewModel,
                        navigationIcon = back,
                        onOpenInstallLog = { nav.push(RouteInstallLog) },
                        showToast = showToast,
                    )
                } else if (route.startsWith("$RouteModuleCategory:")) {
                    val id = route.substringAfter(":")
                    val category = state.catalog.index.categories.firstOrNull { it.id == id }
                    if (category != null) {
                        ModuleCategoryScreen(
                            category = category,
                            state = state,
                            viewModel = viewModel,
                            navigationIcon = back,
                            onOpenInstallLog = { nav.push(RouteInstallLog) },
                            showToast = showToast,
                        )
                    }
                }
            }
        }
    }
}
}

@Composable
private fun KeysTab(
    settings: com.minosuko.kitsunebox.data.AppSettings,
    state: AppState,
    viewModel: AppViewModel,
    showToast: (String) -> Unit,
    openBrowser: (String) -> Unit,
) {
    val nav = rememberMochiNavigator(RouteKeys)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize(),
        spec = MochiNavDefaults.spec(
            open = tween(durationMillis = 300),
            close = tween(durationMillis = 260),
            cancel = tween(durationMillis = 260),
            underScale = 1f,
            backScale = 1f,
            scrim = Color.Transparent,
            backdrop = Color.Transparent,
            push = tween(durationMillis = 300),
            pushBackdrop = Color.Transparent,
            openMove = tween(durationMillis = 300),
            closeMove = tween(durationMillis = 260),
        ),
        predictiveBack = settings.predictiveBack,
    ) { route ->
        SubScreenCover(nav, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
        val back: @Composable () -> Unit = { MochiBackButton(history = ::titleFor) }
        when (route) {
            RouteKeys -> KeysScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = null,
                showToast = showToast,
                openBrowser = openBrowser,
                showGreenBadge = settings.showGreenBadge,
                onOpenPreview = { nav.push(RoutePreview) },
            )
            RoutePreview -> InstallPreviewScreen(
                state = state,
                settings = settings,
                viewModel = viewModel,
                navigationIcon = back,
                onDone = { nav.pop() },
                showToast = showToast,
            )
            else -> KeysScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = null,
                showToast = showToast,
                openBrowser = openBrowser,
                showGreenBadge = settings.showGreenBadge,
                onOpenPreview = { nav.push(RoutePreview) },
            )
        }
    }
}
}

@Composable
private fun ManageModuleTab(
    settings: com.minosuko.kitsunebox.data.AppSettings,
    state: AppState,
    viewModel: AppViewModel,
    showToast: (String) -> Unit,
    onWebUiOpenChanged: (Boolean) -> Unit = {},
) {
    val nav = rememberMochiNavigator(RouteManageModule)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize(),
        spec = MochiNavDefaults.spec(
            open = tween(durationMillis = 300),
            close = tween(durationMillis = 260),
            cancel = tween(durationMillis = 260),
            underScale = 1f,
            backScale = 1f,
            scrim = Color.Transparent,
            backdrop = Color.Transparent,
            push = tween(durationMillis = 300),
            pushBackdrop = Color.Transparent,
            openMove = tween(durationMillis = 300),
            closeMove = tween(durationMillis = 260),
        ),
        predictiveBack = settings.predictiveBack,
    ) { route ->
        SubScreenCover(nav, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
        val back: @Composable () -> Unit = { MochiBackButton(history = ::titleFor) }
        when (route) {
            RouteManageModule -> ManageModuleScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = { },
                onOpenWebUi = { id ->
                    nav.push("$RouteWebUi:$id")
                },
                onOpenActionLog = { nav.push(RouteInstallLog) },
                showToast = showToast,
            )
            RouteInstallLog -> InstallLogScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onClose = { nav.pop() },
            )
            else -> if (route.startsWith("$RouteWebUi:")) {
                val id = route.substringAfter(":")
                ModuleWebUiRoute(
                    id = id,
                    state = state,
                    viewModel = viewModel,
                    navigationIcon = back,
                    onWebUiOpenChanged = onWebUiOpenChanged,
                    onExit = { nav.pop() },
                )
            }
        }
    }
}
}

/**
 * Renders a module WebUI by id. Resolves the module from the cached install list first and, when that
 * is empty (e.g. "Open Web" tapped from the catalog before the Manage Module tab was ever visited),
 * scans the installed modules directly as root. This is what fixes "some module WebUI not working":
 * previously the route silently rendered nothing whenever the cache had not been warmed.
 */
@Composable
private fun ModuleWebUiRoute(
    id: String,
    state: AppState,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    onWebUiOpenChanged: (Boolean) -> Unit,
    onExit: () -> Unit,
) {
    // Cache hit covers the common case and avoids a root scan on every WebUI open.
    val cached = state.manageModules.modules.firstOrNull { it.id == id }
    val resolved by produceState<InstalledModule?>(initialValue = cached, key1 = id, key2 = cached) {
        if (cached == null) value = viewModel.findInstalledModule(id)
    }
    val module = resolved
    if (module == null) {
        // Still resolving (or no root): show a spinner instead of a blank page.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                MochiProgressRing(progress = null, size = 28.dp)
                Spacer(Modifier.height(10.dp))
                Text(tr("Scanning installed modules…"), style = MochiTheme.textStyles.footnote)
            }
        }
        return
    }
    // APatch opens module WebUIs in a dedicated full-screen activity (its WebUIActivity): the
    // WebView IS the window, edge-to-edge, with no app chrome around it and insets handled exactly
    // the way module pages expect. This route only resolves the module, launches that activity and
    // pops itself, so the tab stack behind stays where the user left it.
    val context = LocalContext.current
    LaunchedEffect(module.id, module.propPath) {
        context.startActivity(
            WebUiActivity.intent(context, module.id, module.name, installedModuleWebRoot(module)),
        )
        onExit()
    }
}

/**
 * The absolute `webroot` directory of an installed module, served to its WebUI the APatch / KernelSU
 * way (via [WebUiActivity]'s [WebViewAssetLoader] on the fixed domain `mui.kernelsu.org`). This is
 * manager-independent: both APatch and KernelSU serve a module's `webroot` this way. Magisk has no
 * built-in module WebUI, so the webroot directory is used as the fallback content source.
 */
private fun installedModuleWebRoot(module: InstalledModule): String {
    // Prefer the directory the scan actually found (a module may use `webui` instead of `webroot`).
    module.webUiDir?.let { return it }
    val dir = module.propPath.substringBeforeLast('/')
    return "$dir/webroot"
}

@Composable
private fun SettingsTab(
    settings: com.minosuko.kitsunebox.data.AppSettings,
    state: AppState,
    viewModel: AppViewModel,
    predictiveBack: Boolean,
    showToast: (String) -> Unit,
) {
    val nav = rememberMochiNavigator(RouteSettings)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize(),
        spec = MochiNavDefaults.spec(
            open = tween(durationMillis = 300),
            close = tween(durationMillis = 260),
            cancel = tween(durationMillis = 260),
            underScale = 1f,
            backScale = 1f,
            scrim = Color.Transparent,
            backdrop = Color.Transparent,
            push = tween(durationMillis = 300),
            pushBackdrop = Color.Transparent,
            openMove = tween(durationMillis = 300),
            closeMove = tween(durationMillis = 260),
        ),
        predictiveBack = predictiveBack,
    ) { route ->
        SubScreenCover(nav, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
        val back: @Composable () -> Unit = { MochiBackButton(history = ::titleFor) }
        when (route) {
            RouteSettings -> SettingsScreen(
                settings, state, viewModel, null,
                onOpenTargets = { nav.push(RouteTarget) },
                onOpenLanguage = { nav.push(RouteLanguage) },
                onOpenAbout = { nav.push(RouteAbout) },
            )
            RouteTarget -> TargetScreen(state, viewModel, back, showToast)
            RouteLanguage -> LanguageScreen(viewModel, back)
            RouteAbout -> AboutScreen(state, viewModel, back)
        }
        }
    }
}

private fun titleFor(route: String): String = when (route) {
    RouteHome -> "KitsuneBox"
    RouteEnvironment -> tr("Environment")
    RouteModule -> "Tricky Store"
    RouteTarget -> tr("Target")
    RouteDiagnostics -> tr("Diagnostics")
    RouteAbout -> tr("About")
    RouteSettings -> tr("Settings")
    RouteBackup -> tr("Backups")
    RouteAttestation -> tr("Key Check")
    RouteModuleUpdates -> tr("Module Updates")
    RouteModuleCatalog -> tr("Module Downloads")
    RouteModuleDownloads -> tr("Downloads")
    RouteDexopt -> tr("dex2oat Compile")
    RouteKeys -> tr("Keybox")
    RoutePreview -> tr("Install Preview")
    RouteLanguage -> tr("Language")
    RouteBuiltInRepo -> tr("Built-in repo")
    RouteOnlineSearch -> tr("Online Modules")
    RouteInstallLog -> tr("Install log")
    RouteIndexSource -> tr("Index source")
    RouteModulesSettings -> tr("Modules settings")
    RouteManageModule -> tr("Manage Module")
    else -> when {
        route.startsWith("$RouteModuleDetail:") -> tr("Module")
        route.startsWith("$RouteWebUi:") -> tr("WebUI")
        route.startsWith("$RouteModuleCategory:") -> tr("Module Downloads")
        route.startsWith("$RouteBuiltInCategory:") -> tr("Built-in repo")
        else -> route
    }
}
