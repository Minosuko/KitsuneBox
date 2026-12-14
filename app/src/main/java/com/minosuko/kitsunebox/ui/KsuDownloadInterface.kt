package com.minosuko.kitsunebox.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.core.shQuote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * `ksu_download` JavaScript interface (KernelSU `WebUIDownloadInterface` port) plus the chunked
 * blob spooler ([BlobDownloadHandler]). Module pages trigger a download through the bundled
 * `download.js` helper: small blobs go straight to Downloads via MediaStore
 * ([KsuDownloadInterface.save]), big ones stream in base64 chunks through
 * [BlobDownloadHandler] and surface as a normal WebView download from an internal https host.
 * External URLs open in the browser.
 */
class KsuDownloadInterface(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @JavascriptInterface
    fun openExternal(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "http" && uri.scheme != "https") return
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }.onFailure { t -> DiagLog.warn("webui", "openExternal failed for $url: ${t.message}") }
    }

    /** Small-file path: decode a base64 blob and write it into the Downloads collection. */
    @JavascriptInterface
    fun save(base64: String, fileName: String?) {
        val displayName = sanitizeFileName(fileName)
        val mimeType = guessMimeType(displayName)
        scope.launch {
            var pendingUri: Uri? = null
            val saved = try {
                val decoded = Base64.decode(base64, Base64.DEFAULT)
                val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(collection, values)
                    ?: error("Failed to create download")
                pendingUri = uri
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(decoded)
                } ?: error("Failed to open download")
                context.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null, null,
                )
                uri
            } catch (t: Throwable) {
                pendingUri?.let { context.contentResolver.delete(it, null, null) }
                DiagLog.warn("webui", "save failed for $displayName: ${t.message}")
                null
            }
            if (saved != null) {
                postToast(context.getString(
                    com.minosuko.kitsunebox.R.string.webui_download_saved, displayName,
                ))
            } else {
                postToast(context.getString(
                    com.minosuko.kitsunebox.R.string.webui_download_failed, displayName,
                ))
            }
        }
    }

    /** Big-file path: begin a chunked session and return the internal URL the page clicks. */
    @JavascriptInterface
    fun startChunkedDownload(fileName: String?, mimeType: String?): String =
        runCatching {
            BlobDownloadHandler.registerBlobDownload(
                sanitizeFileName(fileName),
                mimeType,
                context.cacheDir,
            )
        }.getOrElse {
            DiagLog.warn("webui", "startChunkedDownload failed: ${it.message}")
            ""
        }

    @JavascriptInterface
    fun writeDownloadChunk(downloadId: String, base64Chunk: String): Boolean =
        BlobDownloadHandler.writeChunk(downloadId, base64Chunk)

    @JavascriptInterface
    fun completeChunkedDownload(downloadId: String): Boolean =
        BlobDownloadHandler.completeDownload(downloadId)

    @JavascriptInterface
    fun cancelChunkedDownload(downloadId: String) = BlobDownloadHandler.cancelDownload(downloadId)

    fun destroy() {
        scope.cancel()
        BlobDownloadHandler.cleanup()
    }

    private fun postToast(message: String) {
        val app = context as? Activity ?: return
        app.runOnUiThread {
            android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

/** Keeps the file name safe for MediaStore and the Content-Disposition header. */
internal fun sanitizeFileName(fileName: String?): String =
    fileName?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it != ".." && it != "." }
        ?.replace(Regex("[\\\\:*?\"<>|/]"), "_")
        ?.take(128)
        ?: "download.bin"

/** Guess a MIME type from the file extension for MediaStore / Content-Disposition. */
internal fun guessMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "txt" -> "text/plain"
    "json" -> "application/json"
    "xml" -> "application/xml"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "svg" -> "image/svg+xml"
    "pdf" -> "application/pdf"
    "zip" -> "application/zip"
    "apk" -> "application/vnd.android.package-archive"
    "mp4" -> "video/mp4"
    "mp3" -> "audio/mpeg"
    "sh" -> "application/x-sh"
    "md" -> "text/markdown"
    else -> "application/octet-stream"
}

/**
 * Blob download spooler (KernelSU `BlobDownloadHandler` port): pages write base64 chunks,
 * the completed file is served from `https://blob-download.kernelsu.internal/<id>` so the
 * WebView treats it as an ordinary download with the right file name.
 */
object BlobDownloadHandler {
    private const val BLOB_DOWNLOAD_HOST = "blob-download.kernelsu.internal"
    private const val STALE_THRESHOLD_MS = 5 * 60 * 1000L

    private val pendingDownloads = ConcurrentHashMap<String, PendingDownload>()
    @Volatile
    private var lastCleanupTime = System.currentTimeMillis()

    private data class PendingDownload(
        val fileName: String,
        val mimeType: String?,
        val tempFile: File,
        val outputStream: OutputStream,
        val createdAt: Long = System.currentTimeMillis(),
        @Volatile var completed: Boolean = false,
    )

    /** Register a new blob download session and return its internal URL. */
    fun registerBlobDownload(fileName: String, mimeType: String?, cacheDir: File): String {
        val downloadId = UUID.randomUUID().toString()
        val tempFile = File.createTempFile("kitsunebox-blob-", ".download", cacheDir)
        pendingDownloads[downloadId] = PendingDownload(
            fileName = fileName,
            mimeType = mimeType,
            tempFile = tempFile,
            outputStream = tempFile.outputStream().buffered(64 * 1024),
        )
        if (System.currentTimeMillis() - lastCleanupTime > STALE_THRESHOLD_MS) {
            lastCleanupTime = System.currentTimeMillis()
            cleanupStaleDownloads()
        }
        return "https://$BLOB_DOWNLOAD_HOST/$downloadId"
    }

    /** Write one base64-encoded chunk to the session. */
    fun writeChunk(downloadId: String, base64Chunk: String): Boolean {
        val download = pendingDownloads[downloadId] ?: return false
        return try {
            synchronized(download) {
                if (download.completed) return false
                download.outputStream.write(Base64.decode(base64Chunk, Base64.DEFAULT))
            }
            true
        } catch (t: Throwable) {
            DiagLog.warn("webui", "blob write failed for $downloadId: ${t.message}")
            closeDownload(downloadId)
            false
        }
    }

    /** Mark the download complete and make the spooled file available to WebView. */
    fun completeDownload(downloadId: String): Boolean {
        val download = pendingDownloads[downloadId] ?: return false
        return try {
            synchronized(download) {
                if (download.completed) return false
                download.outputStream.flush()
                download.outputStream.close()
                download.completed = true
            }
            true
        } catch (t: Throwable) {
            DiagLog.warn("webui", "blob complete failed for $downloadId: ${t.message}")
            closeDownload(downloadId)
            false
        }
    }

    fun cancelDownload(downloadId: String) = closeDownload(downloadId)

    /** Intercept requests to the internal blob URL and serve the completed file. */
    fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (url.scheme != "https" || url.host != BLOB_DOWNLOAD_HOST) return null

        val downloadId = url.path?.substring(1)?.takeIf { it.isNotEmpty() }
            ?: return createErrorResponse("Invalid download ID")
        val download = pendingDownloads[downloadId]
            ?: return createErrorResponse("Download not found")

        if (!download.completed) return createErrorResponse("Download is not ready")
        val input = runCatching { download.tempFile.inputStream() }.getOrElse {
            closeDownload(downloadId)
            return createErrorResponse("Download not found")
        }
        return WebResourceResponse(
            download.mimeType ?: "application/octet-stream",
            null,
            CleanupInputStream(input) { closeDownload(downloadId) },
        ).apply {
            responseHeaders = mapOf(
                "Content-Disposition" to "attachment; filename=\"${download.fileName}\"",
                "Access-Control-Allow-Origin" to "*",
            )
        }
    }

    private fun closeDownload(downloadId: String) {
        val download = pendingDownloads.remove(downloadId) ?: return
        try {
            download.outputStream.close()
        } catch (t: Throwable) {
            DiagLog.warn("webui", "could not close temporary download: ${t.message}")
        } finally {
            runCatching { download.tempFile.delete() }
        }
    }

    private fun createErrorResponse(message: String) = WebResourceResponse(
        "text/plain",
        "utf-8",
        404,
        "Not Found",
        emptyMap(),
        ByteArrayInputStream(message.toByteArray(Charsets.UTF_8)),
    )

    private fun cleanupStaleDownloads() {
        val now = System.currentTimeMillis()
        pendingDownloads.entries
            .filter { now - it.value.createdAt > STALE_THRESHOLD_MS }
            .mapTo(mutableListOf()) { it.key }
            .forEach(::closeDownload)
    }

    fun cleanup() = pendingDownloads.keys.toList().forEach(::closeDownload)

    /** Deletes the spooled temp file as soon as WebView finishes reading it. */
    private class CleanupInputStream(
        private val input: java.io.InputStream,
        private val onClose: () -> Unit,
    ) : java.io.FilterInputStream(input) {
        override fun close() {
            try {
                input.close()
            } finally {
                onClose()
            }
        }
    }
}
