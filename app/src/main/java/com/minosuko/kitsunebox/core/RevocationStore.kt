package com.minosuko.kitsunebox.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr

/**
 * Local cache of Google's official revocation list (`https://android.googleapis.com/attestation/status`).
 *
 * Policy:
 * - Cache first: if a cache exists it is used immediately for the check, so detection is not slowed by networking;
 * - On a fresh install / cleared data with no cache, use the Google snapshot bundled in the APK;
 *   the first check does not have to wait for networking, and the bundled snapshot also prompts for
 *   an update once it is older than 24 hours;
 * - After 24 hours it is treated as stale; the page prompts to "fetch the latest revocation list", but does not block viewing the conclusion;
 * - The user can manually "fetch the latest revocation list" from settings or the attestation page; on failure the existing cache is kept;
 * - Refresh the bundled snapshot with `tools/revocation/update_bundled.py` before cutting a release.
 */
object RevocationStore {

    private const val STATUS_URL = "https://android.googleapis.com/attestation/status"
    private const val CACHE_FILE = "revocation-status.json"
    private const val BUNDLED_ASSET = "revocation-status.json"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 12_000

    /** Cache validity: Google's Cache-Control response is exactly max-age=86400. */
    const val TTL_MS = 24 * 60 * 60 * 1000L

    data class Snapshot(
        /** Time of the successful fetch; 0 means unknown. */
        val fetchedAt: Long,
        /** Certificate serial number (decimal) -> revocation reason. */
        val entries: Map<String, String>,
    ) {
        val count: Int get() = entries.size

        fun isStale(now: Long = System.currentTimeMillis()): Boolean =
            fetchedAt <= 0 || now - fetchedAt > TTL_MS

        fun ageDays(now: Long = System.currentTimeMillis()): Long =
            if (fetchedAt <= 0) Long.MAX_VALUE else ((now - fetchedAt) / (24 * 60 * 60 * 1000L)).coerceAtLeast(0)

        /** If hit, returns the reason (which may be an empty string); returns null if not hit. */
        fun reasonFor(serial: BigInteger): String? =
            entries[serial.toString().lowercase(Locale.US)]
    }

    private fun cacheFile(context: Context): File =
        File(context.filesDir, CACHE_FILE)

    @Synchronized
    fun load(context: Context): Snapshot? = loadCache(context) ?: loadBundled(context)

    private fun loadCache(context: Context): Snapshot? = runCatching {
        val file = cacheFile(context)
        if (!file.isFile) return null
        parseStored(file.readText())
    }.getOrNull()

    private fun loadBundled(context: Context): Snapshot? = runCatching {
        context.assets.open(BUNDLED_ASSET).bufferedReader(Charsets.UTF_8).use { parseStored(it.readText()) }
    }.getOrNull()

    /** Parses the format shared by the local cache and bundled snapshot: `entries` values are reason strings. */
    private fun parseStored(text: String): Snapshot? {
        val root = JSONObject(text)
        val fetchedAt = root.optLong("fetchedAt", 0L)
        val entries = root.optJSONObject("entries") ?: return null
        val map = buildMap {
            entries.keys().forEach { serial ->
                val reason = entries.optString(serial).orEmpty()
                put(serial.lowercase(Locale.US), reason)
            }
        }
        return if (map.isEmpty()) null else Snapshot(fetchedAt, map)
    }

    /** Deletes the cached list; the next attestation check fetches it again when there is no cache. */
    @Synchronized
    fun clear(context: Context) {
        runCatching { cacheFile(context).delete() }
    }

    /** Size of the cached list file in bytes; 0 when nothing is cached. */
    fun cachedSize(context: Context): Long =
        runCatching { cacheFile(context).takeIf { it.isFile }?.length() ?: 0L }.getOrDefault(0L)

    /** Fetch online and write to the cache; throws on failure and leaves the existing cache untouched. Supports coroutine cancellation (disconnects on cancel). */
    suspend fun fetch(context: Context): Snapshot = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        // When the coroutine is cancelled (user taps "Cancel"), disconnect so the blocking read returns immediately instead of waiting for the timeout.
        val completion = currentCoroutineContext()[kotlinx.coroutines.Job]
            ?.invokeOnCompletion { cause ->
                if (cause != null) runCatching { connection?.disconnect() }
            }
        try {
            connection = (URL(STATUS_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "KitsuneBox")
            }
            if (currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                throw kotlinx.coroutines.CancellationException(tr("Revocation list fetch cancelled"))
            }
            val text = try {
                val code = connection.responseCode
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                // Bounded read: the official list is a few hundred KB; a compromised host must not
                // be able to balloon the app's heap with a multi-GB response.
                val limit = 16L * 1024 * 1024
                val out = java.io.ByteArrayOutputStream()
                connection.inputStream.use { input ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limit) throw IllegalStateException(tr("Response exceeds the size limit; aborting"))
                        out.write(buf, 0, n)
                    }
                }
                out.toByteArray().toString(Charsets.UTF_8)
            } finally {
                connection.disconnect()
            }

            val root = JSONObject(text)
            val entries = root.optJSONObject("entries") ?: throw IllegalStateException(tr("The response is missing entries"))
            val map = buildMap {
                entries.keys().forEach { serial ->
                    val item = entries.optJSONObject(serial)
                    val status = item?.optString("status").orEmpty()
                    if (status.isNotEmpty()) {
                        put(serial.lowercase(Locale.US), item?.optString("reason").orEmpty())
                    }
                }
            }
            if (map.isEmpty()) throw IllegalStateException(tr("The revocation list is empty"))

            val snapshot = Snapshot(System.currentTimeMillis(), map)
            save(context, snapshot)
            DiagLog.info("attest", tr("Revocation list updated: {0} entries", snapshot.count))
            snapshot
        } finally {
            completion?.dispose()
        }
    }

    @Synchronized
    private fun save(context: Context, snapshot: Snapshot) {
        val root = JSONObject().apply {
            put("fetchedAt", snapshot.fetchedAt)
            put("entries", JSONObject().apply {
                snapshot.entries.forEach { (serial, reason) -> put(serial, reason) }
            })
        }
        val target = cacheFile(context)
        val temp = File(target.parentFile, "$CACHE_FILE.tmp")
        temp.writeText(root.toString())
        if (!temp.renameTo(target)) {
            target.writeText(root.toString())
            temp.delete()
        }
    }
}
