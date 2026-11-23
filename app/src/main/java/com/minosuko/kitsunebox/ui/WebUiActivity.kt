package com.minosuko.kitsunebox.ui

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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.minosuko.kitsunebox.R
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.core.PersistentRootShell
import com.minosuko.kitsunebox.core.Shell
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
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
    private var suFilePathHandler: SuFilePathHandler? = null

    /** Whether the WebView may go back in its own history (system back then navigates the page). */
    private var webCanGoBack = false
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    /** True once the page took over the window insets (`enableInsets` / `internal/insets.css`). */
    private var isInsetsEnabled = false
    private var insets = IntInsets()
    private var insetsContinuation: CancellableContinuation<Unit>? = null

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            filePathCallback?.onReceiveValue(pickedUris(result.resultCode, result.data))
            filePathCallback = null
        }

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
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

        // Warm the persistent root shell while the WebView is being created, so the first file
        // request does not also pay for the shell handshake (probe + PTY setup).
        lifecycleScope.launch(Dispatchers.IO) { runCatching { Shell.su("true") } }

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
        // Close any file streams the page left open.
        runCatching { webViewInterface?.dispose() }
        webViewInterface = null
        // Some pages call ksu.fullScreen(true) and never restore the bars themselves; without this
        // the status bar would stay hidden for the whole app after leaving the WebUI.
        KsuWebViewInterface.restoreSystemBars(this)
        // Like APatch's SuFilePathHandler.close(): never leak the WebUI's root shell. Our handler
        // reads every file through the app-wide persistent shell, so releasing it closes that.
        runCatching { PersistentRootShell.close() }
        suFilePathHandler = null
        // Never leave a pending file-chooser callback (it would leak the launcher's result).
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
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

    private suspend fun setupWebView() {
        val moduleId = intent.getStringExtra(EXTRA_MODULE_ID).orEmpty()
        if (moduleId.isBlank()) {
            finish()
            return
        }
        val moduleName = intent.getStringExtra(EXTRA_MODULE_NAME) ?: moduleId
        val webRoot = File(intent.getStringExtra(EXTRA_WEB_ROOT) ?: "/data/adb/modules/$moduleId/webroot")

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
            insets = IntInsets(
                top = (bar.top / density).roundToInt(),
                bottom = (bar.bottom / density).roundToInt(),
                left = (bar.left / density).roundToInt(),
                right = (bar.right / density).roundToInt(),
            )
            if (isInsetsEnabled) {
                view.setPadding(0, 0, 0, 0)
            } else {
                view.setPadding(bar.left, bar.top, bar.right, bar.bottom)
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
            .setDomain("mui.kernelsu.org")
            .addPathHandler(
                "/",
                SuFilePathHandler(
                    webRoot = webRoot,
                    insets = { insets },
                    colorScheme = ActiveMochiTheme.scheme,
                    onInsetsRequested = { enableInsets(true) },
                ).also { suFilePathHandler = it },
            )
            .build()

        val webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val url = request.url
                val scheme = url.scheme?.lowercase().orEmpty()
                // Our own domain: let the WebView load it normally so shouldInterceptRequest (and the
                // asset loader) serves it. Blindly calling loadUrl() here reloads the page a second
                // time and breaks some WebUIs' in-page navigation / history.
                if (url.host == "mui.kernelsu.org" && (scheme == "https" || scheme == "http")) {
                    return false
                }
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
                // Unknown/in-app schemes: let the WebView try to handle them.
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                val url = request.url
                // `ksu://icon/<pkg>`: module WebUIs request the app icon of a package (e.g. to show
                // which app a rule applies to). Serve it as a PNG, like APatch does.
                if (url.scheme.equals("ksu", ignoreCase = true) &&
                    url.host.equals("icon", ignoreCase = true)
                ) {
                    val pkg = url.path?.substring(1).orEmpty()
                    if (pkg.isNotBlank()) {
                        iconResponse(this@WebUiActivity, pkg)?.let { return it }
                    }
                }
                return assetLoader.shouldInterceptRequest(url)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                webCanGoBack = view?.canGoBack() == true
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
            // Modern module UIs (window.open credit links, mixed-content assets) expect these two;
            // the upstream managers default to them being off, but they are harmless otherwise.
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

            val bridge = KsuWebViewInterface(
                context = this@WebUiActivity,
                webView = this,
                moduleDir = webRoot.parentFile?.absolutePath.orEmpty(),
                onExit = { finish() },
                onInsetsChanged = { enable -> enableInsets(enable) },
            )
            webViewInterface = bridge
            addJavascriptInterface(bridge, "ksu")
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
            loadUrl("https://mui.kernelsu.org/index.html")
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
            }
        }
    }

    companion object {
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

/** Renders the given package's launcher icon to PNG bytes, for the `ksu://icon/<pkg>` requests module WebUIs make. */
private fun iconResponse(context: Context, pkg: String): WebResourceResponse? {
    val drawable: Drawable = runCatching {
        context.packageManager.getApplicationIcon(pkg)
    }.getOrNull() ?: return null
    val bitmap = drawable.toSquareBitmap(512, 512)
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    return WebResourceResponse(
        "image/png", null, 200, "OK",
        mapOf("Access-Control-Allow-Origin" to "*"),
        ByteArrayInputStream(out.toByteArray()),
    )
}

/** Converts any [Drawable] (including adaptive icons) into a square [Bitmap] of the requested size. */
private fun Drawable.toSquareBitmap(width: Int, height: Int): Bitmap {
    if (this is BitmapDrawable && bitmap != null) {
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }
    val bitmap = android.graphics.Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bitmap
}
