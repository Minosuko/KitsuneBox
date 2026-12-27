package com.minosuko.kitsunebox

import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import kotlinx.collections.immutable.ImmutableList
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.minosuko.kitsunebox.ui.AboutScreen
import com.minosuko.kitsunebox.ui.AppUpdateDialog
import com.minosuko.kitsunebox.ui.BackupScreen
import com.minosuko.kitsunebox.ui.KeyboxUpdateScreen
import com.minosuko.kitsunebox.ui.DexoptScreen
import com.minosuko.kitsunebox.ui.PifScreen
import com.minosuko.kitsunebox.ui.PifFingerprintDevicesScreen
import com.minosuko.kitsunebox.ui.PifFingerprintDeviceScreen
import com.minosuko.kitsunebox.ui.DiagnosticsScreen
import com.minosuko.kitsunebox.ui.DeviceScreen
import com.minosuko.kitsunebox.ui.EnvironmentScreen
import com.minosuko.kitsunebox.ui.HomeScreen
import com.minosuko.kitsunebox.ui.InstallPreviewScreen
import com.minosuko.kitsunebox.ui.AttestationScreen
import com.minosuko.kitsunebox.ui.ThemeScreen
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
import com.minosuko.kitsunebox.ui.RkpScreen
import com.minosuko.kitsunebox.ui.SettingsScreen
import com.minosuko.kitsunebox.ui.TargetScreen
import com.minosuko.kitsunebox.ui.LanguageScreen
import com.minosuko.kitsunebox.ui.CleanupScreen
import com.minosuko.kitsunebox.ui.KitsuneTheme
import com.minosuko.kitsunebox.data.DarkMode
import com.minosuko.kitsunebox.ui.LocalMochiLiquidGlassActive
import com.minosuko.kitsunebox.ui.glassSurfaceBackground
import com.minosuko.kitsunebox.core.InstalledModule
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiTabBar
import ui.feice.mochi.basic.MochiTabBarDefaults
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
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
import ui.feice.mochi.anim.mochiReduceMotion
import ui.feice.mochi.effect.glass.mochiBackdropSource
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiLucide
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiNavDefaults
import ui.feice.mochi.navigation.MochiNavSpec
import ui.feice.mochi.navigation.MochiNavHost
import ui.feice.mochi.navigation.rememberMochiNavigator
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.ProvideMochiIcons
import kotlin.math.abs
import kotlin.math.roundToInt

/** Duration of the bottom nav bar slide in/out when a module WebUI opens or closes. */
private const val NAV_BAR_SLIDE_MS = 160
private val CardOpenEasing = CubicBezierEasing(0.18f, 0.82f, 0.25f, 1f)
private val CardCloseEasing = CubicBezierEasing(0.42f, 0f, 0.28f, 1f)

@Composable
private fun subpageMotion(speed: Float = 1f): MochiNavSpec {
    val multiplier = speed.coerceIn(0.5f, 2f)
    val reduceMotion = mochiReduceMotion()
    fun duration(ms: Int) = if (reduceMotion) 0 else (ms / multiplier).roundToInt()
    return MochiNavDefaults.spec(
        open = tween(durationMillis = duration(205), easing = CardOpenEasing),
        close = tween(durationMillis = duration(175), easing = CardCloseEasing),
        cancel = tween(durationMillis = duration(160)),
        underScale = 1f,
        backScale = 1f,
        scrim = Color.Transparent,
        backdrop = Color.Transparent,
        push = tween(durationMillis = duration(195)),
        pushBackdrop = Color.Transparent,
        openMove = tween(durationMillis = duration(205), easing = CardOpenEasing),
        closeMove = tween(durationMillis = duration(175), easing = CardCloseEasing),
    )
}

private const val RouteHome = "home"
private const val RouteDevice = "device"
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
private const val RoutePif = "pif"
private const val RoutePifFingerprint = "pif-fingerprint"
private const val RoutePifFingerprintDevice = "pif-fingerprint-device"
private const val RouteKeys = "keys"
private const val RoutePreview = "preview"
private const val RouteLanguage = "language"
private const val RouteTheme = "theme"
private const val RouteCleanup = "cleanup"
private const val RouteBuiltInRepo = "built-in-repo"
private const val RouteOnlineSearch = "online-search"
private const val RouteInstallLog = "install-log"
private const val RouteIndexSource = "index-source"
private const val RouteModulesSettings = "modules-settings"
private const val RouteWebUi = "webui"
private const val RouteManageModule = "manage-module"
private const val RouteBuiltInCategory = "built-in-category"
private const val RouteRkp = "rkp"
private const val RouteKeyboxUpdate = "keybox-update"

// Source key for the open transition (mochiNavSource); must match the marker on the HomeScreen card.
private const val SourceDevice = "home/device"
private const val SourceEnvironment = "home/environment"
private const val SourceModule = "home/module"
private const val SourceCurrentKeybox = "home/current-keybox"
private const val SourceDiagnostics = "home/diagnostics"
private const val SourceAttestation = "home/attestation"
private const val SourceRkp = "home/rkp"
private const val SourceModuleUpdates = "home/module-updates"
private const val SourceDexopt = "home/dexopt"
private const val SourcePif = "home/pif"

@Composable
fun KitsuneBoxApp(viewModel: AppViewModel) {
    val settings by viewModel.settings.collectAsState()

    KitsuneTheme(settings) { backdrop ->
      ProvideMochiIcons(MochiLucide.Provider) {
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
            val opened = runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.isSuccess
            if (!opened) showToast(tr("No app can open this link"))
        }

        // Target anomaly that needs the user's confirmation, shown globally regardless of the active tab.
        val targetAlert = state.targetAlert
        if (targetAlert != null) {
            MochiDialog(
                visible = true,
                onDismissRequest = { viewModel.consumeTargetAlert() },
                title = when (targetAlert) {
                    TargetAlert.CONFLICT -> tr("Detected two module families running at the same time")
                    TargetAlert.DUAL_ENABLED -> tr("Both module families are enabled")
                },
                message = when (targetAlert) {
                    TargetAlert.CONFLICT -> tr("Both the Tricky Store and Oh My Keymint families have running processes. Check which module is actually handling the key service, then choose manually under \"Target\". The target will not change automatically before you confirm.")
                    TargetAlert.DUAL_ENABLED -> tr("Tricky Store and Oh My Keymint both compete for the keystore service. Disable or uninstall one and reboot. When only one family is running, the replace target still follows it automatically.")
                },
                actions = persistentListOf(
                    MochiDialogAction(
                        label = tr("Got it"),
                        role = MochiDialogActionRole.Primary,
                        onClick = { viewModel.consumeTargetAlert() },
                    ),
                ),
            )
        }

        // Cold-start auto update check found a new version: show the dialog globally.
        state.startupUpdate?.let { release ->
            AppUpdateDialog(
                release = release,
                onDismiss = { viewModel.consumeStartupUpdate() },
                onOpenRelease = { url -> openBrowser(url) },
            )
        }

        val selectedTab = rememberSaveable { mutableIntStateOf(2) }
        val tabStateHolder = rememberSaveableStateHolder()
        // True while a module WebUI is open on one of the module tabs; the bottom nav bar is
        // hidden then so the web page gets the full screen. Reset when the tab host closes it.
        var webUiOpen by remember { mutableStateOf(false) }
        val onWebUiOpenChanged: (Boolean) -> Unit = { open ->
            if (webUiOpen != open) webUiOpen = open
        }
        val tabItems = persistentListOf(
            MochiTabItem(
                label = tr("Keybox"),
                selectedIcon = { tint -> MochiLucideIcon("key", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiLucideIcon("key", tint = tint) },
            ),
            MochiTabItem(
                label = tr("Modules Repo"),
                selectedIcon = { tint -> MochiLucideIcon("archive", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiLucideIcon("archive", tint = tint) },
            ),
            MochiTabItem(
                label = tr("Home"),
                selectedIcon = { tint -> MochiLucideIcon("house", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiLucideIcon("house", tint = tint) },
            ),
            MochiTabItem(
                label = tr("Manage Module"),
                selectedIcon = { tint -> MochiLucideIcon("box", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiLucideIcon("box", tint = tint) },
            ),
            MochiTabItem(
                label = tr("Settings"),
                selectedIcon = { tint -> MochiLucideIcon("settings", style = MochiIconStyle.Filled, tint = tint) },
                icon = { tint -> MochiLucideIcon("settings", tint = tint) },
            ),
        )

        val reduceMotion = mochiReduceMotion()
        ProvideMochiOverscroll {
            Box(Modifier.fillMaxSize()) {
                // The nav bar floats 14dp above the bottom edge; page content keeps clear
                // of the bar height + raise + the navigation-bar inset.
                val bottomInset = WindowInsets.navigationBars
                    .asPaddingValues()
                    .calculateBottomPadding()
                // Let the bar move independently of the page so scrollable content isn't
                // remeasured on every frame of the bar's animation.
                val navBarInset = bottomInset +
                    (if (webUiOpen) 0.dp else 62.dp) +
                    (if (settings.floatingBottomBar) 14.dp else 0.dp)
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
                        val pageLayer = if (backdrop != null && !settings.glassBlurOnly) {
                            Modifier.mochiBackdropSource(backdrop)
                        } else {
                            Modifier
                        }
                        val backgroundLayer = if (backdrop != null && settings.glassBlurOnly) {
                            Modifier.mochiBackdropSource(backdrop)
                        } else {
                            Modifier
                        }
                        val travel = with(LocalDensity.current) { 18.dp.roundToPx() }
                        Box(Modifier.fillMaxSize().then(pageLayer)) {
                            // Efficiency mode samples the background alone; scrolling and tab
                            // changes can then redraw without recording into the glass backdrop.
                            Box(Modifier.fillMaxSize().then(backgroundLayer)) {
                                if (settings.customBackground) {
                                    WallpaperSurface(settings.backgroundPath, settings.backgroundGradient)
                                } else {
                                    Box(Modifier.fillMaxSize().background(MochiDefaults.groupedBackground()))
                                }
                            }
                            AnimatedContent(
                                targetState = selectedTab.intValue,
                                transitionSpec = {
                                    if (reduceMotion) {
                                        androidx.compose.animation.EnterTransition.None togetherWith
                                            androidx.compose.animation.ExitTransition.None
                                    } else {
                                        val direction = if (targetState > initialState) 1 else -1
                                        ((slideInHorizontally(tween(165)) { direction * travel } +
                                            fadeIn(tween(145))) togetherWith
                                            (slideOutHorizontally(tween(100)) { -direction * travel / 2 } +
                                                fadeOut(tween(100)))).using(null)
                                    }
                                },
                                label = "tabs",
                                modifier = Modifier.fillMaxSize(),
                            ) { tab ->
                                tabStateHolder.SaveableStateProvider(tab) {
                                    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
                                    val swipe = if (settings.swipeTabs && tab == selectedTab.intValue && !webUiOpen) {
                                        Modifier.tabSwipe(tab, tabItems.lastIndex, direction) { selectedTab.intValue = it }
                                    } else {
                                        Modifier
                                    }
                                    TabScreen(
                                        tab, settings, state, viewModel, showToast,
                                        openBrowser,
                                        onOpenCatalogTab = { selectedTab.intValue = 1 },
                                        onWebUiOpenChanged = onWebUiOpenChanged,
                                        modifier = swipe,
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
                        animationSpec = tween(durationMillis = if (reduceMotion) 0 else NAV_BAR_SLIDE_MS),
                        initialOffsetY = { fullHeight -> fullHeight },
                    ),
                    exit = slideOutVertically(
                        animationSpec = tween(durationMillis = if (reduceMotion) 0 else NAV_BAR_SLIDE_MS),
                        targetOffsetY = { fullHeight -> fullHeight },
                    ),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    if (settings.floatingBottomBar) {
                        // AMOLED dark: flatten the solid capsule to pure black so it matches the
                        // black page background instead of reading as a gray pill.
                        val darkActive = when (settings.darkMode) {
                            DarkMode.SYSTEM -> isSystemInDarkTheme()
                            DarkMode.LIGHT -> false
                            DarkMode.DARK -> true
                        }
                        val barColors = if (darkActive && settings.amoledDark) {
                            MochiTabBarDefaults.colors().copy(container = Color.Black)
                        } else {
                            MochiTabBarDefaults.colors()
                        }
                        MochiTabBar(
                            selectedIndex = selectedTab.intValue,
                            onSelect = { it ->
                                selectedTab.intValue = it
                                webUiOpen = false
                            },
                            items = tabItems,
                            colors = barColors,
                            modifier = Modifier
                                .navigationBarsPadding()
                                .offset(y = (-14).dp),
                        )
                    } else {
                        // Docked mode: a flat, edge-to-edge bar instead of the floating capsule.
                        DockedTabBar(
                            selectedIndex = selectedTab.intValue,
                            items = tabItems,
                            onSelect = { it ->
                                selectedTab.intValue = it
                                webUiOpen = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            MochiToastHost(toast)
        }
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
    isSubpage: Boolean,
    customBackground: Boolean,
    backgroundPath: String?,
    backgroundGradient: Boolean,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        if (customBackground && isSubpage) {
            WallpaperSurface(backgroundPath, backgroundGradient)
        } else if (isSubpage) {
            Box(Modifier.fillMaxSize().background(MochiTheme.colorScheme.surface))
        }
        content()
    }
}

/** The tabs, shared by both crossfade branches (with and without the sheet-glass override). */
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
    modifier: Modifier,
) {
    when (tab) {
        0 -> KeysTab(settings, state, viewModel, showToast, openBrowser, modifier)
        1 -> CatalogTab(
            settings, state, viewModel, showToast,
            onWebUiOpenChanged = onWebUiOpenChanged,
            modifier = modifier,
        )
        2 -> HomeTab(
            state, settings, viewModel, showToast,
            onOpenCatalogTab = onOpenCatalogTab,
            modifier = modifier,
        )
        3 -> ManageModuleTab(settings, state, viewModel, showToast, modifier, onWebUiOpenChanged)
        else -> SettingsTab(
            settings, state, viewModel, settings.predictiveBack, showToast, modifier,
        )
    }
}

@Composable
private fun Modifier.tabSwipe(tab: Int, lastTab: Int, direction: Int, onSelect: (Int) -> Unit): Modifier {
    val select by rememberUpdatedState(onSelect)
    return pointerInput(tab, lastTab, direction) {
        val edge = 24.dp.toPx()
        val minimumTravel = 64.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.x < edge || down.position.x > size.width - edge) return@awaitEachGesture
            var destination: Int? = null
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                val delta = change.position - down.position
                if (destination == null && abs(delta.x) >= viewConfiguration.touchSlop) {
                    if (abs(delta.x) <= abs(delta.y) * 1.5f) break
                    val next = tab + if (delta.x < 0) direction else -direction
                    if (next !in 0..lastTab) break
                    destination = next
                } else if (destination == null && abs(delta.y) >= viewConfiguration.touchSlop) {
                    break
                }
                val target = destination
                if (target != null) {
                    change.consume()
                    if (!change.pressed && abs(delta.x) >= minimumTravel &&
                        (delta.x < 0) == ((target - tab) == direction)
                    ) {
                        select(target)
                    }
                }
                if (!change.pressed) break
            }
        }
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
 * The wallpaper and readability scrim used by the app shell and pushed pages.
 */
@Composable
private fun WallpaperSurface(path: String?, gradient: Boolean) {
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
    val surface = MochiTheme.colorScheme.surface
    val scrim = surface.copy(alpha = 0.38f)
    val edge = surface.copy(alpha = 0.9256f)
    val shade = if (gradient) {
        val brush = remember(surface) {
            Brush.verticalGradient(0f to edge, 0.45f to scrim, 0.55f to scrim, 1f to edge)
        }
        Modifier.background(brush)
    } else {
        Modifier.background(scrim)
    }
    Box(Modifier.fillMaxSize().then(shade))
}

@Composable
private fun HomeTab(
    state: AppState,
    settings: com.minosuko.kitsunebox.data.AppSettings,
    viewModel: AppViewModel,
    showToast: (String) -> Unit,
    onOpenCatalogTab: () -> Unit,
    modifier: Modifier,
) {
    val nav = rememberMochiNavigator(RouteHome)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize().then(if (nav.canPop) Modifier else modifier),
        spec = subpageMotion(settings.openCardAnimSpeed),
        predictiveBack = settings.predictiveBack,
    ) { route ->
        SubScreenCover(route != RouteHome, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
        val back: @Composable () -> Unit = { MochiBackButton(history = ::titleFor) }
        when (route) {
            RouteHome -> HomeScreen(
                state = state,
                viewModel = viewModel,
                onOpenDevice = { nav.push(RouteDevice, from = SourceDevice) },
                onOpenEnvironment = { nav.push(RouteEnvironment, from = SourceEnvironment) },
                onOpenModule = { nav.push(RouteModule, from = SourceModule) },
                onOpenCurrentKeybox = { nav.push(RouteModule, from = SourceCurrentKeybox) },
                onOpenDiagnostics = { nav.push(RouteDiagnostics, from = SourceDiagnostics) },
                onOpenAttestation = { nav.push(RouteAttestation, from = SourceAttestation) },
                onOpenRkp = { nav.push(RouteRkp, from = SourceRkp) },
                // The Module Updates screen is hosted in this tab: the Home card pushes it here, so
                // back returns straight to Home instead of switching to the Modules Repo tab.
                onOpenModuleUpdates = { nav.push(RouteModuleUpdates, from = SourceModuleUpdates) },
                onOpenDexopt = { nav.push(RouteDexopt, from = SourceDexopt) },
                onOpenPif = { nav.push(RoutePif, from = SourcePif) },
            )

            RouteDevice -> DeviceScreen(state = state, navigationIcon = back)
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
            RoutePif -> PifScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                showToast = showToast,
                onOpenFingerprint = { nav.push(RoutePifFingerprint) },
            )
            RoutePifFingerprint -> PifFingerprintDevicesScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = back,
                onOpenCustom = {
                    viewModel.setPifCustomSelected(true)
                    val codename = state.pif.google.selectedDevice
                        ?: state.pif.google.devices.firstOrNull()?.codename
                        ?: "custom"
                    nav.push("$RoutePifFingerprintDevice:$codename")
                },
            )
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
            RouteRkp -> RkpScreen(state, viewModel, back, showToast)
            else -> {
                if (route.startsWith("$RoutePifFingerprintDevice:")) {
                    PifFingerprintDeviceScreen(
                        state = state,
                        viewModel = viewModel,
                        codename = route.substringAfter(":"),
                        navigationIcon = back,
                    )
                }
            }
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
    modifier: Modifier,
) {
    val nav = rememberMochiNavigator(RouteModuleCatalog)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize().then(if (nav.canPop) Modifier else modifier),
        spec = subpageMotion(settings.openCardAnimSpeed),
        predictiveBack = settings.predictiveBack,
    ) { route ->
        SubScreenCover(route != RouteModuleCatalog, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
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
    modifier: Modifier,
) {
    val nav = rememberMochiNavigator(RouteKeys)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize().then(if (nav.canPop) Modifier else modifier),
        spec = subpageMotion(settings.openCardAnimSpeed),
        predictiveBack = settings.predictiveBack,
    ) { route ->
        SubScreenCover(route != RouteKeys, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
        val back: @Composable () -> Unit = { MochiBackButton(history = ::titleFor) }
        when (route) {
            RouteKeys -> KeysScreen(
                state = state,
                viewModel = viewModel,
                navigationIcon = null,
                showToast = showToast,
                openBrowser = openBrowser,
                showGreenBadge = settings.showGreenBadge,
                scrollBlur = settings.scrollBlur,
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
                scrollBlur = settings.scrollBlur,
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
    modifier: Modifier,
    onWebUiOpenChanged: (Boolean) -> Unit = {},
) {
    val nav = rememberMochiNavigator(RouteManageModule)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize().then(if (nav.canPop) Modifier else modifier),
        spec = subpageMotion(settings.openCardAnimSpeed),
        predictiveBack = settings.predictiveBack,
    ) { route ->
        SubScreenCover(route != RouteManageModule, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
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
    modifier: Modifier,
) {
    val nav = rememberMochiNavigator(RouteSettings)
    MochiNavHost(
        nav,
        Modifier.fillMaxSize().then(if (nav.canPop) Modifier else modifier),
        spec = subpageMotion(settings.openCardAnimSpeed),
        predictiveBack = predictiveBack,
    ) { route ->
        SubScreenCover(route != RouteSettings, settings.customBackground, settings.backgroundPath, settings.backgroundGradient) {
        val back: @Composable () -> Unit = { MochiBackButton(history = ::titleFor) }
        when (route) {
            RouteSettings -> SettingsScreen(
                settings, state, viewModel, null,
                onOpenTheme = { nav.push(RouteTheme) },
                onOpenTargets = { nav.push(RouteTarget) },
                onOpenLanguage = { nav.push(RouteLanguage) },
                onOpenAbout = { nav.push(RouteAbout) },
                onOpenRkp = { nav.push(RouteRkp) },
                onOpenKeyboxUpdate = { nav.push(RouteKeyboxUpdate) },
                onOpenCleanup = { nav.push(RouteCleanup) },
            )
            RouteTheme -> ThemeScreen(settings, viewModel, back)
            RouteCleanup -> CleanupScreen(viewModel, back)
            RouteTarget -> TargetScreen(state, viewModel, back, showToast)
            RouteLanguage -> LanguageScreen(viewModel, back)
            RouteAbout -> AboutScreen(state, viewModel, back)
            RouteRkp -> RkpScreen(state, viewModel, back, showToast)
            RouteKeyboxUpdate -> KeyboxUpdateScreen(settings, state, viewModel, back)
        }
        }
    }
}

private fun titleFor(route: String): String = when (route) {
    RouteHome -> "KitsuneBox"
    RouteDevice -> tr("Device")
    RouteEnvironment -> tr("Environment")
    RouteModule -> "Tricky Store"
    RouteTarget -> tr("Target")
    RouteDiagnostics -> tr("Diagnostics")
    RouteAbout -> tr("About")
    RouteSettings -> tr("Settings")
    RouteBackup -> tr("Backups")
    RouteAttestation -> tr("Key Check")
    RouteModuleUpdates -> tr("Update")
    RouteModuleCatalog -> tr("Module Downloads")
    RouteModuleDownloads -> tr("Downloads")
    RouteDexopt -> tr("dex2oat Compile")
    RouteKeys -> tr("Keybox")
    RoutePreview -> tr("Install Preview")
    RouteLanguage -> tr("Language")
    RouteTheme -> tr("Theme")
    RouteCleanup -> tr("Cleanup")
    RouteRkp -> tr("Keybox self-sign (experimental)")
    RouteKeyboxUpdate -> tr("Keybox update")
    RoutePifFingerprint -> tr("Fingerprint")
    RouteBuiltInRepo -> tr("Built-in repo")
    RouteOnlineSearch -> tr("Online Modules")
    RouteInstallLog -> tr("Install log")
    RouteIndexSource -> tr("Index source")
    RouteModulesSettings -> tr("Modules settings")
    RouteManageModule -> tr("Manage Module")
    else -> when {
        route.startsWith("$RoutePifFingerprintDevice:") -> tr("Custom fingerprint")
        route.startsWith("$RouteModuleDetail:") -> tr("Module")
        route.startsWith("$RouteWebUi:") -> tr("WebUI")
        route.startsWith("$RouteModuleCategory:") -> tr("Module Downloads")
        route.startsWith("$RouteBuiltInCategory:") -> tr("Built-in repo")
        else -> route
    }
}

/**
 * Docked bottom bar used when `floatingBottomBar` is off: a flat, full-width, square-cornered
 * surface with a hairline top edge. Opaque while Liquid Glass is off; translucent glass once it
 * is enabled. Selection is shown with a soft tinted pill behind the icon.
 */
@Composable
private fun DockedTabBar(
    selectedIndex: Int,
    items: ImmutableList<MochiTabItem>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MochiTheme.colorScheme
    val glassActive = LocalMochiLiquidGlassActive.current
    Column(
        modifier
            .fillMaxWidth()
            // Opaque dock while Liquid Glass is off; translucent glass once it is enabled.
            .glassSurfaceBackground(RectangleShape, scheme.surface)
            .navigationBarsPadding()
            .padding(top = 2.dp),
    ) {
        // Hairline top edge so the dock reads as a surface, not a floating card.
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(scheme.onSurface.copy(alpha = if (glassActive) 0.12f else 0.08f)),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val tint = if (selected) scheme.primary else scheme.onSurfaceVariant
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) })
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .width(46.dp)
                            .height(28.dp)
                            .background(
                                color = if (selected) scheme.primary.copy(alpha = 0.14f) else Color.Transparent,
                                shape = RoundedCornerShape(14.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            (item.selectedIcon ?: item.icon)(tint)
                        } else {
                            item.icon(tint)
                        }
                    }
                    Text(
                        item.label,
                        style = MochiTheme.textStyles.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}
