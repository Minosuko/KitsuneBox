package com.minosuko.kitsunebox.ui

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.content.res.Configuration
import android.util.LruCache
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.minosuko.kitsunebox.R
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.core.PersistentRootShell
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.roundToInt

/**
 * Module WebUI host — a 1:1 port of APatch's `WebUIActivity` (and KernelSU's activity of the same
 * name). Both managers open a module's web interface in a **dedicated full-screen activity** whose
 * entire window is the WebView, never inside their main Compose screen:
 *
 *  - the module's `webroot` is served under the fixed internal domain `mui.kernelsu.org` through a
 *    [SuFilePathHandler] that reads every file live as root (the `SuFileInputStream` equivalent);
 *  - the `ksu` JavaScript bridge ([KsuWebViewInterface]) is added **before** the first `loadUrl`;
 *  - the activity is edge-to-edge, the container (`FrameLayout`) is padded with the system-bar
 *    insets until the page fetches `internal/insets.css` or calls `ksu.enableInsets` /
 *    `ksu.fullScreen` — then the page handles the insets itself (`--window-inset-top` etc.) and the
 *    padding is dropped, exactly like APatch's `enableInsets`;
 *  - `ksu://icon/<package>` is rendered as a PNG, file pickers are forwarded to the system, and the
 *    root shell is released in `onDestroy`.
 */
class WebUiActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var container: FrameLayout? = null
    private var webViewInterface: KsuWebViewInterface? = null

    private var ksuDownloadInterface: KsuDownloadInterface? = null
    private val iconCache = object : LruCache<String, ByteArray>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    /** Whether the WebView may go back in its own history (system back then navigates the page). */
    private var webCanGoBack = false
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    /** True once the page took over the window insets (`enableInsets` / `internal/insets.css`). */
    private var isInsetsEnabled = false
    @Volatile private var insets = IntInsets()
    private var insetsContinuation: CancellableContinuation<Unit>? = null

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            filePathCallback?.onReceiveValue(pickedUris(result.resultCode, result.data))
            filePathCallback = null
        }

    // Module WebUIs are HTML/JS apps by definition; JavaScript here serves only the module's own
    // webroot served through WebViewAssetLoader (file access and universal access stay off).
    override fun onCreate(savedInstanceState: Bundle?) {
        // Match the app's dark mode: WebView reports `prefers-color-scheme` to the page based on the
        // activity theme's `isLightTheme` attribute (not the night-mode configuration), so a module
        // theme set to "system" (ReZygisk) only goes dark when this activity really uses a dark
        // theme. It also gives the loading placeholder the right background.
        setTheme(if (ActiveMochiTheme.isDark) R.style.Theme_KitsuneBox_Dark else R.style.Theme_KitsuneBox)
        // Edge-to-edge with icons that contrast the chosen theme (the auto style would follow the
        // system's night mode, which may differ from the app's).
        val barStyle =
            if (ActiveMochiTheme.isDark) SystemBarStyle.dark(Color.TRANSPARENT)
            else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)

        // System back: navigate the page back while it can, otherwise leave the WebUI (APatch does
        // the same so in-page navigations such as ReZygisk's mini pages behave natively).
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webCanGoBack) {
                    webView?.goBack()
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })

        // Loading placeholder until the WebView is wired up; replaced by setContentView below.
        setContentView(loadingView())

        lifecycleScope.launch { setupWebView() }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Restore the app's task label: setupWebView set it to "<app> - <module name>", which
        // otherwise keeps showing in the recents screen after the WebUI is gone.
        val appLabel = runCatching { packageManager.getApplicationLabel(applicationInfo) }
            .getOrDefault("KitsuneBox")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            setTaskDescription(ActivityManager.TaskDescription(appLabel.toString()))
        } else {
            setTaskDescription(ActivityManager.TaskDescription.Builder().setLabel(appLabel.toString()).build())
        }
        // Resolve the chooser while its WebView is still alive, then release the renderer view.
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        webViewInterface?.dispose()
        webViewInterface = null
        ksuDownloadInterface?.destroy()
        ksuDownloadInterface = null
        webView?.let { view ->
            view.stopLoading()
            view.removeJavascriptInterface("ksu")
            view.removeJavascriptInterface("ksu_download")
            container?.removeView(view)
            view.destroy()
        }
        webView = null
        container = null

        // Some pages call ksu.fullScreen(true) and never restore the bars themselves; without this
        // the status bar would stay hidden for the whole app after leaving the WebUI.
        KsuWebViewInterface.restoreSystemBars(this)
        // An asset read may still hold the shell lock; don't wait on it on the UI thread.
        Dispatchers.IO.dispatch(EmptyCoroutineContext) { PersistentRootShell.close() }
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        webView?.settings?.textZoom = (newConfig.fontScale * 100).roundToInt()
    }

    /** The temporary content view shown while the WebView is being set up (APatch shows a spinner). */
    private fun loadingView(): FrameLayout = FrameLayout(this).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { gravity = Gravity.CENTER }
        addView(ProgressBar(this@WebUiActivity), params)
    }

    // Module WebUIs are HTML/JS apps by definition; JavaScript here serves only the module's own
// webroot served through WebViewAssetLoader (file access and universal access stay off).
@SuppressLint("SetJavaScriptEnabled")
private suspend fun setupWebView() {
        val moduleId = intent.getStringExtra(EXTRA_MODULE_ID).orEmpty()
        if (!moduleId.matches(Regex("[A-Za-z0-9_.-]+")) || moduleId == "." || moduleId == "..") {
            finish()
            return
        }
        val moduleName = intent.getStringExtra(EXTRA_MODULE_NAME) ?: moduleId
        val moduleRoot = File("/data/adb/modules/$moduleId")
        val requestedRoot = intent.getStringExtra(EXTRA_WEB_ROOT)
        val webRoot = listOf(File(moduleRoot, "webroot"), File(moduleRoot, "webui"))
            .firstOrNull { it.absolutePath == requestedRoot } ?: File(moduleRoot, "webroot")

        // Same task label format as APatch ("APatch - <module name>").
        val appLabel = runCatching { packageManager.getApplicationLabel(applicationInfo) }
            .getOrDefault("KitsuneBox")
        val label = "$appLabel - $moduleName"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            setTaskDescription(ActivityManager.TaskDescription(label))
        } else {
            setTaskDescription(ActivityManager.TaskDescription.Builder().setLabel(label).build())
        }

        // APatch gates remote debugging behind a preference; exposing it for debuggable builds keeps
        // chrome://inspect usable while developing against module pages without a release risk.
        WebView.setWebContentsDebuggingEnabled(
            0 != (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE),
        )

        insets = IntInsets()

        container = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val webView = WebView(this).apply { setBackgroundColor(Color.TRANSPARENT) }
        this.webView = webView

        val density = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(container!!) { view, windowInsets ->
            val bar = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val updatedInsets = IntInsets(
                top = (bar.top / density).roundToInt(),
                bottom = (bar.bottom / density).roundToInt(),
                left = (bar.left / density).roundToInt(),
                right = (bar.right / density).roundToInt(),
            )
            if (insets != updatedInsets) {
                insets = updatedInsets
                updatePageInsets()
            }
            if (isInsetsEnabled) {
                view.setPadding(0, 0, 0, ime.bottom)
            } else {
                view.setPadding(bar.left, bar.top, bar.right, maxOf(ime.bottom, bar.bottom))
            }
            insetsContinuation?.resumeWith(Result.success(Unit))
            insetsContinuation = null
            WindowInsetsCompat.CONSUMED
        }
        container!!.addView(webView)

        // Wait for the first insets pass before creating the asset loader, so the very first
        // `internal/insets.css` request already carries real values (APatch does exactly this).
        // The timeout only guards against a device that never dispatches insets: a hang here would
        // leave a blank screen forever, while proceeding with zero insets just means no padding.
        withTimeoutOrNull(1_000) {
            suspendCancellableCoroutine { cont ->
                insetsContinuation = cont
                cont.invokeOnCancellation { insetsContinuation = null }
                setContentView(container)
                if (insets != IntInsets()) {
                    cont.resumeWith(Result.success(Unit))
                    insetsContinuation = null
                }
            }
        }
        insetsContinuation = null

        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain(WEBUI_HOST)
            .addPathHandler(
                "/",
                SuFilePathHandler(
                    webRoot = webRoot,
                    insets = { insets },
                    colorScheme = ActiveMochiTheme.scheme,
                    onInsetsRequested = { enableInsets(true) },
                ),
            )
            .build()

        val documentStartScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        val webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                webViewInterface?.onDocumentStarted()
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val url = request.url
                val scheme = url.scheme?.lowercase().orEmpty()
                // Our own domain: let the WebView load it normally so shouldInterceptRequest (and the
                // asset loader) serves it. Blindly calling loadUrl() here reloads the page a second
                // time and breaks some WebUIs' in-page navigation / history.
                if (url.isWebUiOrigin()) {
                    return false
                }
                if (!request.isForMainFrame || url.host == WEBUI_HOST || KsuDownloadInterface.isSessionUrl(url)) return true
                // External / non-http links (https://…, tel:, mailto:, intent:, …): hand them to the
                // system instead of navigating this sandboxed WebView away from the module.
                if (scheme == "http" || scheme == "https" || scheme == "tel" ||
                    scheme == "mailto" || scheme == "sms" || scheme == "geo" ||
                    scheme == "market" || scheme == "intent"
                ) {
                    runCatching {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, url)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                    return true
                }
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                val url = request.url
                if (KsuDownloadInterface.isSessionUrl(url) || (request.isForMainFrame && !url.isWebUiOrigin())) {
                    return missingResource()
                }
                // `ksu://icon/<pkg>`: module WebUIs request the app icon of a package (e.g. to show
                // which app a rule applies to). Serve it as a PNG, like APatch does.
                if (url.scheme.equals("ksu", ignoreCase = true) &&
                    url.host.equals("icon", ignoreCase = true)
                ) {
                    val pkg = url.path?.substring(1).orEmpty()
                    if (pkg.isNotBlank()) {
                        iconResponse(pkg)?.let { return it }
                    }
                    return missingResource()
                }
                return if (url.host == WEBUI_HOST) {
                    if (url.isWebUiOrigin()) assetLoader.shouldInterceptRequest(url) ?: missingResource()
                    else missingResource()
                } else {
                    null
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                webCanGoBack = view?.canGoBack() == true
                // Older WebViews need the navigation hook to install the download helper.
                if (!documentStartScript && url != null && url.toUri().isWebUiOrigin()) {
                    injectDownloadHelper()
                }
                updatePageInsets()
                super.doUpdateVisitedHistory(view, url, isReload)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame) {
                    DiagLog.error(
                        "webui",
                        "main-frame error ${error.errorCode} for ${request.url}: ${error.description}",
                    )
                } else {
                    DiagLog.warn(
                        "webui",
                        "asset error ${error.errorCode} for ${request.url}: ${error.description}",
                    )
                }
            }
        }

        webView.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.textZoom = (resources.configuration.fontScale * 100).roundToInt()
            // Modern module UIs (window.open credit links, mixed-content assets) expect these two;
            // the upstream managers default to them being off, but they are harmless otherwise.
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

            val bridge = KsuWebViewInterface(
                context = this@WebUiActivity,
                webView = this,
                moduleDir = webRoot.parentFile?.absolutePath.orEmpty(),
                onExit = { finish() },
                onInsetsChanged = { enable -> enableInsets(enable) },
            )
            webViewInterface = bridge
            addJavascriptInterface(bridge, "ksu")

            // Both managers expose this name to the bundled download helper.
            val downloadInterface = KsuDownloadInterface(this@WebUiActivity)
            ksuDownloadInterface = downloadInterface
            addJavascriptInterface(downloadInterface, "ksu_download")
            setDownloadListener { url, _, _, _, _ ->
                downloadInterface.openExternal(url)
            }

            setWebViewClient(webViewClient)
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?,
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    val intent = fileChooserParams?.createIntent()
                        ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" }
                    if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    return try {
                        fileChooserLauncher.launch(intent)
                        true
                    } catch (_: ActivityNotFoundException) {
                        filePathCallback?.onReceiveValue(null)
                        filePathCallback = null
                        false
                    }
                }

                override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                    // Page console chatter (debug/log) is noise; only failures are worth a line.
                    when (msg.messageLevel()) {
                        ConsoleMessage.MessageLevel.ERROR -> DiagLog.error(
                            "webui",
                            "console ${msg.message()} @${msg.sourceId()}:${msg.lineNumber()}",
                        )
                        ConsoleMessage.MessageLevel.WARNING -> DiagLog.warn(
                            "webui",
                            "console ${msg.message()} @${msg.sourceId()}:${msg.lineNumber()}",
                        )
                        else -> {}
                    }
                    return true
                }
            }
            DiagLog.info("webui", "opened $moduleName ($moduleId) from $webRoot")
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && downloadJs.isNotBlank()) {
                WebViewCompat.addDocumentStartJavaScript(
                    this,
                    "if (window.top === window) { $downloadJs }",
                    setOf("https://$WEBUI_HOST"),
                )
            }
            loadUrl("https://$WEBUI_HOST/index.html")
        }
    }

    /**
     * The page handles the window insets itself; drop the container padding and re-run the insets
     * pass (APatch's `WebUIActivity.enableInsets`).
     */
    private fun enableInsets(enable: Boolean = true) {
        runOnUiThread {
            if (isInsetsEnabled != enable) {
                isInsetsEnabled = enable
                container?.let { ViewCompat.requestApplyInsets(it) }
                updatePageInsets()
            }
        }
    }

    private fun updatePageInsets() {
        val view = webView ?: return
        if (view.url?.let { it.toUri().isWebUiOrigin() } != true) return
        val current = insets
        val values = listOf("top" to current.top, "right" to current.right,
            "bottom" to current.bottom, "left" to current.left)
        val assignments = values.joinToString("") { (side, value) ->
            if (isInsetsEnabled) "s.setProperty('--safe-area-inset-$side','${value}px');"
            else "s.removeProperty('--safe-area-inset-$side');"
        }
        view.evaluateJavascript("(function(){var s=document.documentElement?.style;if(s){$assignments}})();", null)
    }

    /**
     * The bundled KernelSU `download.js` helper, injected after each navigation so `a[download]`
     * clicks and blob URLs are routed through the `ksu_download` bridge.
     */
    private fun loadDownloadJs(): String = runCatching {
        assets.open("webview/download.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrDefault("")

    /** The bundled KernelSU `download.js`, read once and kept for repeated injection. */
    private val downloadJs by lazy { loadDownloadJs() }

    /**
     * Injects the download helper into the current page. `evaluateJavascript` posts to the
     * WebView's UI thread, so this also runs right after `loadUrl` without racing the page load.
     */
    private fun injectDownloadHelper() {
        val js = downloadJs
        if (js.isBlank()) return
        runCatching { webView?.evaluateJavascript(js, null) }
            .onFailure { DiagLog.warn("webui", "download helper injection failed: ${it.message}") }
    }

    /** Caches encoded icons for this WebUI; each response gets a fresh stream. */
    private fun iconResponse(pkg: String): WebResourceResponse? {
        val png = iconCache.get(pkg) ?: renderIcon(pkg)?.also { iconCache.put(pkg, it) }
            ?: return null
        return WebResourceResponse(
            "image/png", null, 200, "OK",
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(png),
        )
    }

    private fun renderIcon(pkg: String): ByteArray? {
        val drawable = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() ?: return null
        val bitmap = drawable.toSquareBitmap(512, 512)
        val output = ByteArrayOutputStream()
        return if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) output.toByteArray() else null
    }

    companion object {
        private const val WEBUI_HOST = "mui.kernelsu.org"

        private fun Uri.isWebUiOrigin(): Boolean =
            scheme == "https" && host == WEBUI_HOST && userInfo == null && (port == -1 || port == 443)

        private fun missingResource() = WebResourceResponse(
            "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)),
        )
        const val EXTRA_MODULE_ID = "module_id"
        const val EXTRA_MODULE_NAME = "module_name"
        const val EXTRA_WEB_ROOT = "web_root"

        fun intent(context: Context, moduleId: String, moduleName: String, webRoot: String): Intent =
            Intent(context, WebUiActivity::class.java)
                .putExtra(EXTRA_MODULE_ID, moduleId)
                .putExtra(EXTRA_MODULE_NAME, moduleName)
                .putExtra(EXTRA_WEB_ROOT, webRoot)
    }
}

/** Turns an activity result into the URI array a `ValueCallback` expects (APatch's file chooser logic). */
private fun pickedUris(resultCode: Int, data: Intent?): Array<Uri>? {
    if (resultCode != android.app.Activity.RESULT_OK || data == null) return null
    val clip = data.clipData
    return when {
        clip != null -> Array(clip.itemCount) { clip.getItemAt(it).uri }
        data.data != null -> arrayOf(data.data!!)
        else -> null
    }
}

/** Converts any [Drawable] (including adaptive icons) into a square [Bitmap] of the requested size. */
private fun Drawable.toSquareBitmap(width: Int, height: Int): Bitmap {
    if (this is BitmapDrawable && bitmap != null) {
        return bitmap.scale(width, height)
    }
    val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bitmap
}
