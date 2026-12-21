package com.minosuko.kitsunebox.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

data class CachedGoogleDevices(val devices: List<PixelDevice>, val fetchedAt: Long)

data class CachedGoogleBuild(val build: GooglePifBuild, val fetchedAt: Long)

/**
 * Persistent cache for data fetched from Google: the Pixel device list and the builds resolved
 * for each device/channel. Stored in SharedPreferences as small JSON documents so a restart or
 * an offline launch can still use the last fetched fingerprints.
 */
class PifGoogleCache(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("pif_google_cache", Context.MODE_PRIVATE)

    fun loadDevices(): CachedGoogleDevices? {
        val raw = prefs.getString(KEY_DEVICES, null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val fetchedAt = json.optLong("fetchedAt", 0L)
            val array = json.optJSONArray("items") ?: JSONArray()
            val devices = (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val codename = item.optString("codename")
                val model = item.optString("model")
                if (codename.isBlank() || model.isBlank()) null else PixelDevice(codename, model)
            }
            if (devices.isEmpty()) null else CachedGoogleDevices(devices, fetchedAt)
        }.getOrNull()
    }

    fun saveDevices(devices: List<PixelDevice>, fetchedAt: Long) {
        val array = JSONArray()
        devices.forEach { device ->
            array.put(
                JSONObject()
                    .put("codename", device.codename)
                    .put("model", device.model),
            )
        }
        val json = JSONObject().put("fetchedAt", fetchedAt).put("items", array)
        prefs.edit { putString(KEY_DEVICES, json.toString()) }
    }

    fun loadBuild(codename: String, channel: PifChannel): CachedGoogleBuild? {
        val raw = prefs.getString(buildKey(codename, channel), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val fetchedAt = json.optLong("fetchedAt", 0L)
            val build = GooglePifBuild(
                codename = json.getString("codename"),
                model = json.getString("model"),
                channel = PifChannel.valueOf(json.getString("channel")),
                buildId = json.getString("buildId"),
                incremental = json.getString("incremental"),
                release = json.getString("release"),
                track = json.getString("track"),
                securityPatch = json.getString("securityPatch"),
                fingerprint = json.getString("fingerprint"),
            )
            CachedGoogleBuild(build, fetchedAt)
        }.getOrNull()
    }

    fun saveBuild(build: GooglePifBuild, fetchedAt: Long) {
        val json = JSONObject()
            .put("fetchedAt", fetchedAt)
            .put("codename", build.codename)
            .put("model", build.model)
            .put("channel", build.channel.name)
            .put("buildId", build.buildId)
            .put("incremental", build.incremental)
            .put("release", build.release)
            .put("track", build.track)
            .put("securityPatch", build.securityPatch)
            .put("fingerprint", build.fingerprint)
        prefs.edit { putString(buildKey(build.codename, build.channel), json.toString()) }
    }

    /** Removes every cached device list and build; they are re-fetched from Google when needed. */
    fun clear() {
        prefs.edit { clear() }
    }

    /** Number of cached keys (device list + builds); 0 when empty. */
    fun entryCount(): Int = prefs.all.size

    private fun buildKey(codename: String, channel: PifChannel) = "build_${codename}_${channel.name}"

    companion object {
        /** Fetched builds are reused for a day; the Fetch from Google button forces a refresh. */
        const val BUILD_TTL_MS = 24L * 60 * 60 * 1000
        /** The Pixel device list changes rarely, so it stays fresh for a week. */
        const val DEVICES_TTL_MS = 7L * 24 * 60 * 60 * 1000
        private const val KEY_DEVICES = "devices"
    }
}
