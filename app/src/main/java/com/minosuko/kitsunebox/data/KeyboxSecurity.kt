package com.minosuko.kitsunebox.data

import android.content.Context
import androidx.core.content.edit
import com.minosuko.kitsunebox.core.KeyboxSecurityLevel
import org.json.JSONObject

/** Security-level parse result for one list entry; [fingerprint] changes invalidate the local cache. */
data class KeyboxSecurityRecord(val fingerprint: String, val level: KeyboxSecurityLevel?)

/**
 * Identifies the exact keybox revision this result belongs to using file name, content SHA,
 * update time and download URL.
 */
fun keyboxSecurityFingerprint(item: KeyboxItem): String = listOf(
    item.sourceId,
    item.name,
    item.sha256.orEmpty(),
    item.updatedAt?.toString().orEmpty(),
    item.downloadUrl.orEmpty(),
).joinToString("|")

/**
 * Local cache for list security levels.
 *
 * Only successful parses are stored (including "unrecognized"); network failures do not write.
 * The next library visit can show the cached level immediately. Security level is display
 * metadata derived from the certificate O; it is not a local attestation verdict.
 */
object KeyboxSecurityStore {
    private const val PREFS = "kitsunebox_keybox_security"
    private const val KEY_VALUES = "values"
    private const val VERSION = 1
    private const val UNKNOWN_LEVEL = "UNKNOWN"

    @Synchronized
    fun load(context: Context): Map<String, KeyboxSecurityRecord> = runCatching {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VALUES, null) ?: return@runCatching emptyMap<String, KeyboxSecurityRecord>()
        val root = JSONObject(raw)
        if (root.optInt("version") != VERSION) return@runCatching emptyMap<String, KeyboxSecurityRecord>()
        val values = root.optJSONObject("entries") ?: return@runCatching emptyMap<String, KeyboxSecurityRecord>()
        buildMap {
            for (key in values.keys()) {
                val record = values.optJSONObject(key) ?: continue
                val fingerprint = record.optString("fingerprint").takeIf { it.isNotBlank() } ?: continue
                val level = when (record.optString("level")) {
                    KeyboxSecurityLevel.TEE.name -> KeyboxSecurityLevel.TEE
                    KeyboxSecurityLevel.STRONGBOX.name -> KeyboxSecurityLevel.STRONGBOX
                    UNKNOWN_LEVEL -> null
                    else -> continue
                }
                put(key, KeyboxSecurityRecord(fingerprint, level))
            }
        }
    }.getOrDefault(emptyMap())

    @Synchronized
    fun update(context: Context, key: String, record: KeyboxSecurityRecord) {
        runCatching {
            val current = load(context).toMutableMap()
            current[key] = record
            val entries = JSONObject()
            current.forEach { (k, value) ->
                entries.put(
                    k,
                    JSONObject()
                        .put("fingerprint", value.fingerprint)
                        .put("level", value.level?.name ?: UNKNOWN_LEVEL),
                )
            }
            val root = JSONObject().put("version", VERSION).put("entries", entries)
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit { putString(KEY_VALUES, root.toString()) }
        }
    }
}
