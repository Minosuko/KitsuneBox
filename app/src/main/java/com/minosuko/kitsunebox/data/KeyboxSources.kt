package com.minosuko.kitsunebox.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.core.KeyboxParser
import com.minosuko.kitsunebox.core.RkpBrand
import com.minosuko.kitsunebox.core.RkpBrandCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap
import com.minosuko.kitsunebox.i18n.tr

/**
 * Remote keybox catalogues.
 *
 * evoker.qzz.io publishes a full JSON index plus per-file direct links, so its entries can be
 * downloaded and installed in one tap. keybox.kowx712.cc only exposes its list without
 * authentication; its file endpoint is guarded by a Cloudflare Turnstile challenge, so entries from
 * that source hand off to the browser instead of trying to bypass the challenge.
 */
object KeyboxRepository {

    const val EVOKER_ID = "evoker"
    const val KOWX712_ID = "kowx712"
    /** Pseudo source: prefer RKP-rooted keyboxes from any repository that tags them. */
    const val RKP_ID = "rkp"
    /** Local CDI_Leaf seed signer backed by the bundled Duck ToolBox RKP flow. */
    const val CDI_ID = "cdi_leaf"

    const val EVOKER_TITLE = "evoker.qzz.io"
    const val KOWX712_TITLE = "keybox.kowx712.cc"
    const val RKP_TITLE = "RKP"
    const val CDI_TITLE = "CDI_Leaf seed"

    fun sourceTitle(id: String): String = when (id) {
        EVOKER_ID -> EVOKER_TITLE
        KOWX712_ID -> KOWX712_TITLE
        RKP_ID -> RKP_TITLE
        CDI_ID -> CDI_TITLE
        else -> id
    }

    /** Fetches one repository's catalogue by source id. */
    suspend fun loadSource(id: String): List<KeyboxItem> = when (id) {
        EVOKER_ID -> loadEvoker()
        KOWX712_ID -> loadKowx712()
        else -> emptyList()
    }

    private const val EVOKER_INDEX = "https://evoker.qzz.io/keys.json"
    private const val EVOKER_BASE = "https://evoker.qzz.io/"
    private const val KOWX712_INDEX = "https://keybox.kowx712.cc/api/keyboxes"
    private const val KOWX712_RKP = "https://keybox.kowx712.cc/api/keyboxes/%d/rkp"

    // ------------------------------------------------------------ RKP device source

    private const val BRAND_PREFS = "root_toolbox_rkp_brand_cache"
    private const val BRAND_PREFS_KEY = "manufacturers"

    private var brandPrefs: SharedPreferences? = null

    /**
     * Manufacturers already looked up: cacheKey → raw manufacturer string.
     * An empty string means "looked up, and the certificate / endpoint really has no field";
     * this is cached too so every refresh does not re-query dozens of entries.
     */
    private val brandCache = ConcurrentHashMap<String, String>()

    /** Called once from Application.onCreate to load the previous results into memory. */
    fun initBrandCache(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(BRAND_PREFS, Context.MODE_PRIVATE)
        brandPrefs = prefs
        runCatching {
            val raw = prefs.getString(BRAND_PREFS_KEY, null) ?: return@runCatching
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                brandCache[key] = obj.optString(key).orEmpty()
            }
        }.onFailure { DiagLog.warn("rkp", tr("Failed to read the device-source cache: {0}", it.message)) }
    }

    /** Clears the persisted device-source cache and the in-memory mirror; brand lookups start fresh. */
    fun clearBrandCache() {
        brandPrefs?.edit { clear() }
        brandCache.clear()
    }

    /** Number of cached device-source entries (the in-memory mirror of the persisted set). */
    val brandCacheSize: Int get() = brandCache.size

    /**
     * Resolves the RKP brand for one item (only called when the index lacks a manufacturer).
     *
     * Network failures do not write the cache so the next refresh can retry; a successful parse
     * (including "really no manufacturer field") does write the cache.
     */
    suspend fun resolveBrand(lookup: RkpBrandLookup): RkpBrand? {
        brandCache[lookup.cacheKey]?.let { cached ->
            return RkpBrandCatalog.resolve(cached.ifBlank { null })
        }
        return when (lookup) {
            is RkpBrandLookup.RemoteXml -> resolveRemoteXml(lookup)
            is RkpBrandLookup.KowxRkp -> resolveKowx(lookup)
        }
    }

    /** Downloads evoker's keybox.xml and reads the manufacturer from the certificate extension. */
    private suspend fun resolveRemoteXml(lookup: RkpBrandLookup.RemoteXml): RkpBrand? {
        val bytes = try {
            Http.getBytes(lookup.url)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            DiagLog.warn("rkp", tr("Device-source download failed {0}: {1}", lookup.url, t.message))
            return null
        }
        val manufacturer = withContext(Dispatchers.IO) { KeyboxParser.parse(bytes).rkpManufacturer }.orEmpty()
        rememberManufacturer(lookup.cacheKey, manufacturer)
        return RkpBrandCatalog.resolve(manufacturer.ifBlank { null })
    }

    /** Queries kowx712's RKP metadata endpoint. */
    private suspend fun resolveKowx(lookup: RkpBrandLookup.KowxRkp): RkpBrand? {
        val text = try {
            Http.getText(KOWX712_RKP.format(lookup.id))
        } catch (t: CancellationException) {
            throw t
        } catch (t: Http.HttpException) {
            if (t.message?.startsWith("HTTP 404") == true) {
                // The endpoint clearly says this entry has no RKP info: remember "no source"
                // so every refresh does not ask again.
                rememberManufacturer(lookup.cacheKey, "")
                return null
            }
            DiagLog.warn("rkp", tr("Device-source lookup failed kowx#{0}: {1}", lookup.id, t.message))
            return null
        } catch (t: Throwable) {
            DiagLog.warn("rkp", tr("Device-source lookup failed kowx#{0}: {1}", lookup.id, t.message))
            return null
        }
        val manufacturer = parseKowxRkpManufacturer(text).orEmpty()
        rememberManufacturer(lookup.cacheKey, manufacturer)
        return RkpBrandCatalog.resolve(manufacturer.ifBlank { null })
    }

    /** Parses /api/keyboxes/{id}/rkp: prefers a top-level manufacturer, falls back to cbor field 3. */
    internal fun parseKowxRkpManufacturer(json: String): String? = runCatching {
        val obj = JSONObject(json)
        obj.nonNullString("manufacturer")
            ?: obj.optJSONObject("cbor")?.nonNullString("3")
    }.getOrNull()

    /** Writes the manufacturer cache (memory + SharedPreferences). */
    private fun rememberManufacturer(cacheKey: String, manufacturer: String) {
        val value = manufacturer.trim()
        val old = brandCache.put(cacheKey, value)
        if (old == value) return
        val prefs = brandPrefs ?: return
        synchronized(brandCache) {
            val obj = JSONObject()
            for ((key, mfr) in brandCache) obj.put(key, mfr)
            prefs.edit { putString(BRAND_PREFS_KEY, obj.toString()) }
        }
    }

    /**
     * Decides an item's brand: use the index-provided manufacturer immediately; otherwise consult
     * the cache; if neither exists, leave it to [resolveBrand] to enrich asynchronously.
     */
    private fun applyBrand(
        manufacturer: String?,
        lookup: RkpBrandLookup?,
    ): Pair<RkpBrand?, RkpBrandLookup?> {
        val direct = manufacturer?.trim()?.takeIf { it.isNotEmpty() }
        if (direct != null) return RkpBrandCatalog.resolve(direct) to null
        if (lookup == null) return null to null
        val cached = brandCache[lookup.cacheKey] ?: return null to lookup
        return RkpBrandCatalog.resolve(cached.ifBlank { null }) to null
    }

    suspend fun loadAll(
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<SourceResult> = coroutineScope {
        val total = 2
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        fun step() = onProgress(done.incrementAndGet(), total)
        val evoker = async { runSource(EVOKER_ID, EVOKER_TITLE) { loadEvoker() }.also { step() } }
        val kowx = async { runSource(KOWX712_ID, KOWX712_TITLE) { loadKowx712() }.also { step() } }
        listOf(evoker.await(), kowx.await())
    }

    private suspend fun runSource(
        id: String,
        title: String,
        block: suspend () -> List<KeyboxItem>,
    ): SourceResult = try {
        val items = block()
        DiagLog.info("source", tr("{0} returned {1} entries", title, items.size))
        SourceResult(id, title, items)
    } catch (t: Throwable) {
        DiagLog.error("source", tr("Failed to fetch {0}", title), t)
        SourceResult(id, title, emptyList(), friendlyNetworkError(t))
    }

    private suspend fun loadEvoker(): List<KeyboxItem> {
        val array = JSONArray(Http.getText(EVOKER_INDEX))
        val items = ArrayList<KeyboxItem>(array.length())
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val file = entry.stringOrNull("file")
            val filename = entry.optString("filename").ifBlank { file?.substringAfterLast('/') ?: "keybox-$index" }
            val green = entry.optInt("green", 0)
            val red = entry.optInt("red", 0)
            val statusCode = entry.optString("status").lowercase()
            val revoked = entry.optBoolean("crl_revoked", false)

            val status = when {
                revoked || statusCode == "revoked" -> KeyboxStatus.REVOKED
                statusCode == "expired" -> KeyboxStatus.EXPIRED
                statusCode == "strong" || statusCode == "valid" -> KeyboxStatus.USABLE
                else -> KeyboxStatus.UNKNOWN
            }
            val greenRating = when {
                green >= 3 -> GreenRating.THREE_GREEN
                green > 0 || red > 0 -> GreenRating.NOT_THREE
                else -> GreenRating.UNVERIFIED
            }
            val rootName = entry.optJSONObject("root")?.optString("name").orEmpty()
            val rootKind = entry.optJSONObject("root")?.optString("kind").orEmpty()
            val bytes = entry.optLong("xml_bytes", 0)
            val serials = entry.optJSONArray("serials")?.length() ?: 0

            val fileUrl = file?.let { EVOKER_BASE + it.trimStart('/') }
            val sha256 = entry.stringOrNull("sha256_xml")
            // Many entries already carry manufacturer; a few older ones only have it inside the
            // file's certificates. Those get a lookup key and are enriched after display.
            val manufacturer = entry.stringOrNull("manufacturer")
            val lookup = if (manufacturer == null && fileUrl != null && rootKind.equals("rkp", true)) {
                RkpBrandLookup.RemoteXml(url = fileUrl, cacheKey = "evoker:${sha256 ?: filename}")
            } else {
                null
            }
            val (brand, pending) = applyBrand(manufacturer, lookup)

            items += KeyboxItem(
                // optString(key, fallback) also returns the fallback for an empty string, which
                // collapsed every sha-less entry onto the same uid; make the uid always unique.
                uid = "$EVOKER_ID:${sha256 ?: "#$index:$filename"}",
                sourceId = EVOKER_ID,
                sourceTitle = EVOKER_TITLE,
                name = filename,
                updatedAt = parseIso(entry.optString("updated_at")),
                expiresAt = parseIso(entry.optString("expires_at")),
                status = status,
                strong = statusCode == "strong",
                green = greenRating,
                greenCount = green,
                redCount = red,
                hasGreenRating = true,
                rkp = rootKind.equals("rkp", true),
                detailParts = listOfNotNull(
                    rootKind.takeIf { it.isNotBlank() }
                        ?.let { if (it.equals("rkp", true)) "RKP" else it },
                    rootName.takeIf { it.isNotBlank() },
                    bytes.takeIf { it > 0 }?.let { "${it}B" },
                    serials.takeIf { it > 0 }?.let { tr("chain {0} entries", it) },
                ),
                downloadUrl = fileUrl,
                certCount = null,
                sizeBytes = bytes.takeIf { it > 0 },
                sha256 = sha256,
                sourcePageUrl = "https://evoker.qzz.io/keys",
                rkpBrand = brand,
                rkpLookup = pending,
            )
        }
        return items
    }

    private suspend fun loadKowx712(): List<KeyboxItem> {
        val root = JSONObject(Http.getText(KOWX712_INDEX))
        val array = root.optJSONArray("keyboxes") ?: JSONArray()
        val items = ArrayList<KeyboxItem>(array.length())
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val id = entry.optInt("id")
            val statusCode = entry.optString("status").lowercase()
            val status = when (statusCode) {
                "valid" -> KeyboxStatus.USABLE
                "expired" -> KeyboxStatus.EXPIRED
                "revoked" -> KeyboxStatus.REVOKED
                else -> KeyboxStatus.UNKNOWN
            }
            val isRkp = entry.optBoolean("is_rkp", false)
            val certCount = entry.optInt("cert_count", 0)
            val formats = entry.optString("key_format").ifBlank { null }

            // The list endpoint has no manufacturer field; RKP entries ask /api/keyboxes/{id}/rkp
            // (asynchronously enriched + cached).
            val lookup = if (isRkp && id > 0) {
                RkpBrandLookup.KowxRkp(id = id, cacheKey = "kowx:$id")
            } else {
                null
            }
            val (brand, pending) = applyBrand(null, lookup)

            items += KeyboxItem(
                uid = "$KOWX712_ID:$id",
                sourceId = KOWX712_ID,
                sourceTitle = KOWX712_TITLE,
                name = "TAKR $id",
                updatedAt = parseIso(entry.optString("created_at")),
                expiresAt = parseIso(entry.optString("nearest_expiry")),
                status = status,
                green = GreenRating.UNVERIFIED,
                hasGreenRating = false,
                rkp = isRkp,
                detailParts = listOfNotNull(
                    if (isRkp) "RKP" else "Hardware",
                    certCount.takeIf { it > 0 }?.let { "$it${tr(" certificates")}" },
                    formats?.uppercase(),
                ),
                downloadUrl = null,
                certCount = certCount.takeIf { it > 0 },
                sizeBytes = null,
                sha256 = null,
                sourcePageUrl = "https://keybox.kowx712.cc/",
                rkpBrand = brand,
                rkpLookup = pending,
            )
        }
        return items
    }

    private fun friendlyNetworkError(t: Throwable): String = when (t) {
        is java.net.UnknownHostException -> tr("Cannot resolve the domain. Check your network or DNS settings")
        is java.net.ConnectException -> tr("Cannot establish a connection. Check your network or whether the site is reachable")
        is java.net.SocketTimeoutException -> tr("Connection timed out; try again later")
        is Http.HttpException -> tr("API returned an error: {0}", t.message)
        else -> "${t.javaClass.simpleName}: ${t.message}"
    }

    fun parseIso(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return try {
            OffsetDateTime.parse(raw).toInstant().toEpochMilli()
        } catch (_: Throwable) {
            try {
                Instant.parse(raw).toEpochMilli()
            } catch (_: Throwable) {
                null
            }
        }
    }
}

/**
 * Reads a JSON string field, normalizing JSON null / missing / blank to null.
 * Do not use `optString(key).ifBlank { null }`: Android's org.json returns the literal "null"
 * for JSON null values.
 */
internal fun JSONObject.stringOrNull(key: String): String? {
    val value = opt(key) ?: return null
    if (value == JSONObject.NULL) return null
    return (value as? String)?.trim()?.takeIf { it.isNotEmpty() }
}

private fun JSONObject.nonNullString(key: String): String? = stringOrNull(key)
