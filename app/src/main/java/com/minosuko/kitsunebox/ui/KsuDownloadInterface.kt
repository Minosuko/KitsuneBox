package com.minosuko.kitsunebox.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.widget.Toast
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext

/**
 * APatch publishes generated files directly to Downloads. Keep that behavior for both managers,
 * while also accepting KernelSU's internal-URL form of a chunk session ID.
 */
internal class KsuDownloadInterface(private val activity: Activity) {
    private val resolver = activity.contentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = mutableMapOf<String, Download>()
    private val lock = Any()
    @Volatile private var destroyed = false

    private data class Download(val name: String, val uri: Uri, val output: OutputStream, var size: Long = 0)

    @JavascriptInterface
    fun openExternal(url: String) {
        val uri = url.toUri()
        if (destroyed || isSessionUrl(uri) || uri.scheme !in setOf("http", "https")) return
        activity.runOnUiThread {
            if (!destroyed) {
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    .onFailure { DiagLog.warn("webui", "Could not open external download: ${it.message}") }
            }
        }
    }

    @JavascriptInterface
    fun save(base64: String, fileName: String?) {
        val name = sanitizeFileName(fileName)
        scope.launch {
            val data = decode(base64, MAX_SMALL_BYTES)
            val target = if (data != null) openTarget(name, null) else null
            if (target == null) {
                notifyResult(name, false)
                return@launch
            }
            val saved = runCatching {
                target.output.use { it.write(requireNotNull(data)) }
                isActive && publish(target)
            }.getOrDefault(false)
            if (!saved) discard(target)
            notifyResult(name, saved)
        }
    }

    @JavascriptInterface
    fun startChunkedDownload(fileName: String?, mimeType: String?): String = synchronized(lock) {
        if (destroyed || pending.size >= MAX_SESSIONS) return ""
        val target = openTarget(sanitizeFileName(fileName), mimeType) ?: return ""
        val id = UUID.randomUUID().toString()
        pending[id] = target
        "https://$SESSION_HOST/$id"
    }

    @JavascriptInterface
    fun writeDownloadChunk(id: String, base64Chunk: String): Boolean = synchronized(lock) {
        val key = sessionId(id)
        val target = pending[key] ?: return false
        val bytes = decode(base64Chunk, MAX_CHUNK_BYTES)
        val written = !destroyed && bytes != null && target.size + bytes.size <= MAX_DOWNLOAD_BYTES &&
            runCatching {
                target.output.write(bytes)
                target.size += bytes.size
            }.isSuccess
        if (!written) {
            pending.remove(key)
            discard(target)
            notifyResult(target.name, false)
        }
        written
    }

    @JavascriptInterface
    fun completeChunkedDownload(id: String): Boolean = synchronized(lock) {
        val target = pending.remove(sessionId(id)) ?: return false
        val saved = runCatching {
            target.output.close()
            !destroyed && publish(target)
        }.getOrDefault(false)
        if (!saved) discard(target)
        notifyResult(target.name, saved)
        saved
    }

    @JavascriptInterface
    fun cancelChunkedDownload(id: String) {
        synchronized(lock) { pending.remove(sessionId(id))?.let(::discard) }
    }

    fun destroy() {
        destroyed = true
        scope.cancel()
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            synchronized(lock) {
                pending.values.forEach(::discard)
                pending.clear()
            }
        }
    }

    private fun openTarget(name: String, mimeType: String?): Download? {
        if (destroyed) return null
        var uri: Uri? = null
        return runCatching {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val filenameType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            val target = resolver.insert(
                collection,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType?.substringBefore(';')?.takeIf { '/' in it }
                        ?: filenameType ?: "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                },
            ) ?: error("No download target")
            uri = target
            Download(name, target, resolver.openOutputStream(target)?.buffered() ?: error("No download stream"))
        }.onFailure {
            uri?.let { target -> runCatching { resolver.delete(target, null, null) } }
            DiagLog.warn("webui", "Could not open a download target: ${it.message}")
        }.getOrNull()
    }

    private fun publish(target: Download): Boolean = resolver.update(
        target.uri,
        ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
        null, null,
    ) == 1

    private fun discard(target: Download) {
        runCatching { target.output.close() }
        runCatching { resolver.delete(target.uri, null, null) }
    }

    private fun notifyResult(name: String, success: Boolean) {
        activity.runOnUiThread {
            if (!destroyed) {
                val message = if (success) tr("Saved to Downloads: {0}", name) else tr("Download failed: {0}", name)
                Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sessionId(id: String): String = if (id.startsWith("https://")) {
        val uri = id.toUri()
        if (isSessionUrl(uri)) uri.pathSegments.singleOrNull().orEmpty() else ""
    } else {
        id
    }

    companion object {
        private const val SESSION_HOST = "blob-download.kernelsu.internal"
        private const val MAX_SMALL_BYTES = 10 * 1024 * 1024
        private const val MAX_CHUNK_BYTES = 512 * 1024
        private const val MAX_DOWNLOAD_BYTES = 256L * 1024 * 1024
        private const val MAX_SESSIONS = 4
        private val invalidNameChars = Regex("""[\p{Cntrl}\\:*?"<>|/]""")

        fun isSessionUrl(uri: Uri): Boolean = uri.host == SESSION_HOST

        private fun sanitizeFileName(name: String?): String =
            name?.substringAfterLast('/')?.substringAfterLast('\\')?.replace(invalidNameChars, "_")
                ?.trim()?.take(120)?.takeUnless { it.isBlank() || it == "." || it == ".." } ?: "download.bin"

        private fun decode(text: String, limit: Int): ByteArray? =
            if (text.length > ((limit + 2) / 3) * 4) null
            else runCatching { Base64.decode(text, Base64.DEFAULT).takeIf { it.size <= limit } }.getOrNull()
    }
}
