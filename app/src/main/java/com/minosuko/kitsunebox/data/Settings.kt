package com.minosuko.kitsunebox.data

import android.content.Context

enum class DarkMode { SYSTEM, LIGHT, DARK }

/** User-tunable options, persisted in SharedPreferences. */
data class AppSettings(
    val darkMode: DarkMode = DarkMode.SYSTEM,
    /** Pure-black (AMOLED) background while dark mode is active. */
    val amoledDark: Boolean = false,
    val monet: Boolean = true,
    /** ARGB seed colour; null keeps the library default (matcha green). */
    val keyColor: Long? = null,
    val predictiveBack: Boolean = true,
    val autoCheckRoot: Boolean = true,
    /** Show the three-green badge on keybox rows. */
    val showGreenBadge: Boolean = true,
    val showArchivedByDefault: Boolean = false,
    /** Last confirmed keybox.xml path; reused on the next launch instead of asking again. */
    val savedTarget: String? = null,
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
    /** Absolute path of the user-picked background image; null uses the bundled stock image. */
    val backgroundPath: String? = null,
    /** Gradient scrim over the background image so content stays readable; on by default. */
    val backgroundGradient: Boolean = true,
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

    fun load(): AppSettings = AppSettings(
        darkMode = runCatching {
            DarkMode.valueOf(prefs.getString(KEY_DARK_MODE, DarkMode.SYSTEM.name) ?: DarkMode.SYSTEM.name)
        }.getOrDefault(DarkMode.SYSTEM),
        amoledDark = prefs.getBoolean(KEY_AMOLED, false),
        monet = prefs.getBoolean(KEY_MONET, true),
        keyColor = prefs.getLong(KEY_COLOR, 0L).takeIf { it != 0L },
        predictiveBack = prefs.getBoolean(KEY_PREDICTIVE, true),
        autoCheckRoot = prefs.getBoolean(KEY_AUTO_ROOT, true),
        showGreenBadge = prefs.getBoolean(KEY_GREEN_BADGE, true),
        showArchivedByDefault = prefs.getBoolean(KEY_ARCHIVED, false),
        savedTarget = prefs.getString(KEY_TARGET, null)?.takeIf { it.isNotBlank() },
        keepBackups = prefs.getInt(KEY_KEEP_BACKUPS, 5).coerceIn(1, 50),
        requireCredential = prefs.getBoolean(KEY_REQUIRE_CREDENTIAL, false),
        autoRestoreAccessibility = prefs.getBoolean(KEY_AUTO_ACCESSIBILITY, true),
        secureScreen = prefs.getBoolean(KEY_SECURE_SCREEN, false),
        attestationShowDetails = prefs.getBoolean(KEY_ATTEST_DETAILS, true),
        attestationTimeoutSec = prefs.getInt(KEY_ATTEST_TIMEOUT, 10).coerceIn(5, 30),
        textScale = prefs.getFloat(KEY_TEXT_SCALE, 1f).coerceIn(0.7f, 1.5f),
        liquidGlass = prefs.getBoolean(KEY_LIQUID_GLASS, false),
        glassBlurOnly = prefs.getBoolean(KEY_GLASS_BLUR_ONLY, false),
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
    )

    fun save(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_DARK_MODE, settings.darkMode.name)
            .putBoolean(KEY_AMOLED, settings.amoledDark)
            .putBoolean(KEY_MONET, settings.monet)
            .putLong(KEY_COLOR, settings.keyColor ?: 0L)
            .putBoolean(KEY_PREDICTIVE, settings.predictiveBack)
            .putBoolean(KEY_AUTO_ROOT, settings.autoCheckRoot)
            .putBoolean(KEY_GREEN_BADGE, settings.showGreenBadge)
            .putBoolean(KEY_ARCHIVED, settings.showArchivedByDefault)
            .putString(KEY_TARGET, settings.savedTarget)
            .putInt(KEY_KEEP_BACKUPS, settings.keepBackups)
            .putBoolean(KEY_REQUIRE_CREDENTIAL, settings.requireCredential)
            .putBoolean(KEY_AUTO_ACCESSIBILITY, settings.autoRestoreAccessibility)
            .putBoolean(KEY_SECURE_SCREEN, settings.secureScreen)
            .putBoolean(KEY_ATTEST_DETAILS, settings.attestationShowDetails)
            .putInt(KEY_ATTEST_TIMEOUT, settings.attestationTimeoutSec)
            .putFloat(KEY_TEXT_SCALE, settings.textScale)
            .putBoolean(KEY_LIQUID_GLASS, settings.liquidGlass)
            .putBoolean(KEY_GLASS_BLUR_ONLY, settings.glassBlurOnly)
            .putString(KEY_CATALOG_SOURCES, settings.catalogSources.sorted().joinToString(","))
            .putString(KEY_AWAITING_REBOOT_IDS, settings.awaitingRebootIds.sorted().joinToString(","))
            .putString(KEY_AWAITING_REBOOT_BOOT_ID, settings.awaitingRebootBootId)
            .putString(KEY_KNOWN_MODULE_IDS, settings.knownModuleIds.sorted().joinToString(","))
            .putBoolean(KEY_CUSTOM_BACKGROUND, settings.customBackground)
            .putString(KEY_BACKGROUND_PATH, settings.backgroundPath)
            .putBoolean(KEY_BACKGROUND_GRADIENT, settings.backgroundGradient)
            .apply()
    }

    private companion object {
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_AMOLED = "amoled_dark"
        const val KEY_MONET = "monet"
        const val KEY_COLOR = "key_color"
        const val KEY_PREDICTIVE = "predictive_back"
        const val KEY_AUTO_ROOT = "auto_check_root"
        const val KEY_GREEN_BADGE = "show_green_badge"
        const val KEY_ARCHIVED = "show_archived"
        const val KEY_TARGET = "saved_target"
        const val KEY_KEEP_BACKUPS = "keep_backups"
        const val KEY_REQUIRE_CREDENTIAL = "require_credential"
        const val KEY_AUTO_ACCESSIBILITY = "auto_restore_accessibility"
        const val KEY_SECURE_SCREEN = "secure_screen"
        const val KEY_ATTEST_DETAILS = "attestation_show_details"
        const val KEY_ATTEST_TIMEOUT = "attestation_timeout_sec"
        const val KEY_TEXT_SCALE = "text_scale"
        const val KEY_LIQUID_GLASS = "liquid_glass"
        const val KEY_GLASS_BLUR_ONLY = "glass_blur_only"
        const val KEY_CATALOG_SOURCES = "catalog_sources"
        const val KEY_AWAITING_REBOOT_IDS = "awaiting_reboot_ids"
        const val KEY_AWAITING_REBOOT_BOOT_ID = "awaiting_reboot_boot_id"
        const val KEY_KNOWN_MODULE_IDS = "known_module_ids"
        const val KEY_CUSTOM_BACKGROUND = "custom_background"
        const val KEY_BACKGROUND_PATH = "background_path"
        const val KEY_BACKGROUND_GRADIENT = "background_gradient"
    }
}

/** Seed colours offered in settings. Value is ARGB. */
val SeedColors: List<Pair<String, Long>> = listOf(
    "Matcha" to 0xFF4C6B52,
    "Ocean" to 0xFF31628D,
    "Indigo" to 0xFF61558F,
    "Terracotta" to 0xFF8A5A32,
    "Crimson" to 0xFF8E4A5B,
)
