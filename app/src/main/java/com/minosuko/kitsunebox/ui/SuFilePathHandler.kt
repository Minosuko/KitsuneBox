package com.minosuko.kitsunebox.ui

import android.webkit.MimeTypeMap
import android.webkit.WebResourceResponse
import androidx.compose.ui.graphics.Color
import androidx.webkit.WebViewAssetLoader
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.core.Shell
import kotlinx.coroutines.runBlocking
import ui.feice.mochi.theme.MochiColorScheme
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.io.File

/**
 * Serves a module's `webroot` directory to its WebUI.
 *
 * This is a direct port of the APatch / KernelSU `SuFilePathHandler` (Java):
 *  - every request is read **live from the module directory as root**, exactly like `SuFileInputStream`
 *    in those managers. Nothing is copied into app storage, so a module update, a rewritten config or
 *    a symlink created by the page itself is visible on the next WebUI open;
 *  - within one WebUI session a small in-memory cache serves repeat/parallel requests instantly
 *    (a module page fires dozens of fetches that would otherwise queue on the serialized root shell);
 *    the cache lives and dies with this handler instance, i.e. with the WebUI activity;
 *  - `internal/insets.css` returns the window safe-area insets and tells the host that the page handles
 *    its own insets;
 *  - `internal/colors.css` returns the manager's Material You colors as CSS variables;
 *  - a missing or unreadable file becomes a 404 response (never `null`), so the WebView does not fall
 *    back to the real network for `mui.kernelsu.org`.
 *
 * The root shell is the app-wide [Shell] persistent shell, the equivalent of the single libsu `Shell`
 * APatch keeps open in the handler; if it is unavailable the one-shot `su -c` read in
 * [Shell.suReadBytes] is used instead.
 */
class SuFilePathHandler(
    private val webRoot: File,
    /** Window insets in dp, read lazily: the page may ask for them before the first layout. */
    private val insets: () -> IntInsets = { IntInsets() },
    /** The app's current Material You color scheme, used to build `internal/colors.css`. */
    private val colorScheme: MochiColorScheme? = null,
    /** Called when the page asks for the manager's inset stylesheet, i.e. it handles insets itself. */
    private val onInsetsRequested: (() -> Unit)? = null,
) : WebViewAssetLoader.PathHandler {

    // ---- per-session asset cache ---------------------------------------------------------------
    // Module files cannot change while a WebUI is open (the manager sits behind this full-screen
    // activity), so caching them for the lifetime of this handler is safe and removes the biggest
    // cost of serving: one serialized root round-trip per request.
    private val cacheLock = Any()
    private val cache = HashMap<String, ByteArray>()
    private var cacheBytes = 0

    override fun handle(path: String): WebResourceResponse {
        // A handler that throws makes `fetch()` reject. ReZygisk's page loader awaits every page
        // fetch before hiding its loading screen, so one thrown request leaves it stuck forever.
        return try {
            handleRequest(path)
        } catch (t: Throwable) {
            DiagLog.error("webui", "failed to serve '$path': ${t.javaClass.simpleName}: ${t.message}")
            notFound()
        }
    }

    private fun handleRequest(path: String): WebResourceResponse {
        // Manager-provided resources (the leading "/" is stripped by WebViewAssetLoader).
        when (path) {
            "internal/insets.css" -> {
                onInsetsRequested?.invoke()
                return cssResponse(insetsCss(insets()))
            }

            "internal/colors.css" -> colorScheme?.let { return cssResponse(colorsCss(it)) }
        }

        val requested = when {
            path.isBlank() || path == "/" -> "index.html"
            else -> path.trimStart('/')
        }

        resolve(requested)?.let { return it }

        // Single-page apps route on the path (no hash): serve their entry document for such routes.
        if (!hasExtension(requested)) {
            resolve("$requested/index.html")?.let { return it }
        }

        DiagLog.warn("webui", "404 for ${webRoot.absolutePath}/$requested")
        return notFound()
    }

    /** Builds a 200 response for [relativePath], or null when it cannot be read as root. */
    private fun resolve(relativePath: String): WebResourceResponse? {
        val target = child(webRoot, relativePath) ?: return null
        val mime = guessMimeType(relativePath)

        synchronized(cacheLock) { cache[relativePath] }?.let { return response(mime, it) }

        val bytes = runBlocking { Shell.suReadBytes(target.absolutePath) }
        if (bytes == null) {
            // A file that exists but cannot be read is indistinguishable from a missing one from the
            // page's point of view, so name it explicitly: this is what a broken root read looks like.
            DiagLog.warn("webui", "could not read ${target.absolutePath} as root")
            return null
        }
        remember(relativePath, bytes)
        return response(mime, bytes)
    }

    private fun response(mime: String, bytes: ByteArray): WebResourceResponse =
        // Text resources declare UTF-8; binary assets (fonts, images, wasm) must not, otherwise
        // Chromium re-decodes them and corrupts the file.
        WebResourceResponse(
            mime,
            if (isTextual(mime)) "utf-8" else null,
            ByteArrayInputStream(bytes),
        ).withHeaders()

    /** Caches [bytes] for this session, bounded so a huge module webroot cannot balloon memory. */
    private fun remember(key: String, bytes: ByteArray) {
        if (bytes.isEmpty() || bytes.size > MAX_CACHED_FILE_BYTES) return
        synchronized(cacheLock) {
            if (cache.containsKey(key)) return
            if (cacheBytes + bytes.size > MAX_CACHE_BYTES) {
                // Webroots are far below the cap; when one crosses it, start over instead of
                // tracking an eviction order.
                cache.clear()
                cacheBytes = 0
            }
            cache[key] = bytes
            cacheBytes += bytes.size
        }
    }

    /**
     * Resolves [child] against [parent], rejecting `..` traversal but **allowing symlinks**: module
     * WebUIs rely on them (mountify's `webroot/config.sh` is a symlink to `/data/adb/mountify/config.sh`)
     * and the root read follows them, exactly like `SuFileInputStream` does. A canonical-path check
     * would silently 404 every such file.
     */
    private fun child(parent: File, child: String): File? {
        val normalized = child.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return null
        if (normalized.split('/').any { it == ".." }) return null
        return File(parent, normalized)
    }

    private fun isTextual(mime: String): Boolean =
        mime.startsWith("text/") ||
            mime == "application/javascript" ||
            mime == "text/javascript" ||
            mime == "application/json" ||
            mime == "application/xml" ||
            mime == "application/manifest+json" ||
            mime == "image/svg+xml"

    // ---- internal/insets.css ---------------------------------------------------------------
    /**
     * Identical to APatch's `Insets.css` (from WebUI-X-Portable), including the Framework7 aliases,
     * because module UIs reference these exact variable names. Values are dp (= CSS px).
     */
    private fun insetsCss(insets: IntInsets): String = buildString {
        appendLine(":root {")
        appendLine("\t--safe-area-inset-top: ${insets.top}px;")
        appendLine("\t--safe-area-inset-right: ${insets.right}px;")
        appendLine("\t--safe-area-inset-bottom: ${insets.bottom}px;")
        appendLine("\t--safe-area-inset-left: ${insets.left}px;")
        appendLine("\t--window-inset-top: var(--safe-area-inset-top, 0px);")
        appendLine("\t--window-inset-bottom: var(--safe-area-inset-bottom, 0px);")
        appendLine("\t--window-inset-left: var(--safe-area-inset-left, 0px);")
        appendLine("\t--window-inset-right: var(--safe-area-inset-right, 0px);")
        appendLine("\t--f7-safe-area-top: var(--window-inset-top, 0px) !important;")
        appendLine("\t--f7-safe-area-bottom: var(--window-inset-bottom, 0px) !important;")
        appendLine("\t--f7-safe-area-left: var(--window-inset-left, 0px) !important;")
        appendLine("\t--f7-safe-area-right: var(--window-inset-right, 0px) !important;")
        append("}")
    }

    // ---- internal/colors.css ----------------------------------------------------------------
    /**
     * The manager's color scheme as CSS variables — the same set APatch's `MonetColorsProvider`
     * publishes (plus `shadow`, which mountify's Material Web Components read). Every value is
     * pre-converted to web hex, and both camelCase and kebab-case spellings are emitted because
     * module UIs reference either.
     */
    private fun colorsCss(c: MochiColorScheme): String {
        val colors = linkedMapOf(
            "primary" to cssColor(c.primary),
            "onPrimary" to cssColor(c.onPrimary),
            "primaryContainer" to cssColor(c.primaryContainer),
            "onPrimaryContainer" to cssColor(c.onPrimaryContainer),
            "inversePrimary" to cssColor(c.inversePrimary),
            "secondary" to cssColor(c.secondary),
            "onSecondary" to cssColor(c.onSecondary),
            "secondaryContainer" to cssColor(c.secondaryContainer),
            "onSecondaryContainer" to cssColor(c.onSecondaryContainer),
            "tertiary" to cssColor(c.tertiary),
            "onTertiary" to cssColor(c.onTertiary),
            "tertiaryContainer" to cssColor(c.tertiaryContainer),
            "onTertiaryContainer" to cssColor(c.onTertiaryContainer),
            "background" to cssColor(c.background),
            "onBackground" to cssColor(c.onBackground),
            "surface" to cssColor(c.surface),
            // APatch computes this with surfaceColorAtElevation(1.dp); the closest static role
            // in the scheme is surfaceContainerLow. mountify paints its whole list with it.
            "tonalSurface" to cssColor(c.surfaceContainerLow),
            "onSurface" to cssColor(c.onSurface),
            "surfaceVariant" to cssColor(c.surfaceVariant),
            "onSurfaceVariant" to cssColor(c.onSurfaceVariant),
            "surfaceTint" to cssColor(c.surfaceTint),
            "inverseSurface" to cssColor(c.inverseSurface),
            "inverseOnSurface" to cssColor(c.inverseOnSurface),
            "error" to cssColor(c.error),
            "onError" to cssColor(c.onError),
            "errorContainer" to cssColor(c.errorContainer),
            "onErrorContainer" to cssColor(c.onErrorContainer),
            "outline" to cssColor(c.outline),
            "outlineVariant" to cssColor(c.outlineVariant),
            "scrim" to cssColor(c.scrim),
            "shadow" to cssColor(c.shadow),
            "surfaceBright" to cssColor(c.surfaceBright),
            "surfaceDim" to cssColor(c.surfaceDim),
            "surfaceContainer" to cssColor(c.surfaceContainer),
            "surfaceContainerHigh" to cssColor(c.surfaceContainerHigh),
            "surfaceContainerHighest" to cssColor(c.surfaceContainerHighest),
            "surfaceContainerLow" to cssColor(c.surfaceContainerLow),
            "surfaceContainerLowest" to cssColor(c.surfaceContainerLowest),
            // Component tokens WebUI-X module UIs read directly (APatch provides these too).
            "filledTonalButtonContentColor" to cssColor(c.onPrimaryContainer),
            "filledTonalButtonContainerColor" to cssColor(c.secondaryContainer),
            "filledTonalButtonDisabledContentColor" to cssColor(c.onSurfaceVariant),
            "filledTonalButtonDisabledContainerColor" to cssColor(c.surfaceVariant),
            "filledCardContentColor" to cssColor(c.onPrimaryContainer),
            "filledCardContainerColor" to cssColor(c.primaryContainer),
            "filledCardDisabledContentColor" to cssColor(c.onSurfaceVariant),
            "filledCardDisabledContainerColor" to cssColor(c.surfaceVariant),
        )

        return buildString {
            append(":root{\n")
            colors.forEach { (name, value) ->
                append("--").append(name).append(':').append(value).append(";\n")
                append("--").append(kebabCase(name)).append(':').append(value).append(";\n")
            }
            // mountify looks this spelling up verbatim (`--on-secondaryContainer`) for its
            // secondary-container text; without the alias it falls back to the baseline purple.
            append("--on-secondaryContainer:").append(colors.getValue("onSecondaryContainer")).append(";\n")
            append('}')
        }
    }

    /**
     * CSS hex the way the web parses it: `#RRGGBB`, or `#RRGGBBAA` when not opaque. The previous
     * Android-style `#AARRGGBB` made Chromium read the alpha byte as the red channel — every opaque
     * manager color became e.g. `#FF1C1B1F` = 100% red, which turned mountify's whole UI pink.
     */
    private fun cssColor(color: Color): String {
        val r = (color.red * 255).toInt().coerceIn(0, 255)
        val g = (color.green * 255).toInt().coerceIn(0, 255)
        val b = (color.blue * 255).toInt().coerceIn(0, 255)
        val a = (color.alpha * 255).toInt().coerceIn(0, 255)
        return if (a == 255) {
            String.format("#%02X%02X%02X", r, g, b)
        } else {
            String.format("#%02X%02X%02X%02X", r, g, b, a)
        }
    }

    private fun kebabCase(name: String): String =
        name.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()

    private fun cssResponse(css: String): WebResourceResponse = WebResourceResponse(
        "text/css",
        "utf-8",
        ByteArrayInputStream(css.toByteArray(StandardCharsets.UTF_8)),
    ).withHeaders()

    private fun WebResourceResponse.withHeaders(): WebResourceResponse = apply {
        responseHeaders = mapOf(
            "Access-Control-Allow-Origin" to "*",
            // A module update must never be masked by a stale WebView cache entry.
            "Cache-Control" to "no-store",
        )
    }

    private fun notFound(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        404,
        "Not Found",
        mapOf("Access-Control-Allow-Origin" to "*"),
        ByteArrayInputStream(ByteArray(0)),
    )

    private fun hasExtension(path: String): Boolean =
        path.substringAfterLast('/', "").contains('.')

    private fun guessMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js", "mjs", "cjs" -> "text/javascript"
            "json" -> "application/json"
            "webmanifest" -> "application/manifest+json"
            "xml" -> "application/xml"
            "svg" -> "image/svg+xml"
            "svgz" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "eot" -> "application/vnd.ms-fontobject"
            "txt", "md", "log" -> "text/plain"
            "map" -> "application/json"
            "wasm" -> "application/wasm"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "text/plain"
        }
    }

    private companion object {
        /** Single files above this size are served but not cached (keeps memory bounded). */
        const val MAX_CACHED_FILE_BYTES = 2 shl 20

        /** Total cache budget per WebUI session; a typical module webroot is well under 1 MiB. */
        const val MAX_CACHE_BYTES = 12 shl 20
    }
}

/** Window safe-area insets in dp (= WebView CSS px), matching APatch's `Insets` data class. */
data class IntInsets(
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val left: Int = 0,
)
