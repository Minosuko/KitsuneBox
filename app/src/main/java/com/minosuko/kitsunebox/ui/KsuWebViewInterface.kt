package com.minosuko.kitsunebox.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Toast
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.core.Shell
import com.minosuko.kitsunebox.core.shQuote
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The `ksu` JavaScript bridge injected into a module's WebUI, mirroring the APatch / KernelSU manager
 * (their `WebViewInterface`). Module web interfaces call `ksu.exec(...)`, `ksu.toast(...)`,
 * `ksu.spawn(...)`, `ksu.moduleInfo()`, `ksu.listPackages(...)` etc.; without this bridge the page
 * throws "ksu is not defined" and the WebUI fails to render.
 *
 * Every method runs on the WebView's JavaBridge thread, so blocking root calls are acceptable here
 * (the same way the upstream managers implement it).
 */
/** Module WebUI batch scripts (DB copies + sqlite3 sweeps) need far more than the 20s default. */
private const val WEBUI_EXEC_TIMEOUT_MS = 90_000L

class KsuWebViewInterface(
    private val context: Context,
    private val webView: WebView,
    /** The module's root directory (the parent of its `webroot`), reported by [moduleInfo]. */
    private val moduleDir: String = "",
    /** Called when the page asks to close itself via `ksu.exit()`. */
    private val onExit: () -> Unit = {},
    /** Called when the page asks to handle the window insets itself (`enableEdgeToEdge`/`enableInsets`). */
    private val onInsetsChanged: (Boolean) -> Unit = {},
) {

    /** Nested `ksu.io()` API (`KernelSU >= 3.3.1`), used by modern module WebUIs to read/write files. */
    private val ioApi = KsuIoInterface()

    /** Nested `ksu.pm()` API, the multi-user-aware replacement for `listPackages`/`getPackagesInfo`. */
    private val pmApi = KsuPmInterface(context)

    // KernelSU runs WebUI commands in the global mount namespace. A root shell in
    // the app's namespace can still miss files hidden by Android's app-data isolation.
    private val shellCommand by lazy {
        val globalShell = arrayOf("su", "-mm", "-c")
        val probe = runBlocking {
            Shell.exec(globalShell + "id -u")
        }
        if (probe.ok && probe.out.trim() == "0") globalShell else arrayOf("su", "-c")
    }

    private suspend fun runWebUiCommand(script: String) =
        Shell.exec(shellCommand + script, timeoutMs = WEBUI_EXEC_TIMEOUT_MS)

    /** Closes any file streams the page left open; call when the WebUI goes away. */
    fun dispose() {
        runCatching { ioApi.dispose() }
    }

    /**
     * `ksu.exec`, in every signature module WebUIs use:
     *  - `ksu.exec(cmd)` → the full command is run and its stdout is returned synchronously;
     *  - `ksu.exec(cmd, callback)` → the old KernelSU two-argument form (the second argument is the
     *    callback name, not an options object);
     *  - `ksu.exec(cmd, options, callback)` → the current KernelSU / APatch form.
     *
     * This is deliberately **one** method taking nullable parameters instead of three overloads.
     * Android's JavaScript bridge keeps only a single method per name (its method table is keyed by
     * name), so with overloads the bridge may bind `exec` to the one-argument version and every
     * `ksu.exec(cmd, options, callback)` call then fails before the command runs — or, worse, the
     * bridge picks a signature the page does not match and the page's promise never settles. One
     * method that tolerates missing arguments behaves identically for all three forms.
     */
    @JavascriptInterface
    fun exec(cmd: String?, options: String?, callbackFunc: String?): String {
        // `ksu.exec(cmd, callback)`: the second argument is a callback name, not an options object.
        val secondIsOptions = options != null && options.trimStart().startsWith("{")
        val callback = callbackFunc ?: options?.takeIf { !secondIsOptions }
        val cmdOptions = if (callbackFunc != null) options else options.takeIf { secondIsOptions }
        // Module WebUIs (VD Google et al.) run long batch scripts - database copies plus dozens of
        // sqlite3/grep queries - that comfortably exceed the app-wide 20s shell timeout; a timeout
        // kills the process mid-script and surfaces as a bare "err 1" in the page. Give them 90s.
        val script = buildCommand(cmd.orEmpty(), cmdOptions)
        val result = runBlocking { runWebUiCommand(script) }
        if (result.code != 0 && !benignFailure(script, result)) {
            // Log the command head too: "exit=1" alone (e.g. `cat` on a missing file) is common and
            // benign; the stderr + command make the real failures identifiable in Diagnostics.
            DiagLog.warn(
                "webui",
                "exec exit=${result.code} cmd=${cmd.orEmpty().take(300)} err=${result.err.trim().take(300)}",
            )
        }
        if (!callback.isNullOrBlank()) {
            postJs(
                "(function(){try{$callback(${result.code},${
                    JSONObject.quote(result.out.trimEnd())
                },${JSONObject.quote(result.err.trimEnd())});return 'ok';}" +
                    "catch(e){console.error('exec callback',e);return 'error: '+e}})();",
            )
        }
        return result.out
    }

    /**
     * Streaming exec. Mirrors APatch/KernelSU: the callback object the module passes has `stdout`
     * and `stderr` emitters (each emits `data`) plus an `exit` event, and an `error` event on a
     * non-zero exit code. We run the command to completion and emit the captured streams.
     */
    @JavascriptInterface
    fun spawn(command: String?, args: String?, options: String?, callbackFunc: String?) {
        val built = buildString {
            append(command.orEmpty())
            runCatching {
                if (!args.isNullOrBlank()) {
                    val array = JSONArray(args)
                    for (i in 0 until array.length()) {
                        append(' ').append(array.getString(i))
                    }
                }
            }
        }
        if (callbackFunc.isNullOrBlank()) {
            Thread { runCatching { runBlocking { runWebUiCommand(buildCommand(built, options)) } } }
                .apply { isDaemon = true }
                .start()
            return
        }
        val finalCommand = buildCommand(built, options)
        Thread {
            val result = runBlocking { runWebUiCommand(finalCommand) }
            if (result.code != 0) {
                DiagLog.warn(
                    "webui",
                    "spawn exit=${result.code} cmd=${finalCommand.take(300)} err=${result.err.trim().take(300)}",
                )
            }
            if (result.out.isNotEmpty()) {
                postJs(
                    "(function(){try{$callbackFunc.stdout.emit('data',${JSONObject.quote(result.out)});return 'ok';" +
                        "}catch(e){console.error('emitData',e);return 'error: '+e}})();",
                )
            }
            if (result.err.isNotEmpty()) {
                postJs(
                    "(function(){try{$callbackFunc.stderr.emit('data',${JSONObject.quote(result.err)});return 'ok';" +
                        "}catch(e){console.error('emitData',e);return 'error: '+e}})();",
                )
            }
            postJs(
                "(function(){try{$callbackFunc.emit('exit',${result.code});return 'ok';" +
                    "}catch(e){console.error('emitExit',e);return 'error: '+e}})();",
            )
            if (result.code != 0) {
                postJs(
                    "(function(){try{var err=new Error();err.exitCode=${result.code};err.message=${
                        JSONObject.quote(result.err)
                    };$callbackFunc.emit('error',err);return 'ok';}catch(e){console.error('emitErr',e);" +
                        "return 'error: '+e}})();",
                )
            }
        }.apply { isDaemon = true }.start()
    }

    @JavascriptInterface
    fun toast(msg: String?) {
        val text = msg ?: return
        webView.post { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }

    @JavascriptInterface
    fun fullScreen(enable: Boolean?) {
        val on = enable ?: true
        val activity = context as? Activity ?: return
        activity.runOnUiThread {
            runCatching {
                val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
                if (on) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                    controller.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        enableEdgeToEdge(on)
    }

    companion object {
        /**
         * Restores the system status/navigation bars. Called when leaving a WebUI: some pages call
         * `ksu.fullScreen(true)` and never restore it, which used to leave the status bar hidden after
         * exiting the WebUI. This unconditionally shows the bars on the UI thread.
         */
        fun restoreSystemBars(context: Context) {
            val activity = context as? Activity ?: return
            activity.runOnUiThread {
                runCatching {
                    val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    /** The page handles the window insets itself; the manager stops padding the container. */
    @JavascriptInterface
    fun enableInsets(enable: Boolean?) {
        onInsetsChanged(enable ?: true)
    }

    /** Newer KernelSU name for [enableInsets]; kept as an alias so modules calling either work. */
    @JavascriptInterface
    fun enableEdgeToEdge(enable: Boolean?) {
        onInsetsChanged(enable ?: true)
    }

    /** The nested file API (`ksu.io()`) modern module WebUIs use. */
    @JavascriptInterface
    fun io(): KsuIoInterface = ioApi

    /** The nested package-manager API (`ksu.pm()`). */
    @JavascriptInterface
    fun pm(): KsuPmInterface = pmApi

    /**
     * The current module's metadata. KernelSU / APatch return the module's own `module.prop` fields
     * plus `moduleDir`, so pages can show the name/version without shelling out for them.
     */
    @JavascriptInterface
    fun moduleInfo(): String {
        val obj = JSONObject()
        obj.put("moduleDir", moduleDir)
        val id = if (moduleDir.isNotBlank()) File(moduleDir).name else ""
        obj.put("id", id)
        if (moduleDir.isBlank()) return obj.toString()

        val propText = runBlocking {
            Shell.su("cat ${shQuote("$moduleDir/module.prop")} 2>/dev/null")
        }.out
        parseModuleProp(propText).forEach { (key, value) ->
            when (key) {
                "versionCode" -> value.toLongOrNull()?.let { obj.put(key, it) } ?: obj.put(key, value)
                "id", "name", "version", "author", "description", "updateJson" -> obj.put(key, value)
            }
        }
        return obj.toString()
    }

    /** Parses `key=value` lines from a `module.prop`, ignoring comments and blanks. */
    private fun parseModuleProp(text: String): Map<String, String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
            .associate { line ->
                line.substringBefore('=').trim() to line.substringAfter('=').trim()
            }

    /** Lets a page close the WebUI (KernelSU/APatch expose `ksu.exit()`). */
    @JavascriptInterface
    fun exit() {
        webView.post { onExit() }
    }

    @JavascriptInterface
    fun listPackages(type: String): String {
        val pm = context.packageManager
        val array = JSONArray()
        runCatching {
            pm.getInstalledApplications(0).forEach { app ->
                val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val include = when (type.lowercase()) {
                    "system" -> isSystem
                    "user" -> !isSystem
                    else -> true
                }
                if (include) array.put(app.packageName)
            }
        }
        return array.toString()
    }

    @JavascriptInterface
    fun getPackagesInfo(packageNamesJson: String): String {
        val pm = context.packageManager
        val array = JSONArray()
        val names = runCatching { JSONArray(packageNamesJson) }.getOrNull() ?: return "[]"
        for (i in 0 until names.length()) {
            val pkgName = names.optString(i)
            val obj = JSONObject()
            val appInfo = runCatching { pm.getApplicationInfo(pkgName, 0) }.getOrNull()
            if (appInfo != null) {
                obj.put("packageName", pkgName)
                obj.put("appLabel", runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkgName))
                val pkgInfo = runCatching { pm.getPackageInfo(pkgName, 0) }.getOrNull()
                obj.put("versionName", pkgInfo?.versionName ?: "")
                obj.put(
                    "versionCode",
                    pkgInfo?.let {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode
                        else @Suppress("DEPRECATION") it.versionCode.toLong()
                    } ?: 0L,
                )
                obj.put("isSystem", (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                obj.put("uid", appInfo.uid)
            } else {
                obj.put("packageName", pkgName)
                obj.put("error", "Package not found or inaccessible")
            }
            array.put(obj)
        }
        return array.toString()
    }

    /**
     * Runs [js] in the page.
     *
     * `WebView.loadUrl("javascript:…")` is what the upstream managers use, but it treats the script as
     * a URL: the code is percent-decoded, a `#` in a command's stdout truncates it, and several WebView
     * builds silently drop the call when it is made while the page is still finishing. A module's
     * `ksu.exec(cmd, options, callback)` then runs (the command is visible in Diagnostics) yet the
     * callback never fires, leaving pages such as ReZygisk and mountify on their loading state forever.
     * `evaluateJavascript` executes the script verbatim instead, so the result always reaches the page.
     * The old `loadUrl` form is kept as a fallback for WebViews that refuse `evaluateJavascript`.
     */
    private fun postJs(js: String) {
        webView.post {
            val evaluated = runCatching {
                webView.evaluateJavascript(js) { result ->
                    // The wrappers return the string "ok" on success and "error: …" when the page's
                    // own callback threw. `null` means the script never ran in the page at all, which
                    // is the difference between "the module's JS is broken" and "our bridge is".
                    val text = result?.removeSurrounding("\"")
                    if (text == null || text == "null") {
                        DiagLog.warn("webui", "callback script did not run in the page (no result)")
                    } else if (text != "ok") {
                        DiagLog.warn("webui", "callback script result: $text")
                    }
                }
            }
            if (evaluated.isFailure) {
                DiagLog.warn("webui", "evaluateJavascript failed (${evaluated.exceptionOrNull()?.message}); using loadUrl")
                runCatching { webView.loadUrl("javascript:$js") }
            }
        }
    }

    /**
     * True for the routine "probe a file that may not exist yet" failures module WebUIs generate on
     * purpose: the script silences its own stderr (`2>/dev/null`) and the module handles the
     * non-zero exit (VDLiveUpdate's `cat journal.json` before the first update, and friends). They
     * would otherwise spam Diagnostics with meaningless `exec exit=1` entries.
     */
    private fun benignFailure(script: String, result: com.minosuko.kitsunebox.core.ShellResult): Boolean =
        result.err.isBlank() && script.contains("2>/dev/null")

    /** Builds `cd <cwd>; export k=v; <cmd>` from the KernelSU/APatch `options` JSON. */
    private fun buildCommand(cmd: String, options: String?): String {
        val opts = runCatching { if (options.isNullOrBlank()) JSONObject() else JSONObject(options) }
            .getOrDefault(JSONObject())
        val sb = StringBuilder()
        opts.optString("cwd").takeIf { it.isNotBlank() }?.let { sb.append("cd ").append(shQuote(it)).append(";") }
        opts.optJSONObject("env")?.let { env ->
            env.keys().forEach { key ->
                sb.append("export ").append(key).append('=').append(shQuote(env.getString(key))).append(';')
            }
        }
        sb.append(cmd)
        return sb.toString()
    }
}
