package com.minosuko.kitsunebox.i18n

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.core.content.edit
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** The language selected in the app. [SYSTEM] follows the device locale. */
enum class AppLanguage { SYSTEM, ENGLISH, CHINESE, TRADITIONAL_CHINESE, VIETNAMESE, SPANISH }

/**
 * Tiny in-app translation layer.
 *
 * The English source text is used as the translation key. Each supported language has its own
 * table ([EnStrings], [ZhTwStrings], [ViStrings], [EsStrings]); [translate] looks the key up in
 * the active table and falls back to English, then to the key itself. Interpolated strings use
 * `{0}`, `{1}`, … placeholders and the matching arguments.
 */
object I18n {

    private const val PREFS = "kitsunebox_i18n"
    private const val KEY_LANGUAGE = "language"

    private var appContext: Context? = null

    var language by mutableStateOf(AppLanguage.SYSTEM)
        private set

    /**
     * Bumped whenever the effective language changes. [tr] reads this snapshot state, which makes
     * every composable that called [tr] recompose immediately after a language switch.
     */
    var revision by mutableIntStateOf(0)
        private set

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        val saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, AppLanguage.SYSTEM.name)
        language = runCatching { AppLanguage.valueOf(saved ?: AppLanguage.SYSTEM.name) }
            .getOrDefault(AppLanguage.SYSTEM)
        revision++
    }

    fun setLanguage(context: Context, value: AppLanguage) {
        language = value
        revision++
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putString(KEY_LANGUAGE, value.name) }
    }

    /** Called from Application.onConfigurationChanged so SYSTEM mode follows a locale change. */
    fun onSystemLocaleChanged() {
        if (language == AppLanguage.SYSTEM) revision++
    }

    /** The language the UI is currently rendered in; resolves [SYSTEM] against the device locale. */
    fun effectiveLanguage(): AppLanguage = when (language) {
        AppLanguage.SYSTEM -> systemLanguage()
        else -> language
    }

    private fun systemLanguage(): AppLanguage {
        val locale = appContext?.resources?.configuration?.locales?.get(0)
            ?: Locale.getDefault()
        return when (locale.language) {
            "zh" -> when (locale.country.uppercase()) {
                "TW", "HK", "MO" -> AppLanguage.TRADITIONAL_CHINESE
                else -> AppLanguage.CHINESE
            }
            "vi" -> AppLanguage.VIETNAMESE
            "es" -> AppLanguage.SPANISH
            else -> AppLanguage.ENGLISH
        }
    }

    fun translate(key: String, args: Array<out Any?>): String {
        val template = lookup(key) ?: return format(key, args)
        return format(template, args)
    }

    /**
     * Lookup order: active language table → English → null (the English key is shown).
     * For Traditional Chinese a missing entry falls through to the simplified key, which stays
     * readable, instead of jumping to English.
     */
    private fun lookup(key: String): String? = when (effectiveLanguage()) {
        AppLanguage.ENGLISH -> EnStrings.map[key]
        AppLanguage.TRADITIONAL_CHINESE -> ZhTwStrings.map[key]
        AppLanguage.VIETNAMESE -> ViStrings.map[key] ?: EnStrings.map[key]
        AppLanguage.SPANISH -> EsStrings.map[key] ?: EnStrings.map[key]
        // Simplified Chinese: translated from the English key via the dedicated Chinese table.
        else -> ZhCnStrings.map[key]
    }

    private fun format(template: String, args: Array<out Any?>): String {
        if (args.isEmpty()) return template
        var out = template
        args.forEachIndexed { index, arg ->
            out = out.replace("{$index}", arg?.toString() ?: "")
        }
        return out
    }
}

/**
 * Translates [key] into the current app language.
 *
 * Reading [I18n.revision] inside this function registers a snapshot read, so Compose automatically
 * recomposes callers when the user switches language. Keys with no translation are returned as-is,
 * which keeps the English source text working even before a translation is added.
 */
fun tr(key: String, vararg args: Any?): String {
    I18n.revision
    return I18n.translate(key, args)
}
