package com.minosuko.kitsunebox.data

import com.minosuko.kitsunebox.core.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import com.minosuko.kitsunebox.i18n.tr

/** User-cancelled download: not counted as a network failure, and no error log is written. */
class DownloadCancelledException : Exception(tr("Download cancelled (data)"))

object Http {

    private const val USER_AGENT = "KitsuneBox/${com.minosuko.kitsunebox.BuildConfig.VERSION_NAME} (Android)"

    suspend fun getText(url: String): String = String(getBytes(url), Charsets.UTF_8)

    /** GET returning UTF-8 text with extra request headers (for example a `Referer`). */
    suspend fun getText(url: String, headers: Map<String, String>): String =
        String(readResponse(url, DEFAULT_MAX_BYTES, headers = headers), Charsets.UTF_8)

    /** Maximum number of redirects followed per request; every hop is re-checked for HTTPS. */
    private const val MAX_REDIRECTS = 5

    /**
     * Forces **HTTPS** for every request: updateJson endpoints sometimes advertise `http://` URLs,
     * and a downgrade would let a compromised network read or rewrite keybox / module downloads.
     * Plain http is only tolerated for loopback (local testing).
     */
    private fun checkedUrl(url: String): String {
        val httpIndex = url.indexOf("http://", 0, ignoreCase = true)
        if (httpIndex < 0) return url
        val host = runCatching { URL(url).host }.getOrDefault("")
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") return url
        return url.replaceFirst("http://", "https://", ignoreCase = true)
    }

    /** Default hard cap: text / JSON / keybox XML payloads; module zips pass an explicit larger limit. */
    const val DEFAULT_MAX_BYTES = 8L * 1024 * 1024

    /**
     * Opens [url] enforcing **HTTPS on every redirect hop**.
     *
     * Android's `HttpURLConnection` with `instanceFollowRedirects = true` silently follows
     * `https → http` downgrades across hosts; this manual follower re-runs [checkedUrl] on every
     * hop, so a compromised CDN can never bounce a keybox / module download onto plain HTTP.
     */
    private fun openChecked(
        url: String,
        /** Accept header; set BEFORE the request is sent — headers cannot be changed afterwards. */
        accept: String = "application/json, application/xml, text/plain, */*",
        etag: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpURLConnection {
        var current = checkedUrl(url)
        var redirects = 0
        while (true) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
                if (etag != null && current == url) setRequestProperty("If-None-Match", etag)
            }
            val code = connection.responseCode
            if (code in 300..399 && code != HttpURLConnection.HTTP_NOT_MODIFIED) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw HttpException("HTTP $code without a Location header; cannot follow redirect")
                }
                if (++redirects > MAX_REDIRECTS) {
                    throw HttpException("More than $MAX_REDIRECTS redirects; aborting (possible redirect loop)")
                }
                current = checkedUrl(URL(URL(current), location).toString())
                continue
            }
            return connection
        }
    }

    /**
     * File-based variant of [isValidZip] for archives that live on disk: reads only the 4-byte
     * header and scans the last 64 KiB for the EOCD record, so a large module zip is validated
     * without loading it into memory.
     */
    fun isValidZipFile(file: java.io.File): Boolean = runCatching {
        if (file.length() < 22) return@runCatching false
        java.io.RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(4)
            raf.seek(0)
            raf.readFully(head)
            val localHeader = head[0] == 0x50.toByte() && head[1] == 0x4b.toByte() &&
                head[2] == 0x03.toByte() && head[3] == 0x04.toByte()
            if (localHeader) return@runCatching true
            // Self-extracting archives: look for the EOCD record in the last 64 KiB.
            val scanStart = maxOf(0L, file.length() - 65_557L)
            val tail = ByteArray((file.length() - scanStart).toInt())
            raf.seek(scanStart)
            raf.readFully(tail)
            for (i in tail.size - 22 downTo 0) {
                if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4b.toByte() &&
                    tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
                ) return@runCatching true
            }
            false
        }
    }.getOrDefault(false)

    /**
     * Classifies a downloaded package: an installable Android **app (APK)** rather than a flashable
     * module zip. Both are ZIP archives, so the decision is made on their contents — an APK always
     * carries `AndroidManifest.xml` (+ `classes.dex` / `resources.arsc`) while a Magisk/KernelSU
     * module zip always carries the installer script `META-INF/com/google/android/update-binary`.
     * A module that merely bundles an APK asset is therefore never misrouted.
     *
     * The scan streams the file in chunks (module zips can be hundreds of MB) and matches the
     * patterns across chunk boundaries.
     */
    /**
     * Classifies a downloaded package: an installable Android **app (APK)** rather than a flashable
     * module zip. The decision is made on the **exact central-directory entry names**: an installable
     * app always carries a root-level `AndroidManifest.xml` entry, while a flashable module zip never
     * does (its installer script lives at `META-INF/com/google/android/update-binary`).
     *
     * The update-binary marker is deliberately **not** used as a negative signal: hybrid packages
     * exist that are both (the APatch manager APK itself ships the installer script as an entry, and
     * ordinary APKs can carry the path as data inside `classes.dex`) — a root `AndroidManifest.xml`
     * wins, so `pm install` gets a package it can actually install.
     */
    fun looksLikeApk(file: java.io.File): Boolean = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(4)
            raf.seek(0)
            raf.readFully(head)
            val zipMagic = head[0] == 0x50.toByte() && head[1] == 0x4b.toByte() &&
                (head[2] == 0x03.toByte() && head[3] == 0x04.toByte() ||
                    head[2] == 0x05.toByte() && head[3] == 0x06.toByte())
            if (!zipMagic) return@use false
            zipEntryNames(file).contains("AndroidManifest.xml")
        }
    }.getOrDefault(false)

    /** Reads the exact entry names from the ZIP central directory (last 64 KiB + EOCD). */
    private fun zipEntryNames(file: java.io.File): Set<String> = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val fileSize = raf.length()
            val scanStart = maxOf(0L, fileSize - 65_557L)
            raf.seek(scanStart)
            val tail = ByteArray((fileSize - scanStart).toInt())
            raf.readFully(tail)
            // EOCD (PK\x05\x06), scanned backwards because a ZIP comment may follow it.
            var eocd = -1
            for (i in tail.size - 22 downTo 0) {
                if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4b.toByte() &&
                    tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
                ) {
                    eocd = i
                    break
                }
            }
            if (eocd < 0) return@runCatching emptySet<String>()
            val entryCount = leShort(tail, eocd + 10).toInt() and 0xffff
            val cdSize = leInt(tail, eocd + 12)
            val cdOffset = leInt(tail, eocd + 16)
            if (cdOffset < 0 || cdSize <= 0 || cdOffset + cdSize.toLong() > fileSize) {
                return@runCatching emptySet<String>()
            }
            raf.seek(cdOffset.toLong())
            val cd = ByteArray(cdSize)
            raf.readFully(cd)
            val names = HashSet<String>()
            var p = 0
            var guard = 0
            while (p + 46 <= cd.size && guard < entryCount + 8) {
                if (!(cd[p] == 0x50.toByte() && cd[p + 1] == 0x4b.toByte() &&
                        cd[p + 2] == 0x01.toByte() && cd[p + 3] == 0x02.toByte())
                ) break
                val nameLen = leShort(cd, p + 28).toInt() and 0xffff
                val extraLen = leShort(cd, p + 30).toInt() and 0xffff
                val commentLen = leShort(cd, p + 32).toInt() and 0xffff
                names.add(String(cd, p + 46, nameLen, Charsets.ISO_8859_1))
                p += 46 + nameLen + extraLen + commentLen
                guard++
            }
            names
        }
    }.getOrDefault(emptySet())

    private fun leShort(b: ByteArray, o: Int): Short =
        ((b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)).toShort()

    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
            ((b[o + 2].toInt() and 0xff) shl 16) or ((b[o + 3].toInt() and 0xff) shl 24)

    /**
     * Resolves a module's *download page* URL to the direct URL of the ZIP/APK file.
     *
     * The magiskmodule.com community index gives each module a `zipUrl` of the form
     * `https://www.magiskmodule.com/download/<slug>`. That is NOT a binary endpoint — it is an HTML
     * "Download Ready" page whose primary "Download .APK/.ZIP" button links directly to the real file on
     * GitHub Releases (e.g. `https://github.com/.../releases/download/....apk`). Downloading the page
     * itself saved HTML as `.zip`, which is exactly why "The download is not a valid ZIP archive" kept
     * appearing. This resolves the real link before the binary download.
     *
     * Returns [url] unchanged when it already looks like a direct file (ends in .zip/.apk) or when no
     * link can be found, so the existing ZIP validation still reports a genuine failure in that case.
     */
    suspend fun resolveModuleDownloadUrl(url: String): String {
        if (url.contains("magiskmodule.com/download/", ignoreCase = true).not()) return url
        val html = runCatching { getText(url) }.getOrNull() ?: return url
        // Find href="...": the real file link is the first href ending in .zip or .apk. HTML attributes
        // may be single or double quoted; Next.js emits them double quoted, but handle both.
        val hrefRegex = Regex("""href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val candidates = hrefRegex.findAll(html)
            .map { it.groupValues[1].replace("&amp;", "&") }
            .filter { it.contains("releases/download", ignoreCase = true) || it.endsWith(".zip", true) || it.endsWith(".apk", true) }
            .toList()
        val direct = candidates.firstOrNull {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        } ?: candidates.firstOrNull()?.let { rel ->
            if (rel.startsWith("/")) "https://www.magiskmodule.com$rel" else null
        }
        if (direct != null) {
            DiagLog.info("http", "Resolved module download page -> $direct")
            return direct
        }
        DiagLog.warn("http", "Could not resolve a direct ZIP/APK link from module download page: $url")
        return url
    }

    /**
     * Cheap structural check that [bytes] form a real ZIP archive: a local file header (`PK\u0003\u0004`)
     * at offset 0, or an End-Of-Central-Directory record (`PK\u0005\u0006`) in the last 65,557 bytes.
     *
     * A truncated response, an HTML error/"please wait" page, or a magiskmodule.com web route saved as
     * `.zip` all fail this check. Validating right after download is the only way to stop a corrupt file
     * ever reaching the installer — the installer's own check would otherwise only report the failure
     * much later, with a cryptic message.
     */
    fun isValidZip(bytes: ByteArray): Boolean {
        if (bytes.size < 22) return false
        // Local file header at the very start (standard and self-extracting archives).
        if (bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()
        ) return true
        // EOCD record within the last 65,557 bytes (ZIP comment can be up to 64 KiB).
        val start = maxOf(0, bytes.size - 65_557)
        for (i in bytes.size - 22 downTo start) {
            if (bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4b.toByte() &&
                bytes[i + 2] == 0x05.toByte() && bytes[i + 3] == 0x06.toByte()
            ) return true
        }
        return false
    }

    suspend fun getBytes(
        url: String,
        /** Hard cap on the downloaded size; a compromised host must not balloon the heap. */
        maxBytes: Long = DEFAULT_MAX_BYTES,
        /** Kept last so the trailing-lambda form `getBytes(url) { read, total -> ... }` still works. */
        onProgress: ((read: Long, total: Long) -> Unit)? = null,
    ): ByteArray = readResponse(url, maxBytes, onProgress = onProgress)

    internal data class ReleaseResponse(
        val status: Int,
        val etag: String?,
        val remaining: Int?,
        val resetAtSeconds: Long?,
        val retryAfterSeconds: Long?,
        val body: String,
    )

    internal suspend fun getReleaseResponse(url: String, etag: String?): ReleaseResponse {
        lateinit var response: ReleaseResponse
        val body = readResponse(url, DEFAULT_MAX_BYTES, etag = etag) { connection ->
            response = ReleaseResponse(
                status = connection.responseCode,
                etag = connection.getHeaderField("ETag"),
                remaining = connection.getHeaderField("X-RateLimit-Remaining")?.toIntOrNull(),
                resetAtSeconds = connection.getHeaderField("X-RateLimit-Reset")?.toLongOrNull(),
                retryAfterSeconds = connection.getHeaderField("Retry-After")?.toLongOrNull(),
                body = "",
            )
            response.status in 200..299
        }
        return response.copy(body = body.toString(Charsets.UTF_8))
    }

    private suspend fun readResponse(
        url: String,
        maxBytes: Long,
        onProgress: ((read: Long, total: Long) -> Unit)? = null,
        etag: String? = null,
        headers: Map<String, String> = emptyMap(),
        readBody: ((HttpURLConnection) -> Boolean)? = null,
    ): ByteArray = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        var completionHandle: kotlinx.coroutines.DisposableHandle? = null
        try {
            // openChecked enforces HTTPS on every redirect hop (no http downgrade across hosts).
            // The Accept header must be passed IN: by the time openChecked returns, the request
            // has been sent (redirect probe), and headers are frozen after that.
            // Neutral Accept: asking for text formats first can make some servers reply with an
            // HTML page instead of the binary ZIP we are downloading. `*/*` keeps JSON APIs
            // working (getText uses this too) while letting file hosts serve the real bytes.
            connection = openChecked(
                url,
                accept = if (readBody == null) "*/*" else "application/vnd.github+json",
                etag = etag,
                headers = headers,
            )
            // On cancel, disconnect so the blocking read returns immediately instead of waiting for the timeout.
            completionHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                if (cause != null) runCatching { connection?.disconnect() }
            }
            val code = connection.responseCode
            if (readBody?.invoke(connection) == false) return@withContext ByteArray(0)
            if (code !in 200..299) {
                val errorBody = connection.errorStream?.readBytes()?.toString(Charsets.UTF_8)?.take(180).orEmpty()
                throw HttpException("HTTP $code ${connection.responseMessage.orEmpty()}".trim() + if (errorBody.isNotBlank()) " | $errorBody" else "")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: -1L
            // Reject oversized payloads before reading a single byte; a declared total can also
            // overflow the Int-sized ByteArrayOutputStream preallocation.
            if (total > maxBytes) {
                throw HttpException("Response is $total bytes, over the $maxBytes limit; aborting")
            }
            val initialSize = if (total in 1..Int.MAX_VALUE.toLong()) total.toInt() else 16 * 1024
            val output = ByteArrayOutputStream(initialSize)
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                var readTotal = 0L
                var lastReportAt = 0L
                var lastReported = -1L
                while (true) {
                    // On user cancel the coroutine is no longer active; throw a dedicated exception and skip the network-failure log.
                    val job = currentCoroutineContext()[kotlinx.coroutines.Job]
                    if (job?.isActive == false) throw DownloadCancelledException()
                    val read = try {
                        input.read(buffer)
                    } catch (t: Throwable) {
                        // cancel disconnects, making the blocking read return immediately; classify this the same way (as a cancellation).
                        if (currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                            throw DownloadCancelledException()
                        }
                        throw t
                    }
                    if (read < 0) {
                        // Stream ended without a known total; report the final 100% progress once.
                        if (onProgress != null && lastReported != readTotal) {
                            onProgress.invoke(readTotal, total)
                        }
                        break
                    }
                    readTotal += read
                    if (readTotal > maxBytes) throw HttpException("Response exceeds $maxBytes bytes; aborting")
                    output.write(buffer, 0, read)
                    // Throttle progress callbacks to ~5/second: per-16KB-chunk invocations caused
                    // heavy state churn on fast downloads (50MB = ~3000 recompositions).
                    if (onProgress != null) {
                        val now = System.currentTimeMillis()
                        if (now - lastReportAt >= 200) {
                            lastReportAt = now
                            lastReported = readTotal
                            onProgress.invoke(readTotal, total)
                        }
                    }
                }
            }
            val bytes = output.toByteArray()
            DiagLog.info("http", "GET $url -> ${bytes.size}B")
            bytes
        } catch (t: DownloadCancelledException) {
            throw t
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            DiagLog.error("http", tr("GET {0} failed", url), t)
            throw t
        } finally {
            completionHandle?.dispose()
            connection?.disconnect()
        }
    }

    class HttpException(message: String) : Exception(message)
}
