package com.minosuko.kitsunebox.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persisted status of the last keybox update attempt. Kept in a dedicated preference file so the
 * background JobService can record its result without racing with full app-settings saves.
 */
object KeyboxUpdateStore {

    data class Status(
        val lastAttemptAt: Long = 0L,
        val lastOk: Boolean? = null,
        val lastResult: String? = null,
    )

    private const val PREFS_NAME = "kitsunebox_keybox_update"
    private const val KEY_AT = "last_attempt_at"
    private const val KEY_OK = "last_ok"
    private const val KEY_RESULT = "last_result"
    private const val LEGACY_SETTINGS_PREFS = "kitsunebox_settings"
    private const val LEGACY_KEY_AT = "keybox_auto_updated_at"

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    /** Loads persisted status; migrates the legacy timestamp from app settings once. */
    fun init(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var at = prefs.getLong(KEY_AT, 0L)
        if (at == 0L) {
            val legacy = app.getSharedPreferences(LEGACY_SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getLong(LEGACY_KEY_AT, 0L)
            if (legacy > 0L) {
                at = legacy
                prefs.edit { putLong(KEY_AT, legacy) }
            }
        }
        _status.value = Status(
            lastAttemptAt = at,
            lastOk = if (prefs.contains(KEY_OK)) prefs.getBoolean(KEY_OK, false) else null,
            lastResult = prefs.getString(KEY_RESULT, null)?.takeIf { it.isNotBlank() },
        )
    }

    /** Records a completed update attempt and publishes it to the in-process UI. */
    fun record(context: Context, at: Long, ok: Boolean, result: String) {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putLong(KEY_AT, at)
            putBoolean(KEY_OK, ok)
            putString(KEY_RESULT, result)
        }
        _status.value = Status(lastAttemptAt = at, lastOk = ok, lastResult = result)
    }
}
