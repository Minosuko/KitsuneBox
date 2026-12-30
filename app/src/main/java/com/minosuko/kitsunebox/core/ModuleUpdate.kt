package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.data.GitHubReleases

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
    /** File identity from the module scan, so replacing a banner invalidates its cached bitmap. */
    val bannerRevision: String? = null,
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
    /** SHA-256 recorded at download time; null for zips downloaded by older builds. */
    val sha256: String? = null,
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
              # Some module.prop files have no trailing newline; without this the next marker would be
              # glued onto the last prop line and could even leak into the displayed module name.
              echo ""
              if [ -f "${'$'}{f%/*}/disable" ]; then echo "PROP_DISABLED|1"; else echo "PROP_DISABLED|0"; fi
              if [ -f "${'$'}{f%/*}/remove" ]; then echo "PROP_REMOVE|1"; else echo "PROP_REMOVE|0"; fi
              if [ -f "${'$'}{f%/*}/action.sh" ]; then echo "PROP_ACTION|${'$'}{f%/*}/action.sh"
              elif [ -f "${'$'}{f%/*}/action.lua" ]; then echo "PROP_ACTION|${'$'}{f%/*}/action.lua"; fi
              if [ -d "${'$'}{f%/*}/webroot" ]; then echo "PROP_WEBUI|1"; echo "PROP_WEBUI_DIR|${'$'}{f%/*}/webroot"
              elif [ -d "${'$'}{f%/*}/webui" ]; then echo "PROP_WEBUI|1"; echo "PROP_WEBUI_DIR|${'$'}{f%/*}/webui"
              else echo "PROP_WEBUI|0"; fi
              for b in "${'$'}{f%/*}/banner.png" "${'$'}{f%/*}/banner.webp" "${'$'}{f%/*}/webroot/banner.png" "${'$'}{f%/*}/webui/banner.png"; do
                if [ -f "${'$'}b" ]; then
                  echo "PROP_BANNER|${'$'}b"
                  echo "PROP_BANNER_REV|${'$'}(stat -L -c '%y:%s:%i' "${'$'}b" 2>/dev/null)"
                  break
                fi
              done
              echo "PROP_END"
            done
            echo SCAN_END
            """.trimIndent(),
        )
        if (!result.ok) return emptyList<InstalledModule>() to tr("Failed to read the module directory: {0}", result.brief())

        val modules = parseModules(result.out)
        DiagLog.info("update", tr("Scanned {0} modules", modules.size))
        return modules.distinctBy { it.id } to null
    }

    /**
     * Pure parser for the module scan output, so marker handling can be unit-tested without Root.
     *
     * Marker lines are expected on their own lines. Some older module.prop files lack a trailing
     * newline, so the next marker could be glued onto the last prop line; [splitGluedPropMarkers]
     * splits those back apart so no raw marker ever reaches the UI.
     */
    internal fun parseModules(body: String): List<InstalledModule> {
        val modules = mutableListOf<InstalledModule>()
        var currentPath: String? = null
        var disabled = false
        var hasWebUi = false
        var webUiDir: String? = null
        var bannerPath: String? = null
        var bannerRevision: String? = null
        var actionPath: String? = null
        var pendingRemove = false
        val props = mutableMapOf<String, String>()

        for (rawLine in body.lineSequence()) {
            for (line in splitGluedPropMarkers(rawLine)) {
                when {
                    line.startsWith("PROP_START|") -> {
                        currentPath = line.substringAfter("PROP_START|")
                        disabled = false
                        hasWebUi = false
                        webUiDir = null
                        bannerPath = null
                        bannerRevision = null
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

                    line.startsWith("PROP_BANNER_REV|") -> {
                        bannerRevision = line.substringAfter("PROP_BANNER_REV|").trim().ifBlank { null }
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
                                bannerRevision = bannerRevision,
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
        }
        return modules
    }

    private val PROP_MARKER_PREFIXES = listOf(
        "PROP_DISABLED|",
        "PROP_REMOVE|",
        "PROP_ACTION|",
        "PROP_WEBUI_DIR|",
        "PROP_WEBUI|",
        "PROP_BANNER_REV|",
        "PROP_BANNER|",
    )

    /**
     * Splits a prop line that got a scan marker glued onto it (module.prop without a trailing
     * newline). Marker lines that already start on their own are returned unchanged.
     */
    internal fun splitGluedPropMarkers(line: String): List<String> {
        if (line.startsWith("PROP_")) return listOf(line)
        val first = PROP_MARKER_PREFIXES
            .map { line.indexOf(it) }
            .filter { it > 0 }
            .minOrNull()
            ?: return listOf(line)
        val head = line.substring(0, first).trimEnd()
        val tail = line.substring(first)
        return listOf(head) + splitGluedPropMarkers(tail)
    }

    /**
     * Checks each module against its update source: first reads the updateJson in module.prop (the Magisk standard field), then infers
     * a GitHub repo from the URL and reads the latest Release's tag and zip assets. When neither yields reliable version info a reason is noted;
     * "couldn't read" is never treated as "there is an update".
     */
    suspend fun check(
        context: Context,
        modules: List<InstalledModule>,
        manual: Boolean,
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
                    val item = resolve(context, module, manual)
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

    private suspend fun resolve(context: Context, module: InstalledModule, manual: Boolean): ModuleUpdateItem {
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
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Exception) {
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
                val text = GitHubReleases.get(context, repo, manual)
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
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                // GitHub is only a cross-check; its failure does not overwrite the updateJson result.
                // Surface the anonymous-quota case distinctly so users understand the silent result.
                if (t is GitHubReleases.RateLimited) {
                    DiagLog.warn("update", tr("{0} GitHub API rate limited; skipping cross-check", module.id))
                } else {
                    DiagLog.warn("update", tr("{0} GitHub Release query failed: {1}", module.id, t.message))
                }
            }
        }

        val jsonIsNewer = jsonVersion != null && releaseTag != null &&
            (compareVersions(jsonVersion, releaseTag) ?: 0) > 0
        val latestVersion = if (jsonIsNewer) jsonVersion else releaseTag ?: jsonVersion ?: releaseNote
        val latestCode = jsonCode
        val zip = if (jsonIsNewer) jsonZip else releaseZip ?: jsonZip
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
        // Numeric-aware comparison: "2.5" vs "2.4" and "v1.0" vs "1.0.0" must not be decided by
        // plain string inequality (which would flag equal versions as updates or miss real ones).
        val cmp = compareVersions(current, latest) ?: return false
        return cmp < 0
    }

    /**
     * Numeric version comparison returning -1 / 0 / 1. Falls back to string comparison when either
     * side is not fully numeric (pre-release tags etc.); returns null only if both are empty.
     * Shared with the in-app update check (app version vs. latest release tag).
     */
    fun compareVersions(a: String, b: String): Int? {
        val partsA = a.split('.', '-', '_').map { it.toIntOrNull() }
        val partsB = b.split('.', '-', '_').map { it.toIntOrNull() }
        if (partsA.any { it == null } || partsB.any { it == null }) {
            val byString = a.compareTo(b)
            return if (byString < 0) -1 else if (byString > 0) 1 else 0
        }
        val n = maxOf(partsA.size, partsB.size)
        for (i in 0 until n) {
            val x = partsA.getOrNull(i) ?: 0
            val y = partsB.getOrNull(i) ?: 0
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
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

    /** Each zip keeps a `.sha256` sidecar so later reuse can verify the archive. */
    private fun sidecarOf(zip: File): File = File(zip.parentFile, "${zip.name}.sha256")

    private fun readSidecar(zip: File): String? = runCatching {
        val file = sidecarOf(zip)
        if (!file.isFile) return null
        file.readText().trim().takeIf { it.length == 64 }
    }.getOrNull()

    fun list(context: Context): List<DownloadedModule> =
        dir(context).listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".zip", ignoreCase = true) }
            .map {
                DownloadedModule(
                    name = it.name,
                    path = it.absolutePath,
                    size = it.length(),
                    modifiedAt = it.lastModified(),
                    sha256 = readSidecar(it),
                )
            }
            .sortedByDescending { it.modifiedAt }

    suspend fun save(context: Context, fileName: String, bytes: ByteArray): File =
        withContext(Dispatchers.IO) {
            val safe = fileName.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            val file = File(dir(context), safe)
            file.writeBytes(bytes)
            // Record the SHA-256: the zip stays in the private directory, and the sidecar lets a
            // later install verify it was not modified in between.
            val digest = KeyboxMeta.sha256Hex(bytes)
            runCatching { sidecarOf(file).writeText(digest) }
            DiagLog.info("update", tr("Downloaded {0} ({1}B) to the app's private directory", safe, bytes.size))
            file
        }

    fun delete(path: String): Boolean = runCatching {
        val file = File(path)
        sidecarOf(file).delete()
        file.delete()
    }.getOrDefault(false)

    fun clear(context: Context): Int {
        val files = list(context)
        return files.count { delete(it.path) }
    }

    fun safeFileName(moduleId: String, version: String?): String {
        // version comes from an upstream tag and may contain "/" or ".."; sanitize both parts.
        val safeId = moduleId.replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "module" }
        val safeVersion = (version ?: "latest")
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .ifBlank { "latest" }
        return "$safeId-$safeVersion.zip"
    }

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
