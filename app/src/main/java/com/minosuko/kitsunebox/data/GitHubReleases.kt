package com.minosuko.kitsunebox.data

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/** Shared on-disk cache and rate-limit gate for anonymous GitHub release requests. */
internal object GitHubReleases {
    private const val FRESH_MS = 6 * 60 * 60 * 1000L
    private const val RECHECK_MS = 5 * 60 * 1000L
    private const val CACHE_BYTES = 24 * 1024 * 1024L
    private val repoPattern = Regex("""[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+""")
    // GitHub's quota is shared by all repositories and both release endpoints.
    private val requests = Mutex()

    /** Total bytes of release documents cached on disk; 0 when the cache is empty. */
    fun cacheSize(context: Context): Long =
        File(context.cacheDir, "github-releases").walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** Deletes cached release documents and resets the shared rate-limit gate; both are rebuilt on demand. */
    fun clearCache(context: Context) {
        File(context.cacheDir, "github-releases").deleteRecursively()
        context.getSharedPreferences("github-release-requests", Context.MODE_PRIVATE).edit { clear() }
    }

    suspend fun get(
        context: Context,
        repo: String,
        manual: Boolean = false,
        list: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        require(repoPattern.matches(repo) && repo.split('/').none { it == "." || it == ".." })
        val suffix = if (list) "releases?per_page=20" else "releases/latest"
        val url = "https://api.github.com/repos/${repo.lowercase(Locale.ROOT)}/$suffix"
        requests.withLock {
            val dir = File(context.cacheDir, "github-releases")
            val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
                .joinToString("") { "%02x".format(it) }
            val file = AtomicFile(File(dir, "$hash.json"))
            val entry = runCatching { JSONObject(file.readFully().toString(Charsets.UTF_8)) }.getOrElse { JSONObject() }
            val cached = entry.optString("body").takeIf { it.isNotEmpty() }
            val now = System.currentTimeMillis()
            val quota = context.getSharedPreferences("github-release-requests", Context.MODE_PRIVATE)
            if (!manual && cached != null && now - entry.optLong("checkedAt") in 0 until FRESH_MS) {
                return@withLock cached
            }
            if (now < quota.getLong("retryAt", 0L)) {
                return@withLock cached ?: throw RateLimited()
            }
            if (now - entry.optLong("attemptedAt") in 0 until RECHECK_MS) {
                return@withLock cached ?: throw when (val status = entry.optInt("status")) {
                    403, 429 -> RateLimited()
                    in 400..599 -> Http.HttpException("HTTP $status")
                    else -> IOException(tr("Network unavailable"))
                }
            }

            try {
                entry.remove("status")
                val response = Http.getReleaseResponse(url, entry.optString("etag").takeIf { it.isNotEmpty() })
                entry.put("status", response.status)
                val limited = response.status == 429 || response.status == 403
                if (limited || response.remaining?.let { it <= 2 } == true) {
                    val receivedAt = System.currentTimeMillis()
                    val retry = response.retryAfterSeconds?.coerceIn(1, 86_400)?.let { receivedAt + it * 1000 }
                    val reset = response.resetAtSeconds?.takeIf { response.remaining?.let { it <= 2 } == true }
                        ?.times(1000)?.takeIf { it > receivedAt }
                    val retryAt = maxOf(retry ?: 0, reset ?: 0).takeIf { it > receivedAt }
                        ?: (receivedAt + RECHECK_MS)
                    quota.edit { putLong("retryAt", retryAt) }
                }
                val body = when {
                    response.status == 304 && cached != null -> cached
                    limited -> throw RateLimited()
                    response.status !in 200..299 -> throw Http.HttpException("HTTP ${response.status}")
                    else -> response.body.also { if (list) JSONArray(it) else JSONObject(it) }
                }
                entry.put("body", body)
                entry.put("etag", if (response.status == 304) response.etag ?: entry.optString("etag") else response.etag)
                entry.put("checkedAt", System.currentTimeMillis())
                body
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cancelled: DownloadCancelledException) {
                throw CancellationException(cancelled.message)
            } catch (failure: Exception) {
                DiagLog.warn("update", "GitHub release lookup for $repo: ${failure.message}")
                cached ?: throw failure
            } finally {
                entry.put("attemptedAt", System.currentTimeMillis())
                save(file, entry, dir)
            }
        }
    }

    private fun save(file: AtomicFile, entry: JSONObject, directory: File) {
        runCatching {
            val out = file.startWrite()
            try {
                out.write(entry.toString().toByteArray(Charsets.UTF_8))
                file.finishWrite(out)
            } catch (failure: IOException) {
                file.failWrite(out)
                throw failure
            }
            val files = directory.listFiles { candidate -> candidate.extension == "json" }.orEmpty()
            var bytes = files.sumOf { it.length() }
            if (bytes > CACHE_BYTES) {
                for (old in files.sortedBy { it.lastModified() }) {
                    val size = old.length()
                    if (old != file.baseFile && old.delete()) bytes -= size
                    if (bytes <= CACHE_BYTES) break
                }
            }
        }.onFailure { DiagLog.warn("update", "Could not save GitHub release cache: ${it.message}") }
    }

    class RateLimited : IOException(tr("GitHub API rate limit reached; try again later"))
}
