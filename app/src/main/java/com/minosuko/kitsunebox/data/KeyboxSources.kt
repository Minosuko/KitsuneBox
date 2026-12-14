package com.minosuko.kitsunebox.data

import com.minosuko.kitsunebox.core.DiagLog
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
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

    const val EVOKER_TITLE = "evoker.qzz.io"
    const val KOWX712_TITLE = "keybox.kowx712.cc"
    const val RKP_TITLE = "RKP"

    fun sourceTitle(id: String): String = when (id) {
        EVOKER_ID -> EVOKER_TITLE
        KOWX712_ID -> KOWX712_TITLE
        RKP_ID -> RKP_TITLE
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
            val file = entry.optString("file").ifBlank { null }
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

            items += KeyboxItem(
                // optString(key, fallback) also returns the fallback for an empty string, which
                // collapsed every sha-less entry onto the same uid; make the uid always unique.
                uid = "$EVOKER_ID:${entry.optString("sha256_xml").ifBlank { "#$index:$filename" }}",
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
                downloadUrl = file?.let { EVOKER_BASE + it.trimStart('/') },
                certCount = null,
                sizeBytes = bytes.takeIf { it > 0 },
                sha256 = entry.optString("sha256_xml").ifBlank { null },
                sourcePageUrl = "https://evoker.qzz.io/keys",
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
