package com.minosuko.kitsunebox.core

import android.content.Context
import com.minosuko.kitsunebox.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import com.minosuko.kitsunebox.i18n.tr

/** A Magisk / KernelSU / APatch module installed on the device (read from module.prop). */
data class InstalledModule(
    val id: String,
    val name: String,
    val version: String?,
    val versionCode: Long?,
    /** The author of the module (module.prop `author`), shown on the KernelSU-style big card. */
    val author: String? = null,
    /** A short one-line description (module.prop `description`), shown on the KernelSU-style big card. */
    val description: String? = null,
    /** The updateJson in module.prop, the metadata URL agreed on by the Magisk module-update convention. */
    val updateJson: String?,
    val propPath: String,
    /** Whether the module is enabled (no `disable` marker in its directory). */
    val enabled: Boolean = true,
    /** Whether the module ships a web interface (a `webroot` or `webui` directory in its module folder). */
    val hasWebUi: Boolean = false,
    /** The absolute directory that holds the WebUI (`.../webroot` or `.../webui`), or null when it ships none. */
    val webUiDir: String? = null,
    /** Absolute path to a `banner.png`/`banner.webp` shipped by the module (shown like KernelSU's module banner). */
    val bannerPath: String? = null,
    /** Whether the module ships an `action.sh` (or `<id>.lua`) that can be run from the card. */
    val hasAction: Boolean = false,
    /** Absolute path to the module's `action.sh`, or null (used to run the action). */
    val actionPath: String? = null,
    /** Whether a pending `remove` marker exists (removal applies after reboot and can still be undone). */
    val pendingRemove: Boolean = false,
    /** True when this module was installed this boot session and has not been activated by a reboot yet. */
    val awaitingReboot: Boolean = false,
)

/** A piece of update information obtained by comparing updateJson with the GitHub Release. */
data class ModuleUpdateItem(
    val module: InstalledModule,
    val latestVersion: String? = null,
    val latestVersionCode: Long? = null,
    val zipUrl: String? = null,
    val changelog: String? = null,
    val releaseUrl: String? = null,
    /** Where the version info came from: updateJson / GitHub Release / both. */
    val source: String? = null,
    val hasUpdate: Boolean = false,
    val error: String? = null,
) {
    val canDownload: Boolean get() = zipUrl != null && error == null
}

/** A module zip already downloaded into the app private directory. */
data class DownloadedModule(
    val name: String,
    val path: String,
    val size: Long,
    val modifiedAt: Long,
)

object ModuleUpdateChecker {

    /** Scans all module.prop in one su call, to avoid starting a process per module. */
    suspend fun scan(rootAvailable: Boolean): Pair<List<InstalledModule>, String?> {
        if (!rootAvailable) return emptyList<InstalledModule>() to tr("Root permission not granted; cannot read /data/adb/modules")

        val result = Shell.su(
            """
            for f in /data/adb/modules/*/module.prop; do
              [ -f "${'$'}f" ] || continue
              echo "PROP_START|${'$'}f"
              cat "${'$'}f"
              if [ -f "${'$'}{f%/*}/disable" ]; then echo "PROP_DISABLED|1"; else echo "PROP_DISABLED|0"; fi
              if [ -f "${'$'}{f%/*}/remove" ]; then echo "PROP_REMOVE|1"; else echo "PROP_REMOVE|0"; fi
              if [ -f "${'$'}{f%/*}/action.sh" ]; then echo "PROP_ACTION|${'$'}{f%/*}/action.sh"
              elif [ -f "${'$'}{f%/*}/action.lua" ]; then echo "PROP_ACTION|${'$'}{f%/*}/action.lua"; fi
              if [ -d "${'$'}{f%/*}/webroot" ]; then echo "PROP_WEBUI|1"; echo "PROP_WEBUI_DIR|${'$'}{f%/*}/webroot"
              elif [ -d "${'$'}{f%/*}/webui" ]; then echo "PROP_WEBUI|1"; echo "PROP_WEBUI_DIR|${'$'}{f%/*}/webui"
              else echo "PROP_WEBUI|0"; fi
              for b in "${'$'}{f%/*}/banner.png" "${'$'}{f%/*}/banner.webp" "${'$'}{f%/*}/webroot/banner.png" "${'$'}{f%/*}/webui/banner.png"; do
                if [ -f "${'$'}b" ]; then echo "PROP_BANNER|${'$'}b"; break; fi
              done
              echo "PROP_END"
            done
            echo SCAN_END
            """.trimIndent(),
        )
        if (!result.ok) return emptyList<InstalledModule>() to tr("Failed to read the module directory: {0}", result.brief())

        val modules = mutableListOf<InstalledModule>()
        var currentPath: String? = null
        var disabled = false
        var hasWebUi = false
        var webUiDir: String? = null
        var bannerPath: String? = null
        var actionPath: String? = null
        var pendingRemove = false
        val props = mutableMapOf<String, String>()
        for (line in result.out.lineSequence()) {
            when {
                line.startsWith("PROP_START|") -> {
                    currentPath = line.substringAfter("PROP_START|")
                    disabled = false
                    hasWebUi = false
                    webUiDir = null
                    bannerPath = null
                    actionPath = null
                    pendingRemove = false
                    props.clear()
                }

                line.startsWith("PROP_DISABLED|") -> {
                    disabled = line.substringAfter("PROP_DISABLED|") == "1"
                }

                line.startsWith("PROP_REMOVE|") -> {
                    pendingRemove = line.substringAfter("PROP_REMOVE|") == "1"
                }

                line.startsWith("PROP_ACTION|") -> {
                    actionPath = line.substringAfter("PROP_ACTION|").trim().ifBlank { null }
                }

                line.startsWith("PROP_WEBUI|") -> {
                    hasWebUi = line.substringAfter("PROP_WEBUI|") == "1"
                }

                line.startsWith("PROP_WEBUI_DIR|") -> {
                    webUiDir = line.substringAfter("PROP_WEBUI_DIR|").trim().ifBlank { null }
                }

                line.startsWith("PROP_BANNER|") -> {
                    bannerPath = line.substringAfter("PROP_BANNER|").trim().ifBlank { null }
                }

                line == "PROP_END" -> {
                    val id = props["id"].orEmpty().ifBlank {
                        currentPath?.substringBeforeLast('/')?.substringAfterLast('/').orEmpty()
                    }
                    if (id.isNotBlank()) {
                        modules += InstalledModule(
                            id = id,
                            name = props["name"].orEmpty().ifBlank { id },
                            version = props["version"]?.trim(),
                            versionCode = props["versionCode"]?.trim()?.toLongOrNull(),
                            author = props["author"]?.trim()?.takeIf { it.isNotBlank() },
                            description = props["description"]?.trim()?.takeIf { it.isNotBlank() },
                            updateJson = props["updateJson"]?.trim()?.takeIf { it.startsWith("http") },
                            propPath = currentPath.orEmpty(),
                            enabled = !disabled,
                            hasWebUi = hasWebUi,
                            webUiDir = webUiDir,
                            bannerPath = bannerPath,
                            hasAction = actionPath != null,
                            actionPath = actionPath,
                            pendingRemove = pendingRemove,
                        )
                    }
                    currentPath = null
                    props.clear()
                }

                currentPath != null -> {
                    val idx = line.indexOf('=')
                    if (idx > 0) props[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
                }
            }
        }
        DiagLog.info("update", tr("Scanned {0} modules", modules.size))
        return modules.distinctBy { it.id } to null
    }

    /**
     * Checks each module against its update source: first reads the updateJson in module.prop (the Magisk standard field), then infers
     * a GitHub repo from the URL and reads the latest Release's tag and zip assets. When neither yields reliable version info a reason is noted;
     * "couldn't read" is never treated as "there is an update".
     */
    suspend fun check(
        modules: List<InstalledModule>,
        /** Called back once for each module checked (done, total), used for the live progress in the UI. */
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): List<ModuleUpdateItem> = withContext(Dispatchers.IO) {
        // Each module needs 1~2 network requests; doing them serially would make N modules wait N times as long.
        val total = modules.size
        val done = AtomicInteger(0)
        onProgress?.invoke(0, total)
        val items = coroutineScope {
            modules.map { module ->
                async {
                    val item = resolve(module)
                    onProgress?.invoke(done.incrementAndGet(), total)
                    item
                }
            }.awaitAll()
        }
        // Ones with updates come first; those without an updateJson or that can't be checked sink to the bottom.
        items.sortedWith(
            compareByDescending<ModuleUpdateItem> { rank(it) }
                .thenBy { it.module.name.lowercase() },
        )
    }

    private fun rank(item: ModuleUpdateItem): Int = when {
        item.hasUpdate -> 3
        item.module.updateJson.isNullOrBlank() -> 0
        item.error != null -> 1
        else -> 2
    }

    private suspend fun resolve(module: InstalledModule): ModuleUpdateItem {
        if (module.updateJson.isNullOrBlank()) {
            return ModuleUpdateItem(module, error = tr("The module provides no updateJson; updates cannot be checked automatically"))
        }

        var jsonVersion: String? = null
        var jsonCode: Long? = null
        var jsonZip: String? = null
        var jsonError: String? = null

        try {
            val json = JSONObject(Http.getText(module.updateJson))
            jsonVersion = json.optString("version").takeIf { it.isNotBlank() }
            jsonCode = json.optString("versionCode").toLongOrNull()
            jsonZip = json.optString("zipUrl").takeIf { it.startsWith("http") }
        } catch (t: Throwable) {
            jsonError = tr("Failed to read updateJson: {0}: {1}", t.javaClass.simpleName, t.message)
            DiagLog.warn("update", tr("{0} updateJson failed: {1}", module.id, t.message))
        }

        // Cross-check against the GitHub Release: infer owner/repo from the updateJson address or the zipUrl.
        var releaseTag: String? = null
        var releaseZip: String? = null
        var releaseUrl: String? = null
        var releaseNote: String? = null
        val repo = repoOf(module.updateJson) ?: jsonZip?.let(::repoOf)
        if (repo != null) {
            try {
                val text = Http.getText("https://api.github.com/repos/$repo/releases/latest")
                val release = JSONObject(text)
                releaseTag = release.optString("tag_name").takeIf { it.isNotBlank() }
                releaseUrl = release.optString("html_url").takeIf { it.isNotBlank() }
                releaseNote = release.optString("name").takeIf { it.isNotBlank() }
                val assets = release.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val url = assets.optJSONObject(i)?.optString("browser_download_url").orEmpty()
                        if (url.endsWith(".zip", ignoreCase = true)) {
                            releaseZip = url
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                // GitHub is only a cross-check; its failure does not overwrite the updateJson result.
                DiagLog.warn("update", tr("{0} GitHub Release query failed: {1}", module.id, t.message))
            }
        }

        val latestVersion = releaseTag ?: jsonVersion ?: releaseNote
        val latestCode = jsonCode
        val zip = releaseZip ?: jsonZip
        val sources = buildList {
            if (jsonVersion != null || jsonZip != null) add("updateJson")
            if (releaseTag != null || releaseZip != null) add("GitHub Release")
        }
        if (latestVersion == null && latestCode == null && zip == null) {
            return ModuleUpdateItem(module, error = jsonError ?: tr("The update source returned no version information"))
        }

        // Downloading is allowed whenever any source is available; an updateJson failure degrades to a hint rather than blocking the user.
        val hasUpdate = newerThan(module, latestVersion, latestCode)
        return ModuleUpdateItem(
            module = module,
            latestVersion = latestVersion,
            latestVersionCode = latestCode,
            zipUrl = zip,
            changelog = null,
            releaseUrl = releaseUrl,
            source = sources.joinToString(" + ").ifBlank { null },
            hasUpdate = hasUpdate,
        )
    }

    private fun newerThan(module: InstalledModule, version: String?, code: Long?): Boolean {
        if (code != null && module.versionCode != null) return code > module.versionCode
        val current = module.version?.trim()?.removePrefix("v").orEmpty()
        val latest = version?.trim()?.removePrefix("v").orEmpty()
        if (current.isBlank() || latest.isBlank()) return false
        return current != latest
    }

    private val githubRepo = Regex("""github\.com[/:]([^/]+)/([^/#?]+)""")
    private val rawRepo = Regex("""raw\.githubusercontent\.com/([^/]+)/([^/]+)/""")

    fun repoOf(url: String?): String? {
        if (url == null) return null
        val m = githubRepo.find(url)
        if (m != null) return "${m.groupValues[1]}/${m.groupValues[2].removeSuffix(".git")}"
        val r = rawRepo.find(url)
        if (r != null) return "${r.groupValues[1]}/${r.groupValues[2]}"
        return null
    }
}

/** Downloaded zips live only in the app private directory; they are never written to /data/adb and need no extra permission. */
object ModuleDownloadStore {

    fun dir(context: Context): File = File(context.filesDir, "module-updates").apply { mkdirs() }

    fun list(context: Context): List<DownloadedModule> =
        dir(context).listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".zip", ignoreCase = true) }
            .map {
                DownloadedModule(
                    name = it.name,
                    path = it.absolutePath,
                    size = it.length(),
                    modifiedAt = it.lastModified(),
                )
            }
            .sortedByDescending { it.modifiedAt }

    suspend fun save(context: Context, fileName: String, bytes: ByteArray): File =
        withContext(Dispatchers.IO) {
            val safe = fileName.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            val file = File(dir(context), safe)
            file.writeBytes(bytes)
            DiagLog.info("update", tr("Downloaded {0} ({1}B) to the app's private directory", safe, bytes.size))
            file
        }

    fun delete(path: String): Boolean = runCatching { File(path).delete() }.getOrDefault(false)

    fun clear(context: Context): Int {
        val files = list(context)
        return files.count { delete(it.path) }
    }

    fun safeFileName(moduleId: String, version: String?): String =
        "${moduleId.replace(Regex("""[^A-Za-z0-9._-]"""), "_")}-${version ?: "latest"}.zip"

    /** Finds the most recent downloaded zip for a module (file name is generated as `<moduleId>-<version>.zip`). */
    fun forModule(files: List<DownloadedModule>, moduleId: String): DownloadedModule? {
        val prefix = moduleId.replace(Regex("""[^A-Za-z0-9._-]"""), "_") + "-"
        return files.firstOrNull { it.name.startsWith(prefix) }
    }
}

/**
 * Generates the content Uri for "open": the zip is in the app private directory, so it must be temporarily granted to an external app via FileProvider.
 * Returns null if the file no longer exists.
 */
fun moduleFileUri(context: Context, file: DownloadedModule): android.net.Uri? =
    runCatching {
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            File(file.path),
        )
    }.getOrNull()
