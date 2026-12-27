package com.minosuko.kitsunebox.data

import android.content.Context
import androidx.core.content.edit
import com.minosuko.kitsunebox.core.ModuleFamily

enum class DarkMode { SYSTEM, LIGHT, DARK }
enum class AppearanceStyle { MOCHI, NOTHING, IOS }
enum class PaletteAlgorithm { TONAL, EXPRESSIVE, VIBRANT, NEUTRAL }
enum class TopBarStyle { GRADIENT_BLUR, FROSTED, SOLID_FADE, TRANSLUCENT_FADE }

/** User-tunable options, persisted in SharedPreferences. */
data class AppSettings(
    val darkMode: DarkMode = DarkMode.SYSTEM,
    /** Pure-black (AMOLED) background while dark mode is active. */
    val amoledDark: Boolean = false,
    val monet: Boolean = true,
    /** ARGB seed colour; null keeps the library default (matcha green). */
    val keyColor: Long? = null,
    val predictiveBack: Boolean = true,
    val swipeTabs: Boolean = false,
    val autoCheckRoot: Boolean = true,
    /** On every cold start, check GitHub for the latest Release and prompt when a newer build exists. */
    val autoCheckUpdate: Boolean = true,
    /** Show the three-green badge on keybox rows. */
    val showGreenBadge: Boolean = true,
    val showArchivedByDefault: Boolean = false,
    /** Last confirmed keybox.xml path; reused on the next launch instead of asking again. */
    val savedTarget: String? = null,
    /** Last module family auto-selected as active; only used to notify when the family changes. */
    val lastRunningFamily: ModuleFamily? = null,
    /** How many `.bak` files the backup centre keeps when pruning. */
    val keepBackups: Int = 5,
    /** Ask for the device credential (PIN / pattern / biometric) right before writing. */
    val requireCredential: Boolean = false,
    /**
     * Re-enable the keep-alive accessibility service automatically after a reboot, provided root
     * is granted. Restoring it manually after every reboot is easy to forget; disabling this stops
     * the app from touching system settings on its own.
     */
    val autoRestoreAccessibility: Boolean = true,
    /** Block screenshots / recents thumbnail (FLAG_SECURE): prevents keybox content leaking. */
    val secureScreen: Boolean = false,
    /** Whether the attestation page shows the certificate chain and attestation details. */
    val attestationShowDetails: Boolean = true,
    /** Attestation timeout in seconds; Keystore on some devices may hang. */
    val attestationTimeoutSec: Int = 10,
    /** Text scaling factor, multiplied by the system fontScale; 1f is standard. */
    val textScale: Float = 1f,
    /** Use liquid-glass material for the bottom navigation bar (mochi glass branch). */
    val liquidGlass: Boolean = false,
    /** Let the bottom navigation bar float above the bottom edge instead of sitting flush. */
    val floatingBottomBar: Boolean = true,
    /** Liquid-glass power-saving mode: keep only blur and tint, disable refraction, dispersion and optical edges. */
    val glassBlurOnly: Boolean = false,
    /** Ids of the enabled index sources (see [com.minosuko.kitsunebox.core.ModuleCatalogStore.INDEX_SOURCES]); empty means the bundled copy only. */
    val catalogSources: Set<String> = emptySet(),
    /** Module ids installed this boot session that still need a reboot to become active. */
    val awaitingRebootIds: Set<String> = emptySet(),
    /** Boot id the [awaitingRebootIds] set was recorded under; a mismatch clears the set after a reboot. */
    val awaitingRebootBootId: String = "",
    /** Module ids seen at the last scan; used to detect newly-installed modules regardless of install path. */
    val knownModuleIds: Set<String> = emptySet(),
    /** Draw a background image behind the interface (the bundled Kitsune.jpg or a user-picked one). */
    val customBackground: Boolean = true,
    /** Keybox auto-update: refresh the module's keybox.xml from the selected sources. */
    val keyboxAutoUpdate: Boolean = false,
    /** Primary keybox source id: "rkp" (RKP-rooted first) / "evoker" / "kowx712". */
    val keyboxPrimarySource: String = "rkp",
    /** Fallback source id; used when the primary yields nothing usable. */
    val keyboxFallbackSource: String = "evoker",
    /** Whether a successful device RKP self-sign automatically overwrites the current target. */
    val rkpAutoOverwrite: Boolean = false,
    /** Epoch ms of the last keybox auto-update attempt; drives the 24h TTL. */
    val keyboxAutoUpdatedAt: Long = 0L,
    /** Absolute path of the user-picked background image; null uses the bundled stock image. */
    val backgroundPath: String? = null,
    /** Gradient scrim over the background image so content stays readable; on by default. */
    val backgroundGradient: Boolean = true,
    /** Open-card transition speed multiplier; 1f is the default, larger values are faster. */
    val openCardAnimSpeed: Float = 1f,
    /** Whether the PIF fingerprint picker is using the custom fingerprint instead of a Pixel build. */
    val pifCustomSelected: Boolean = false,
    val appearanceStyle: AppearanceStyle = AppearanceStyle.MOCHI,
    val paletteAlgorithm: PaletteAlgorithm = PaletteAlgorithm.TONAL,
    val topBarStyle: TopBarStyle = TopBarStyle.GRADIENT_BLUR,
    val serifTitles: Boolean = false,
    val legacyFullLiquidGlass: Boolean = false,
    val powerSaver: Boolean = false,
    val reduceMotion: Boolean = false,
    val scrollBlur: Boolean = false,
)

/** The current kernel boot id; changes on every reboot. Used to expire "awaiting reboot" markers. */
fun currentBootId(): String = runCatching {
    java.io.File("/proc/sys/kernel/random/boot_id").readText().trim()
}.getOrDefault("unknown")

class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("kitsunebox_settings", Context.MODE_PRIVATE)

    /**
     * Reads only the dark-mode setting — a fast single-key lookup used before Compose starts so the
     * window theme (and with it the very first frame) matches the persisted dark mode.
     */
    fun peekDarkMode(): DarkMode = runCatching {
        DarkMode.valueOf(prefs.getString(KEY_DARK_MODE, DarkMode.SYSTEM.name) ?: DarkMode.SYSTEM.name)
    }.getOrDefault(DarkMode.SYSTEM)

    /**
     * Reads only the AMOLED flag - paired with [peekDarkMode] so the pre-Compose window
     * background can go pure black before the very first frame.
     */
    fun peekAmoledDark(): Boolean = runCatching {
        prefs.getBoolean(KEY_AMOLED, false)
    }.getOrDefault(false)

    fun load(): AppSettings = AppSettings(
        darkMode = runCatching {
            DarkMode.valueOf(prefs.getString(KEY_DARK_MODE, DarkMode.SYSTEM.name) ?: DarkMode.SYSTEM.name)
        }.getOrDefault(DarkMode.SYSTEM),
        amoledDark = prefs.getBoolean(KEY_AMOLED, false),
        monet = prefs.getBoolean(KEY_MONET, true),
        keyColor = prefs.getLong(KEY_COLOR, 0L).takeIf { it != 0L },
        predictiveBack = prefs.getBoolean(KEY_PREDICTIVE, true),
        swipeTabs = prefs.getBoolean(KEY_SWIPE_TABS, false),
        autoCheckRoot = prefs.getBoolean(KEY_AUTO_ROOT, true),
        autoCheckUpdate = prefs.getBoolean(KEY_AUTO_UPDATE, true),
        showGreenBadge = prefs.getBoolean(KEY_GREEN_BADGE, true),
        showArchivedByDefault = prefs.getBoolean(KEY_ARCHIVED, false),
        savedTarget = prefs.getString(KEY_TARGET, null)?.takeIf { it.isNotBlank() },
        lastRunningFamily = runCatching {
            val name = prefs.getString(KEY_LAST_RUNNING_FAMILY, null)
            ModuleFamily.entries.firstOrNull { it.name == name }
        }.getOrNull(),
        keepBackups = prefs.getInt(KEY_KEEP_BACKUPS, 5).coerceIn(1, 50),
        requireCredential = prefs.getBoolean(KEY_REQUIRE_CREDENTIAL, false),
        autoRestoreAccessibility = prefs.getBoolean(KEY_AUTO_ACCESSIBILITY, true),
        secureScreen = prefs.getBoolean(KEY_SECURE_SCREEN, false),
        attestationShowDetails = prefs.getBoolean(KEY_ATTEST_DETAILS, true),
        attestationTimeoutSec = prefs.getInt(KEY_ATTEST_TIMEOUT, 10).coerceIn(5, 30),
        textScale = prefs.getFloat(KEY_TEXT_SCALE, 1f).coerceIn(0.7f, 1.5f),
        liquidGlass = prefs.getBoolean(KEY_LIQUID_GLASS, false),
        floatingBottomBar = prefs.getBoolean(KEY_FLOATING_BOTTOM_BAR, true),
        glassBlurOnly = prefs.getBoolean(KEY_GLASS_BLUR_ONLY, false),
        appearanceStyle = enumPref(KEY_APPEARANCE_STYLE, AppearanceStyle.MOCHI),
        paletteAlgorithm = enumPref(KEY_PALETTE_ALGORITHM, PaletteAlgorithm.TONAL),
        topBarStyle = enumPref(KEY_TOP_BAR_STYLE, TopBarStyle.GRADIENT_BLUR),
        serifTitles = prefs.getBoolean(KEY_SERIF_TITLES, false),
        legacyFullLiquidGlass = prefs.getBoolean(KEY_LEGACY_GLASS, false),
        powerSaver = prefs.getBoolean(KEY_POWER_SAVER, false),
        reduceMotion = prefs.getBoolean(KEY_REDUCE_MOTION, false),
        scrollBlur = prefs.getBoolean(KEY_SCROLL_BLUR, false),
        catalogSources = prefs.getString(KEY_CATALOG_SOURCES, null)
            ?.split(',')
            ?.mapTo(linkedSetOf()) { it.trim() }
            ?.filterTo(linkedSetOf()) { it.isNotBlank() }
            ?: emptySet(),
        awaitingRebootIds = prefs.getString(KEY_AWAITING_REBOOT_IDS, null)
            ?.split(',')
            ?.mapTo(linkedSetOf()) { it.trim() }
            ?.filterTo(linkedSetOf()) { it.isNotBlank() }
            ?: emptySet(),
        awaitingRebootBootId = prefs.getString(KEY_AWAITING_REBOOT_BOOT_ID, "") ?: "",
        knownModuleIds = prefs.getString(KEY_KNOWN_MODULE_IDS, null)
            ?.split(',')
            ?.mapTo(linkedSetOf()) { it.trim() }
            ?.filterTo(linkedSetOf()) { it.isNotBlank() }
            ?: emptySet(),
        customBackground = prefs.getBoolean(KEY_CUSTOM_BACKGROUND, true),
        backgroundPath = prefs.getString(KEY_BACKGROUND_PATH, null)?.takeIf { it.isNotBlank() },
        backgroundGradient = prefs.getBoolean(KEY_BACKGROUND_GRADIENT, true),
        openCardAnimSpeed = prefs.getFloat(KEY_OPEN_CARD_ANIM_SPEED, 1f).coerceIn(0.5f, 2f),
        pifCustomSelected = prefs.getBoolean(KEY_PIF_CUSTOM_SELECTED, false),
        keyboxAutoUpdate = prefs.getBoolean(KEY_KB_AUTO_UPDATE, false),
        keyboxPrimarySource = prefs.getString(KEY_KB_PRIMARY, "rkp")?.ifBlank { "rkp" } ?: "rkp",
        keyboxFallbackSource = prefs.getString(KEY_KB_FALLBACK, "evoker")?.ifBlank { "evoker" } ?: "evoker",
        rkpAutoOverwrite = prefs.getBoolean(KEY_RKP_AUTO_OVERWRITE, false),
        keyboxAutoUpdatedAt = prefs.getLong(KEY_KB_AUTO_AT, 0L),
    ).also {
        // The old seed/token/signing-keybox RKP workbench is gone; drop its stored secrets.
        if (prefs.contains(KEY_RKP_SEED) || prefs.contains(KEY_RKP_TOKEN) || prefs.contains(KEY_RKP_SIGNING)) {
            prefs.edit {
                remove(KEY_RKP_SEED)
                remove(KEY_RKP_TOKEN)
                remove(KEY_RKP_SIGNING)
            }
        }
    }

    fun save(settings: AppSettings) {
        prefs.edit {
            putString(KEY_DARK_MODE, settings.darkMode.name)
            putBoolean(KEY_AMOLED, settings.amoledDark)
            putBoolean(KEY_MONET, settings.monet)
            putLong(KEY_COLOR, settings.keyColor ?: 0L)
            putBoolean(KEY_PREDICTIVE, settings.predictiveBack)
            putBoolean(KEY_SWIPE_TABS, settings.swipeTabs)
            putBoolean(KEY_AUTO_ROOT, settings.autoCheckRoot)
            putBoolean(KEY_AUTO_UPDATE, settings.autoCheckUpdate)
            putBoolean(KEY_GREEN_BADGE, settings.showGreenBadge)
            putBoolean(KEY_ARCHIVED, settings.showArchivedByDefault)
            putString(KEY_TARGET, settings.savedTarget)
            putString(KEY_LAST_RUNNING_FAMILY, settings.lastRunningFamily?.name)
            putInt(KEY_KEEP_BACKUPS, settings.keepBackups)
            putBoolean(KEY_REQUIRE_CREDENTIAL, settings.requireCredential)
            putBoolean(KEY_AUTO_ACCESSIBILITY, settings.autoRestoreAccessibility)
            putBoolean(KEY_SECURE_SCREEN, settings.secureScreen)
            putBoolean(KEY_ATTEST_DETAILS, settings.attestationShowDetails)
            putInt(KEY_ATTEST_TIMEOUT, settings.attestationTimeoutSec)
            putFloat(KEY_TEXT_SCALE, settings.textScale)
            putBoolean(KEY_LIQUID_GLASS, settings.liquidGlass)
            putBoolean(KEY_FLOATING_BOTTOM_BAR, settings.floatingBottomBar)
            putBoolean(KEY_GLASS_BLUR_ONLY, settings.glassBlurOnly)
            putString(KEY_APPEARANCE_STYLE, settings.appearanceStyle.name)
            putString(KEY_PALETTE_ALGORITHM, settings.paletteAlgorithm.name)
            putString(KEY_TOP_BAR_STYLE, settings.topBarStyle.name)
            putBoolean(KEY_SERIF_TITLES, settings.serifTitles)
            putBoolean(KEY_LEGACY_GLASS, settings.legacyFullLiquidGlass)
            putBoolean(KEY_POWER_SAVER, settings.powerSaver)
            putBoolean(KEY_REDUCE_MOTION, settings.reduceMotion)
            putBoolean(KEY_SCROLL_BLUR, settings.scrollBlur)
            putString(KEY_CATALOG_SOURCES, settings.catalogSources.sorted().joinToString(","))
            putString(KEY_AWAITING_REBOOT_IDS, settings.awaitingRebootIds.sorted().joinToString(","))
            putString(KEY_AWAITING_REBOOT_BOOT_ID, settings.awaitingRebootBootId)
            putString(KEY_KNOWN_MODULE_IDS, settings.knownModuleIds.sorted().joinToString(","))
            putBoolean(KEY_CUSTOM_BACKGROUND, settings.customBackground)
            putString(KEY_BACKGROUND_PATH, settings.backgroundPath)
            putBoolean(KEY_BACKGROUND_GRADIENT, settings.backgroundGradient)
            putFloat(KEY_OPEN_CARD_ANIM_SPEED, settings.openCardAnimSpeed)
            putBoolean(KEY_PIF_CUSTOM_SELECTED, settings.pifCustomSelected)
            putBoolean(KEY_KB_AUTO_UPDATE, settings.keyboxAutoUpdate)
            putString(KEY_KB_PRIMARY, settings.keyboxPrimarySource)
            putString(KEY_KB_FALLBACK, settings.keyboxFallbackSource)
            putBoolean(KEY_RKP_AUTO_OVERWRITE, settings.rkpAutoOverwrite)
            putLong(KEY_KB_AUTO_AT, settings.keyboxAutoUpdatedAt)
        }
    }

    private inline fun <reified T : Enum<T>> enumPref(key: String, fallback: T): T {
        val value = prefs.getString(key, null)
        return enumValues<T>().firstOrNull { it.name == value } ?: fallback
    }

    private companion object {
        const val KEY_APPEARANCE_STYLE = "appearance_style"
        const val KEY_PALETTE_ALGORITHM = "palette_algorithm"
        const val KEY_TOP_BAR_STYLE = "top_bar_style"
        const val KEY_SERIF_TITLES = "serif_titles"
        const val KEY_LEGACY_GLASS = "legacy_full_liquid_glass"
        const val KEY_POWER_SAVER = "appearance_power_saver"
        const val KEY_REDUCE_MOTION = "reduce_motion"
        const val KEY_SCROLL_BLUR = "scroll_blur"
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_AMOLED = "amoled_dark"
        const val KEY_MONET = "monet"
        const val KEY_COLOR = "key_color"
        const val KEY_PREDICTIVE = "predictive_back"
        const val KEY_SWIPE_TABS = "swipe_tabs"
        const val KEY_AUTO_ROOT = "auto_check_root"
        const val KEY_AUTO_UPDATE = "auto_check_update"
        const val KEY_GREEN_BADGE = "show_green_badge"
        const val KEY_ARCHIVED = "show_archived"
        const val KEY_TARGET = "saved_target"
        const val KEY_LAST_RUNNING_FAMILY = "last_running_family"
        const val KEY_KEEP_BACKUPS = "keep_backups"
        const val KEY_REQUIRE_CREDENTIAL = "require_credential"
        const val KEY_AUTO_ACCESSIBILITY = "auto_restore_accessibility"
        const val KEY_SECURE_SCREEN = "secure_screen"
        const val KEY_ATTEST_DETAILS = "attestation_show_details"
        const val KEY_ATTEST_TIMEOUT = "attestation_timeout_sec"
        const val KEY_TEXT_SCALE = "text_scale"
        const val KEY_LIQUID_GLASS = "liquid_glass"
        const val KEY_FLOATING_BOTTOM_BAR = "floating_bottom_bar"
        const val KEY_GLASS_BLUR_ONLY = "glass_blur_only"
        const val KEY_CATALOG_SOURCES = "catalog_sources"
        const val KEY_AWAITING_REBOOT_IDS = "awaiting_reboot_ids"
        const val KEY_AWAITING_REBOOT_BOOT_ID = "awaiting_reboot_boot_id"
        const val KEY_KNOWN_MODULE_IDS = "known_module_ids"
        const val KEY_CUSTOM_BACKGROUND = "custom_background"
        const val KEY_BACKGROUND_PATH = "background_path"
        const val KEY_BACKGROUND_GRADIENT = "background_gradient"
        const val KEY_OPEN_CARD_ANIM_SPEED = "open_card_anim_speed"
        const val KEY_PIF_CUSTOM_SELECTED = "pif_custom_selected"
        const val KEY_KB_AUTO_UPDATE = "keybox_auto_update"
        const val KEY_KB_PRIMARY = "keybox_primary_source"
        const val KEY_KB_FALLBACK = "keybox_fallback_source"
        const val KEY_RKP_AUTO_OVERWRITE = "rkp_auto_overwrite"
        // Legacy seed/token/signing-keybox keys: only referenced to purge old stored values.
        const val KEY_RKP_SEED = "rkp_seed"
        const val KEY_RKP_TOKEN = "rkp_token"
        const val KEY_RKP_SIGNING = "rkp_signing_keybox_path"
        const val KEY_KB_AUTO_AT = "keybox_auto_updated_at"
    }
}

/** Seed colours offered in settings. Value is ARGB. */
val SeedColors: List<Pair<String, Long>> = listOf(
    "Matcha" to 0xFF4C6B52,
    "Ocean" to 0xFF31628D,
    "Indigo" to 0xFF61558F,
    "Terracotta" to 0xFF8A5A32,
    "Crimson" to 0xFF8E4A5B,
    "Teal" to 0xFF14796E,
    "Mint" to 0xFF3A8A6C,
    "Sky blue" to 0xFF2876A8,
    "Lavender" to 0xFF8264A1,
    "Rose" to 0xFFA74973,
    "Amber" to 0xFF986627,
    "Graphite" to 0xFF5B6270,
)
