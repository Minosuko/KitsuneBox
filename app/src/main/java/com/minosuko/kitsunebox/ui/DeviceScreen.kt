package com.minosuko.kitsunebox.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.i18n.tr
import java.util.Locale
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

/**
 * Device tab: a compact overview card, hardware/system details, and a memory/storage section.
 * Values are read from Android's Build values and system services; no root is required.
 */
@Composable
fun DeviceScreen(
    state: AppState,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
) {
    val glassColors = glassListColors()
    val context = LocalContext.current
    val memory = remember(context) {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        info.totalMem to info.availMem
    }
    val storage = remember {
        runCatching {
            val stat = StatFs(Environment.getDataDirectory().absolutePath)
            stat.totalBytes to stat.availableBytes
        }.getOrDefault(0L to 0L)
    }
    val kernel = remember {
        System.getProperty("os.version")?.takeIf { it.isNotBlank() } ?: tr("Unknown")
    }
    val soc = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" ")
                .ifBlank { null }
        } else {
            null
        }
    }
    val model = remember {
        val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        if (maker.isBlank()) Build.MODEL else "$maker ${Build.MODEL}"
    }
    val resources = LocalResources.current
    val displayInfo = remember(resources, context) {
        val metrics = resources.displayMetrics
        val refreshRate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.display.refreshRate
        } else {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
                ?.defaultDisplay
                ?.refreshRate
        }
        listOf(
            "${metrics.widthPixels} × ${metrics.heightPixels}",
            "${metrics.densityDpi}dpi",
            refreshRate?.takeIf { it > 0f }
                ?.let { String.format(Locale.US, "%.0fHz", it) },
        ).filterNotNull().joinToString(" · ")
    }

    MochiLazyCompactTitleScaffold(
        title = tr("Device"),
        subtitle = tr("Device information"),
        navigationIcon = navigationIcon,
        modifier = modifier,
    ) {
        mochiListSection(
            colors = glassColors,
            key = "overview",
            header = tr("Device"),
        ) {
            row(key = "overview") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(54.dp)
                                .background(
                                    MochiTheme.colorScheme.primaryContainer,
                                    MochiTheme.shapes.medium,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            MochiLucideIcon(
                                "smartphone",
                                style = MochiIconStyle.Filled,
                                tint = MochiTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                model,
                                style = MochiTheme.textStyles.titleMedium.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOfNotNull(
                                    Build.MANUFACTURER.takeIf { it.isNotBlank() },
                                    Build.BRAND.takeIf { it.isNotBlank() },
                                    Build.DEVICE.takeIf { it.isNotBlank() },
                                ).distinct().joinToString(" · "),
                                style = MochiTheme.textStyles.footnote,
                                color = MochiTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPill(
                            text = "Android ${Build.VERSION.RELEASE}",
                            containerColor = MochiTheme.colorScheme.primaryContainer,
                            contentColor = MochiTheme.colorScheme.onPrimaryContainer,
                        )
                        StatusPill(
                            text = "API ${Build.VERSION.SDK_INT}",
                            containerColor = MochiTheme.colorScheme.surfaceVariant,
                            contentColor = MochiTheme.colorScheme.onSurfaceVariant,
                        )
                        soc?.let { socText ->
                            StatusPill(
                                text = socText,
                                containerColor = MochiTheme.colorScheme.secondaryContainer,
                                contentColor = MochiTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Kernel: $kernel",
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = Build.FINGERPRINT.ifBlank { tr("Unknown") },
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(14.dp))
                    RamStorageCircles(
                        ramAvailable = memory.second,
                        ramTotal = memory.first,
                        storageUsed = (storage.first - storage.second).coerceAtLeast(0L),
                        storageTotal = storage.first,
                    )
                }
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "hardware",
            header = tr("Hardware"),
        ) {
            row(key = "manufacturer") {
                DeviceRow(
                    icon = "factory",
                    title = tr("Manufacturer"),
                    value = Build.MANUFACTURER.ifBlank { tr("Unknown") },
                )
            }
            row(key = "brand") {
                DeviceRow(
                    icon = "tag",
                    title = tr("Brand"),
                    value = Build.BRAND.ifBlank { tr("Unknown") },
                )
            }
            row(key = "device") {
                DeviceRow(
                    icon = "smartphone",
                    title = tr("Device"),
                    value = Build.DEVICE.ifBlank { tr("Unknown") },
                )
            }
            row(key = "product") {
                DeviceRow(
                    icon = "package",
                    title = tr("Product"),
                    value = Build.PRODUCT.ifBlank { tr("Unknown") },
                )
            }
            row(key = "board") {
                DeviceRow(
                    icon = "layers",
                    title = tr("Board"),
                    value = Build.BOARD.ifBlank { tr("Unknown") },
                )
            }
            row(key = "hardware") {
                DeviceRow(
                    icon = "component",
                    title = tr("Hardware"),
                    value = Build.HARDWARE.ifBlank { tr("Unknown") },
                )
            }
            if (soc != null) {
                row(key = "soc") {
                    DeviceRow(
                        icon = "cpu",
                        title = tr("SoC"),
                        value = soc,
                    )
                }
            }
            row(key = "abis") {
                DeviceRow(
                    icon = "binary",
                    title = tr("Supported ABIs"),
                    value = Build.SUPPORTED_ABIS.joinToString(", ").ifBlank { tr("Unknown") },
                )
            }
            row(key = "cpu") {
                DeviceRow(
                    icon = "zap",
                    title = tr("CPU cores"),
                    value = Runtime.getRuntime().availableProcessors().toString(),
                )
            }
        }

        mochiListSection(
            colors = glassColors,
            key = "system-info",
            header = tr("System"),
        ) {
            row(key = "android") {
                DeviceRow(
                    icon = "monitor",
                    title = tr("Android version"),
                    value = Build.VERSION.RELEASE.ifBlank { tr("Unknown") },
                )
            }
            row(key = "api") {
                DeviceRow(
                    icon = "hash",
                    title = tr("API level"),
                    value = Build.VERSION.SDK_INT.toString(),
                )
            }
            row(key = "build-id") {
                DeviceRow(
                    icon = "package",
                    title = tr("Build ID"),
                    value = Build.ID.ifBlank { tr("Unknown") },
                )
            }
            row(key = "display") {
                DeviceRow(
                    icon = "monitor",
                    title = tr("Display"),
                    value = displayInfo,
                )
            }
            row(key = "incremental") {
                DeviceRow(
                    icon = "code",
                    title = tr("Incremental"),
                    value = Build.VERSION.INCREMENTAL.ifBlank { tr("Unknown") },
                )
            }
            row(key = "build-type") {
                DeviceRow(
                    icon = "wrench",
                    title = tr("Build type"),
                    value = Build.TYPE.ifBlank { tr("Unknown") },
                )
            }
            row(key = "tags") {
                DeviceRow(
                    icon = "tag",
                    title = tr("Tags"),
                    value = Build.TAGS.ifBlank { tr("Unknown") },
                )
            }
            row(key = "security-patch") {
                DeviceRow(
                    icon = "shield-check",
                    title = tr("Security patch"),
                    value = Build.VERSION.SECURITY_PATCH.ifBlank { tr("Unknown") },
                )
            }
            row(key = "kernel") {
                DeviceRow(
                    icon = "server",
                    title = tr("Kernel"),
                    value = kernel,
                )
            }
            row(key = "build-time") {
                DeviceRow(
                    icon = "calendar",
                    title = tr("Build time"),
                    value = formatDate(Build.TIME),
                )
            }
            row(key = "root-manager") {
                DeviceRow(
                    icon = "shield",
                    title = tr("Root manager"),
                    value = state.root?.manager ?: tr("Unknown"),
                )
            }
            row(key = "selinux") {
                DeviceRow(
                    icon = "lock",
                    title = "SELinux",
                    value = state.root?.selinux ?: tr("Unknown"),
                )
            }
        }

        item(key = "device-bottom") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}

@Composable
private fun DeviceRow(
    icon: String,
    title: String,
    value: String,
) {
    val scheme = MochiTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        MochiLucideIcon(
            icon,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MochiTheme.textStyles.bodyLarge,
                color = scheme.onSurface,
            )
            Text(
                value,
                style = MochiTheme.textStyles.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
                softWrap = true,
            )
        }
    }
}

private val RamGreen = Color(0xFF239A68)
private val RamAmber = Color(0xFFCE912B)
private val RamRed = Color(0xFFD65050)

private fun formatGigabytes(bytes: Long): String {
    if (bytes <= 0L) return "0GB"
    val gb = bytes / 1024.0 / 1024.0 / 1024.0
    return String.format(Locale.US, if (gb < 10f) "%.1fGB" else "%.0fGB", gb)
}

/**
 * A pair of circular gauges: used/total RAM on the left and used/total storage on the right.
 */
@Composable
private fun RamStorageCircles(
    ramAvailable: Long,
    ramTotal: Long,
    storageUsed: Long,
    storageTotal: Long,
    modifier: Modifier = Modifier,
) {
    val ramUsed = (ramTotal - ramAvailable).coerceAtLeast(0L)
    val ramFraction = if (ramTotal > 0L) {
        (ramUsed.toFloat() / ramTotal.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val ramColor = when {
        ramFraction < 0.60f -> RamGreen
        ramFraction < 0.80f -> RamAmber
        else -> RamRed
    }
    val storageFraction = if (storageTotal > 0L) {
        (storageUsed.toFloat() / storageTotal.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val storageColor = when {
        storageFraction < 0.60f -> RamGreen
        storageFraction < 0.80f -> RamAmber
        else -> RamRed
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RamStatCircle(
            label = tr("RAM"),
            value = "${formatGigabytes(ramUsed)}/${formatGigabytes(ramTotal)}",
            fraction = ramFraction,
            color = ramColor,
        )
        RamStatCircle(
            label = tr("Storage"),
            value = "${formatGigabytes(storageUsed)}/${formatGigabytes(storageTotal)}",
            fraction = storageFraction,
            color = storageColor,
        )
    }
}

/** Circular gauge with the `<used>/<total>GB` value inside and the label below. */
@Composable
private fun RamStatCircle(
    label: String,
    value: String,
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val scheme = MochiTheme.colorScheme
    val textStyles = MochiTheme.textStyles
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(96.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 7.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(inset, inset)
                val style = Stroke(width = stroke, cap = StrokeCap.Round)
                drawArc(
                    color = scheme.surfaceVariant,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = style,
                )
                if (fraction > 0f) {
                    drawArc(
                        color = color,
                        startAngle = -90f,
                        sweepAngle = 360f * fraction.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = style,
                    )
                }
            }
            Text(
                text = value,
                style = textStyles.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                color = scheme.onSurface,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = textStyles.footnote,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
