package com.minosuko.kitsunebox.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.data.AppSettings
import com.minosuko.kitsunebox.data.AppearanceStyle
import com.minosuko.kitsunebox.data.DarkMode
import com.minosuko.kitsunebox.data.PaletteAlgorithm
import com.minosuko.kitsunebox.data.SeedColors
import com.minosuko.kitsunebox.data.TopBarStyle
import com.minosuko.kitsunebox.i18n.tr
import java.util.Locale
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiDropdown
import ui.feice.mochi.basic.MochiItem
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSlider
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.theme.MochiTheme

/**
 * Theme subtab: color source, glass material, display mode, page scale, navigation gestures,
 * bar placement and the background image.
 */
@Composable
fun ThemeScreen(
    settings: AppSettings,
    viewModel: AppViewModel,
    navigationIcon: (@Composable () -> Unit)?,
) {
    val glassColors = glassListColors()
    val darkActive = when (settings.darkMode) {
        DarkMode.SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }

    // Custom background image picker: the chosen image is copied into app storage by the ViewModel.
    val context = LocalContext.current
    val pickBackground = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.importCustomBackground(context, uri)
    }

    MochiLazyLargeTitleScaffold(
        title = tr("Theme"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(
            colors = glassColors,
            key = "display",
            header = tr("Display"),
        ) {
            row(key = "mode") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    MochiSegmentedControl(
                        selectedIndex = when (settings.darkMode) {
                            DarkMode.SYSTEM -> 0
                            DarkMode.LIGHT -> 1
                            DarkMode.DARK -> 2
                        },
                        onSelect = { index ->
                            viewModel.setDarkMode(
                                when (index) {
                                    1 -> DarkMode.LIGHT
                                    2 -> DarkMode.DARK
                                    else -> DarkMode.SYSTEM
                                },
                            )
                        },
                        items = persistentListOf(tr("Follow system"), tr("Light"), tr("Dark")),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (darkActive) {
                row(key = "amoled") {
                    MochiListRow(
                        title = tr("AMOLED dark"),
                        trailing = { MochiSwitch(settings.amoledDark, { viewModel.setAmoledDark(it) }) },
                    )
                }
            }
            row(key = "page-scale") {
                // Same control style as the display mode above: a segmented selection.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Text(tr("Page scale"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    MochiSegmentedControl(
                        selectedIndex = TextScalePresets.indices
                            .minByOrNull { kotlin.math.abs(TextScalePresets[it].first - settings.textScale) }
                            ?: 2,
                        onSelect = { index -> viewModel.setTextScale(TextScalePresets[index].first) },
                        items = persistentListOf(*TextScalePresets.map { tr(it.second) }.toTypedArray()),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "theme-colors",
            header = tr("Appearance style"),
        ) {
            row(key = "style") {
                ThemeChoice(
                    labels = persistentListOf(tr("Mochi"), tr("Nothing"), tr("iOS")),
                    selected = settings.appearanceStyle.ordinal,
                    onSelect = { viewModel.setAppearanceStyle(AppearanceStyle.entries[it]) },
                )
            }
            row(key = "serif-titles") {
                MochiListRow(
                    title = tr("Serif titles"),
                    trailing = { MochiSwitch(settings.serifTitles, viewModel::setSerifTitles) },
                )
            }
            if (settings.appearanceStyle == AppearanceStyle.MOCHI) {
                row(key = "monet") {
                    MochiListRow(
                        title = tr("Wallpaper colors"),
                        trailing = { MochiSwitch(settings.monet, viewModel::setMonet) },
                    )
                }
                row(key = "palette-algorithm") {
                    ThemeChoice(
                        title = tr("Color palette"),
                        labels = persistentListOf(tr("Tonal"), tr("Expressive"), tr("Vibrant"), tr("Neutral")),
                        selected = settings.paletteAlgorithm.ordinal,
                        onSelect = { viewModel.setPaletteAlgorithm(PaletteAlgorithm.entries[it]) },
                    )
                }
                row(key = "seeds") {
                    ThemeColorDropdown(settings, viewModel::setKeyColor)
                }
            }
        }

        mochiListSection(colors = glassColors, key = "materials", header = tr("Materials")) {
            row(key = "power-saver") {
                MochiListRow(
                    title = tr("Power saver"),
                    subtitle = tr("Turns off glass and reduces animation."),
                    trailing = { MochiSwitch(settings.powerSaver, viewModel::setPowerSaver) },
                )
            }
            row(key = "liquid-glass") {
                MochiListRow(
                    title = tr("Liquid glass"),
                    subtitle = if (settings.powerSaver) tr("Disabled in power saver") else null,
                    trailing = {
                        MochiSwitch(
                            checked = settings.liquidGlass && !settings.powerSaver,
                            onCheckedChange = viewModel::setLiquidGlass,
                            enabled = !settings.powerSaver,
                        )
                    },
                )
            }
            if (settings.liquidGlass && !settings.powerSaver) {
                row(key = "glass-blur-only") {
                    MochiListRow(
                        title = tr("Frosted glass"),
                        subtitle = tr("Blurs the background only, without refraction."),
                        trailing = { MochiSwitch(settings.glassBlurOnly, viewModel::setGlassBlurOnly) },
                    )
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !settings.glassBlurOnly) {
                    row(key = "legacy-glass") {
                        MochiListRow(
                            title = tr("Full glass on older Android versions"),
                            trailing = {
                                MochiSwitch(settings.legacyFullLiquidGlass, viewModel::setLegacyFullLiquidGlass)
                            },
                        )
                    }
                }
            }
            row(key = "top-bar") {
                if (settings.powerSaver) {
                    MochiListRow(title = tr("Top bar style"), value = tr("Solid fade"))
                } else {
                    ThemeOptionsDropdown(
                        title = tr("Top bar style"),
                        labels = persistentListOf(
                            tr("Gradient blur"), tr("Frosted"), tr("Solid fade"), tr("Translucent fade"),
                        ),
                        selected = settings.topBarStyle.ordinal,
                        onSelect = { viewModel.setTopBarStyle(TopBarStyle.entries[it]) },
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                row(key = "scroll-blur") {
                    val enabled = !settings.powerSaver && !settings.reduceMotion
                    MochiListRow(
                        title = tr("Scroll blur"),
                        subtitle = tr("Adds motion blur to the Keybox list during fast scrolling."),
                        trailing = {
                            MochiSwitch(
                                checked = settings.scrollBlur && enabled,
                                onCheckedChange = viewModel::setScrollBlur,
                                enabled = enabled,
                            )
                        },
                    )
                }
            }
        }

        mochiListSection(colors = glassColors, key = "navigation", header = tr("Navigation")) {
            row(key = "reduce-motion") {
                MochiListRow(
                    title = tr("Reduce motion"),
                    trailing = {
                        MochiSwitch(
                            checked = settings.reduceMotion || settings.powerSaver,
                            onCheckedChange = viewModel::setReduceMotion,
                            enabled = !settings.powerSaver,
                        )
                    },
                )
            }
            row(key = "floating-bar") {
                MochiListRow(
                    title = tr("Floating bottom bar"),
                    trailing = { MochiSwitch(settings.floatingBottomBar, viewModel::setFloatingBottomBar) },
                )
            }
            row(key = "tab-swipe") {
                MochiListRow(
                    title = tr("Swipe between tabs"),
                    subtitle = tr("Works on main tab pages only."),
                    trailing = { MochiSwitch(settings.swipeTabs, viewModel::setSwipeTabs) },
                )
            }
            row(key = "predictive") {
                MochiListRow(
                    title = tr("Predictive back gesture"),
                    trailing = { MochiSwitch(settings.predictiveBack, viewModel::setPredictiveBack) },
                )
            }
            row(key = "open-card-speed") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Text(tr("Open card animation speed"), style = MochiTheme.textStyles.bodyLarge)
                    Spacer(Modifier.height(10.dp))
                    MochiSlider(
                        value = settings.openCardAnimSpeed,
                        onValueChange = viewModel::setOpenCardAnimSpeed,
                        valueRange = 0.5f..2f,
                        enabled = !settings.reduceMotion && !settings.powerSaver,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        String.format(Locale.US, "%.1fx", settings.openCardAnimSpeed),
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "background",
            header = tr("Background"),
        ) {
            row(key = "custom-background") {
                MochiListRow(
                    title = tr("Background image"),
                    trailing = { MochiSwitch(settings.customBackground, { viewModel.setCustomBackground(it) }) },
                )
            }
            if (settings.customBackground) {
                row(key = "background-pick") {
                    MochiListRow(
                        title = tr("Choose image"),
                        subtitle = if (settings.backgroundPath == null) {
                            tr("Stock: Kitsune.jpg")
                        } else {
                            tr("Custom image selected")
                        },
                        leading = { MochiLucideIcon("image") },
                        onClick = { pickBackground.launch("image/*") },
                    )
                }
                if (settings.backgroundPath != null) {
                    row(key = "background-stock") {
                        MochiListRow(
                            title = tr("Reset to stock"),
                            leading = { MochiLucideIcon("rotate-cw") },
                            onClick = { viewModel.useStockBackground() },
                        )
                    }
                }
                row(key = "background-gradient") {
                    MochiListRow(
                        title = tr("Background gradient"),
                        trailing = { MochiSwitch(settings.backgroundGradient, { viewModel.setBackgroundGradient(it) }) },
                    )
                }
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

@Composable
private fun ThemeChoice(
    labels: ImmutableList<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    title: String? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
        if (title != null) {
            Text(title, style = MochiTheme.textStyles.bodyLarge)
            Spacer(Modifier.height(8.dp))
        }
        MochiSegmentedControl(
            selectedIndex = selected,
            onSelect = onSelect,
            items = labels,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ThemeOptionsDropdown(
    title: String,
    labels: ImmutableList<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = remember(labels) { labels.map { MochiItem(label = it) }.toImmutableList() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Text(title, style = MochiTheme.textStyles.bodyLarge)
        Spacer(Modifier.height(6.dp))
        MochiDropdown(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            items = options,
            selectedIndex = selected,
            onItemClick = { index ->
                onSelect(index)
                expanded = false
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(labels[selected], modifier = Modifier.weight(1f))
            MochiLucideIcon("chevron-down", size = 16.dp)
        }
    }
}

@Composable
private fun ThemeColorDropdown(settings: AppSettings, onColor: (Long?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val colors = listOf("Default" to null) + SeedColors
    val selected = colors.indexOfFirst { it.second == settings.keyColor }.coerceAtLeast(0)
    val labels = colors.map { tr(it.first) }
    val options = remember(labels) {
        colors.mapIndexed { index, (_, color) ->
            MochiItem(
                label = labels[index],
                icon = { tint -> Canvas(Modifier.size(12.dp)) { drawCircle(color?.let { Color(it) } ?: tint) } },
            )
        }.toImmutableList()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Text(tr("Theme color"), style = MochiTheme.textStyles.bodyLarge)
        Spacer(Modifier.height(6.dp))
        MochiDropdown(
            expanded = expanded && !settings.monet,
            onExpandedChange = { expanded = it },
            enabled = !settings.monet,
            items = options,
            selectedIndex = selected,
            onItemClick = { index ->
                onColor(colors[index].second)
                expanded = false
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            val preview = settings.keyColor?.let { Color(it) } ?: MochiTheme.colorScheme.primary
            Canvas(Modifier.size(12.dp)) { drawCircle(preview) }
            Text(
                if (settings.monet) tr("Wallpaper colors") else labels[selected],
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            )
            MochiLucideIcon("chevron-down", size = 16.dp)
        }
    }
}

/** Preset page scales for the segmented control (scale factor to label). */
internal val TextScalePresets: List<Pair<Float, String>> = listOf(
    0.75f to "Very small",
    0.85f to "Small",
    1f to "Default",
    1.15f to "Large",
    1.3f to "Larger",
)
