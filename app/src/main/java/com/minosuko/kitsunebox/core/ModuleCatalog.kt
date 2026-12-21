package com.minosuko.kitsunebox.core

import android.content.Context
import android.util.AtomicFile
import com.minosuko.kitsunebox.data.GitHubReleases
import com.minosuko.kitsunebox.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.SocketTimeoutException
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr

data class CatalogCategory(val id: String, val title: String, val order: Int)

data class CatalogModule(
    val id: String,
    val name: String,
    val category: String,
    val repo: String,
    val description: String?,
    val note: String?,
    /** MMRL repo direct link: when non-empty the download uses the direct link and no longer queries GitHub Release. */
    val zipUrl: String? = null,
    /** Latest version number built into the MMRL index. */
    val version: String? = null,
    /** Latest package size (bytes) built into the MMRL index. */
    val size: Long = 0L,
    /** Absolute thumbnail URL for the module card (magiskmodule.com /api/modules `thumbnail` field). */
    val thumbnail: String? = null,
)

data class CatalogIndex(
    val version: Int,
    val updatedAt: String?,
    val categories: List<CatalogCategory>,
    val modules: List<CatalogModule>,
) {
    /** Groups and then sorts alphabetically by name within each category (a—b—c, like a phonebook). */
    fun grouped(): List<Pair<CatalogCategory, List<CatalogModule>>> {
        val sorted = categories.sortedBy { it.order }
        val knownIds = sorted.map { it.id }.toSet()
        val result = sorted.mapNotNull { category ->
            val items = modules
                .filter { it.category == category.id }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            if (items.isEmpty()) null else category to items
        }.toMutableList()
        // Modules whose category id is missing from the index (e.g. an updated online index with new
        // categories) must not silently disappear — collect them under a fallback "Other" section.
        val orphans = modules.filter { it.category !in knownIds }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        if (orphans.isNotEmpty()) {
            result += CatalogCategory("other", tr("Other"), Int.MAX_VALUE) to orphans
        }
        return result
    }

    fun search(query: String): List<CatalogModule> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        val categoryTitles = categories.associate { it.id to tr(it.title) }
        return modules.mapNotNull { module ->
            val score = when {
                module.name.equals(term, ignoreCase = true) -> 0
                module.name.startsWith(term, ignoreCase = true) -> 1
                module.id.equals(term, ignoreCase = true) -> 2
                module.name.contains(term, ignoreCase = true) -> 3
                module.id.contains(term, ignoreCase = true) -> 4
                module.description?.contains(term, ignoreCase = true) == true -> 5
                module.repo.contains(term, ignoreCase = true) -> 6
                module.note?.contains(term, ignoreCase = true) == true -> 7
                categoryTitles[module.category]?.contains(term, ignoreCase = true) == true -> 8
                else -> return@mapNotNull null
            }
            score to module
        }.sortedWith(compareBy<Pair<Int, CatalogModule>> { it.first }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.second.name })
            .map { it.second }
    }
}

data class ReleaseAsset(val name: String, val size: Long, val url: String)

data class ModuleRelease(
    val repo: String,
    val tag: String = "",
    val title: String = "",
    val publishedAt: String? = null,
    val pageUrl: String = "",
    val asset: ReleaseAsset? = null,
    val fetchedAt: Long = 0L,
    val error: String? = null,
) {
    val ok: Boolean get() = error == null && asset != null
}

/**
 * Module catalog: the primary source is an [MMRL](https://mmrl.dev/repository/)-format module repo (modules.json carries
 * version and direct links, so there is no need to query each GitHub Release individually); when the remote is unavailable it falls back to `modules/index.json`
 * (the same file in the repo is also bundled into the APK as a fallback). GitHub `releases/latest` is only queried for old-format modules without a direct link,
 * and results are cached locally for 6 hours to avoid hitting the API rate limit.
 */
object ModuleCatalogStore {

    /** How a [IndexSourceDef]'s document is structured; selects the parser used to read it. */
    enum class SourceFormat {
        /** MMRL repository `modules.json`: carries version + direct zipUrl per module, so no GitHub Release query is needed. */
        MMRL,
        /** The project's self-hosted `index.json` (categories + modules, no direct links; versions queried from GitHub). */
        INDEX,
        /** The magiskmodule.com community directory `/api/modules` (a flat JSON array; download goes through /download/<slug>). */
        MAGISKMODULE,
    }

    /**
     * A selectable index source. [mmrl] is kept for the MMRL format; the new [format] field selects the
     * parser. Sources are merged and deduplicated; "Built-in repo" is the bundled copy used as an offline fallback.
     */
    data class IndexSourceDef(
        val id: String,
        val name: String,
        val url: String,
        /** True for MMRL repositories that carry version + direct zipUrl; see [format]. */
        val mmrl: Boolean,
        /** Selects the parser used to read this source's document. */
        val format: SourceFormat,
    )

    /** All selectable index sources, in display order. */
    val INDEX_SOURCES = listOf(
        // The magiskmodule.com community directory's /api/modules endpoint. `{search}` and `{page}`
        // are substituted when the app queries it (the directory is loaded with search="" & page=1;
        // searching / paging fills them in). It returns a flat JSON array; each module is downloaded
        // via /download/<slug>.
        IndexSourceDef(
            "magiskmodule",
            "MagiskModule · Community",
            "https://www.magiskmodule.com/api/modules?category=Root%20Modules&sort=latest&search={search}&page={page}",
            mmrl = false,
            format = SourceFormat.MAGISKMODULE,
        ),
    )

    /** Fills in the `{search}` and `{page}` placeholders of a source's URL (magiskmodule.com). */
    private fun resolveSourceUrl(source: IndexSourceDef, search: String, page: Int): String =
        source.url
            .replace("{search}", java.net.URLEncoder.encode(search, "UTF-8"))
            .replace("{page}", page.toString())

    /**
     * Queries the magiskmodule.com directory with a search keyword + page (server-side search /
     * pagination). Returns the modules of that page; empty when there are none.
     */
    suspend fun searchMagiskModule(source: IndexSourceDef, query: String, page: Int): List<CatalogModule> =
        withContext(Dispatchers.IO) {
            parseMagiskModule(Http.getText(resolveSourceUrl(source, query, page))).second
        }

    /** The id of every [INDEX_SOURCES] entry; the default selection when the user has not chosen yet. */
    val ALL_SOURCE_IDS: Set<String> get() = INDEX_SOURCES.mapTo(linkedSetOf()) { it.id }

    /** The MMRL source entries among [INDEX_SOURCES]. */
    val MMRL_SOURCES: List<IndexSourceDef> get() = INDEX_SOURCES.filter { it.mmrl }

    /** The self-hosted index.json entries among [INDEX_SOURCES]. */
    val INDEX_URLS: List<IndexSourceDef> get() =
        INDEX_SOURCES.filter { it.format == SourceFormat.INDEX }

    /** The stable "Built-in repo" source id; always available as an offline fallback. */
    const val BUILTIN_SOURCE_ID = "builtin"

    /** Fallback category for MMRL modules without a categories field (translated through tr). */
    private const val MMRL_FALLBACK_CATEGORY = "Other"

    private const val INDEX_TTL_MS = 24 * 60 * 60 * 1000L
    private const val RELEASE_TTL_MS = 6 * 60 * 60 * 1000L
    private const val ASSET_TTL_MS = 6 * 60 * 60 * 1000L

    /** Debug marker in asset names (must not be directly adjacent to letters, to avoid catching names like nodebug). */
    private val DEBUG_NAME = Regex("(^|[^a-z])debug([^a-z]|$)", RegexOption.IGNORE_CASE)
    private val SPOOFED_NAME = Regex("(^|[^a-z])spoof(ed)?([^a-z]|$)", RegexOption.IGNORE_CASE)
    private val ASSET_ABI = Regex(
        "(?<![a-z0-9])(arm64-v8a|aarch64|arm64|armeabi-v7a|armv7a|armv7|x86[_-]64|x86)(?![a-z0-9])",
        RegexOption.IGNORE_CASE,
    )

    private fun dir(context: Context): File =
        File(context.filesDir, "catalog").apply { mkdirs() }

    private fun indexPath(context: Context) = File(dir(context), "index.json")
    private fun releasesPath(context: Context) = File(dir(context), "releases.json")

    /** Total bytes of the cached catalog documents; 0 when nothing is cached yet. */
    fun cacheSize(context: Context): Long =
        dir(context).listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() }

    /** Deletes cached catalog documents; they are re-downloaded, or the bundled copy is used, when needed. */
    fun clearCache(context: Context) {
        dir(context).listFiles().orEmpty().forEach { it.delete() }
    }

    // ---------------------------------------------------------------- Index

    data class IndexResult(val index: CatalogIndex, val source: String, val fetchedAt: Long)

    fun cachedIndex(context: Context): IndexResult? = runCatching {
        val file = indexPath(context)
        if (!file.isFile) return null
        val fetchedAt = file.lastModified()
        IndexResult(parseIndex(file.readText()), "MagiskModule", fetchedAt)
    }.getOrNull()

    fun bundledIndex(context: Context): IndexResult = IndexResult(
        parseIndex(context.assets.open("index.json").bufferedReader().use { it.readText() }),
        "Built-in repo",
        0L,
    )

    fun loadIndex(context: Context): IndexResult {
        val cached = cachedIndex(context)
        val bundled = runCatching { bundledIndex(context) }.getOrNull()
        return when {
            cached != null -> cached
            bundled != null -> bundled
            else -> IndexResult(CatalogIndex(1, null, emptyList(), emptyList()), "Built-in repo", 0L)
        }
    }

    fun isIndexStale(
        result: IndexResult?,
        ttlMs: Long = INDEX_TTL_MS,
        now: Long = System.currentTimeMillis(),
    ): Boolean = result == null || result.fetchedAt <= 0 || now - result.fetchedAt > ttlMs

    suspend fun refreshIndex(context: Context, enabled: Set<String>? = null): IndexResult = withContext(Dispatchers.IO) {
        // Resolve the selection: when the caller supplies an explicit set of enabled source ids, only those are consulted;
        // when null (no user choice yet) all sources are used, mirroring the previous behaviour.
        val wanted = enabled ?: ALL_SOURCE_IDS
        val mmrlSources = MMRL_SOURCES.filter { it.id in wanted }
        val magiskmoduleSources = INDEX_SOURCES.filter { it.format == SourceFormat.MAGISKMODULE && it.id in wanted }
        val selfSources = INDEX_URLS.filter { it.id in wanted }

        // 1) Primary source: MMRL repos + the magiskmodule.com directory (both carry their own version +
        //    download link per module), merged and deduplicated across repos.
        val categories = mutableListOf<CatalogCategory>()
        val modules = mutableListOf<CatalogModule>()
        val seen = mutableSetOf<String>()
        var mmrlOk = false
        var mmrlError: Throwable? = null
        for (source in mmrlSources + magiskmoduleSources) {
            runCatching {
                val index = when (source.format) {
                    SourceFormat.MAGISKMODULE -> parseMagiskModule(Http.getText(resolveSourceUrl(source, "", 1)))
                    else -> parseMmrl(Http.getText(source.url))
                }
                if (index.second.isEmpty()) throw IllegalStateException(tr("No modules in the index"))
                index.second.forEach { module -> if (seen.add(module.id)) modules += module }
                index.first.forEach { category ->
                    if (categories.none { it.id == category.id }) categories += category
                }
                mmrlOk = true
            }.onFailure { mmrlError = it }
        }
        if (mmrlOk) {
            val index = CatalogIndex(version = 1, updatedAt = null, categories = categories, modules = modules)
            runCatching { indexPath(context).writeText(toCachedJson(index)) }
            DiagLog.info("catalog", tr("Index updated: {0} modules · {1})", modules.size, "MagiskModule"))
            return@withContext IndexResult(index, "MagiskModule", System.currentTimeMillis())
        }

        // 2) Fallback: self-hosted index.json (remote), finally falling back to the bundled copy.
        var lastError: Throwable? = mmrlError
        for (source in selfSources) {
            val result = runCatching {
                val text = Http.getText(source.url)
                val index = parseIndex(text)
                if (index.modules.isEmpty()) throw IllegalStateException(tr("No modules in the index"))
                indexPath(context).writeText(text)
                DiagLog.info("catalog", tr("Index updated: {0} modules · {1})", index.modules.size, source.url))
                IndexResult(index, "Built-in repo", System.currentTimeMillis())
            }
            result.getOrNull()?.let { return@withContext it }
            lastError = result.exceptionOrNull()
        }
        throw lastError ?: IllegalStateException(tr("Index download failed"))
    }

    // ---------------------------------------------------------------- Built-in repo

    /** The built-in repo's own cached copy of the project's `modules/index.json`; kept separate from the MMRL catalog cache. */
    private fun builtinIndexPath(context: Context) = File(dir(context), "builtin-index.json")

    /**
     * The built-in repository is the project's own `modules/index.json` (bundled into the APK, or the last GitHub copy saved).
     * It is independent from the merged MMRL catalog: refreshing it never touches the other repos' data.
     */
    fun loadBuiltInIndex(context: Context): IndexResult {
        val cached = runCatching {
            val file = builtinIndexPath(context)
            if (file.isFile) IndexResult(parseIndex(file.readText()), "Built-in repo", file.lastModified())
            else null
        }.getOrNull()
        val bundled = bundledIndex(context)
        return cached?.takeIf { it.index.version >= bundled.index.version } ?: bundled
    }

    /** Fetches the project's `modules/index.json` from GitHub (with a CDN fallback) and saves it as the built-in repo's own cache. */
    suspend fun refreshBuiltInIndex(context: Context): IndexResult = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        val bundled = bundledIndex(context)
        val urls = listOf(
            "https://raw.githubusercontent.com/Minosuko/KitsuneBox/main/modules/index.json",
            "https://cdn.jsdelivr.net/gh/Minosuko/KitsuneBox@main/modules/index.json",
        )
        var retainedLocalIndex = false
        for (url in urls) {
            val result = runCatching {
                val text = withTimeoutOrNull(8_000L) { Http.getText(url) }
                    ?: throw SocketTimeoutException()
                val index = parseIndex(text)
                if (index.modules.isEmpty()) throw IllegalStateException(tr("No modules in the index"))
                if (index.version < bundled.index.version) {
                    retainedLocalIndex = true
                    return@runCatching null
                }
                builtinIndexPath(context).writeText(text)
                DiagLog.info("catalog", tr("Built-in index updated: {0} modules", index.modules.size))
                IndexResult(index, "Built-in repo", System.currentTimeMillis())
            }
            result.getOrNull()?.let { return@withContext it }
            lastError = result.exceptionOrNull()
            if (lastError is CancellationException) throw lastError
        }
        if (retainedLocalIndex) return@withContext loadBuiltInIndex(context)
        throw lastError ?: IllegalStateException(tr("Index download failed"))
    }

    /** Parses an MMRL repo's modules.json: modules, categories, latest version and zip direct links. */
    private fun parseMmrl(text: String): Pair<List<CatalogCategory>, List<CatalogModule>> {
        val root = JSONObject(text)
        val categories = mutableListOf<CatalogCategory>()
        val modules = mutableListOf<CatalogModule>()
        val array = root.optJSONArray("modules") ?: return categories to modules
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            val name = item.optString("name").trim()
            if (id.isBlank() || name.isBlank()) continue

            // Among versions, take the one with the highest versionCode as the latest.
            var zipUrl: String? = null
            var version: String? = null
            var size = 0L
            val versions = item.optJSONArray("versions")
            if (versions != null) {
                var best: JSONObject? = null
                for (j in 0 until versions.length()) {
                    val candidate = versions.optJSONObject(j) ?: continue
                    if (candidate.optString("zipUrl").isBlank()) continue
                    if (best == null || candidate.optLong("versionCode") >= best.optLong("versionCode")) best = candidate
                }
                best?.let {
                    zipUrl = it.optString("zipUrl")
                    version = it.optString("version").takeIf { v -> v.isNotBlank() }
                    size = it.optLong("size")
                }
            }
            if (zipUrl == null) continue

            val category = item.optJSONArray("categories")?.optString(0)?.trim()
                ?.takeUnless { it.isBlank() }
                ?: MMRL_FALLBACK_CATEGORY
            if (categories.none { it.id == category }) {
                categories += CatalogCategory(category, category, categories.size + 1)
            }

            // When track.source points to a GitHub repo, extract owner/repo for display purposes.
            val trackSource = item.optJSONObject("track")?.optString("source").orEmpty()
            val repo = Regex("github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)")
                .find(trackSource)?.groupValues?.get(1)?.trimEnd('.') ?: ""

            val note = item.optJSONObject("note")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: item.optString("note").takeIf { it.isNotBlank() }

            modules += CatalogModule(
                id = id,
                name = name,
                category = category,
                repo = repo,
                description = item.optString("description").takeIf { it.isNotBlank() },
                note = note,
                zipUrl = zipUrl,
                version = version,
                size = size,
            )
        }
        return categories to modules
    }

    /**
     * Parses the magiskmodule.com community directory (`/api/modules`). It returns a **flat JSON array** (not
     * wrapped in `{"modules": [...]}`) of module records with `id` (cuid), `name`, `slug`, `version`, `category`,
     * `description` and `thumbnail`. Each module's download link is its `/download/<slug>` route (the page that
     * serves the actual zip), built from the slug; these records also carry their own version, so no GitHub
     * Release query is needed.
     */
    private fun parseMagiskModule(text: String): Pair<List<CatalogCategory>, List<CatalogModule>> {
        val categories = mutableListOf<CatalogCategory>()
        val modules = mutableListOf<CatalogModule>()
        val array = JSONArray(text)
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val slug = item.optString("slug").trim()
            val name = item.optString("name").trim()
            if (slug.isBlank() || name.isBlank()) continue

            val category = item.optString("category").trim().takeIf { it.isNotBlank() } ?: MMRL_FALLBACK_CATEGORY
            if (categories.none { it.id == category }) {
                categories += CatalogCategory(category, category, categories.size + 1)
            }

            // The API returns a relative thumbnail path (/uploads/thumbnails/...) — make it absolute for the card image.
            val thumbnail = item.optString("thumbnail").trim()
                .takeIf { it.isNotBlank() }
                ?.let { if (it.startsWith("http")) it else "https://www.magiskmodule.com${it}" }

            modules += CatalogModule(
                id = slug,
                name = name,
                category = category,
                repo = "",
                description = item.optString("description").takeIf { it.isNotBlank() },
                note = null,
                zipUrl = "https://www.magiskmodule.com/download/$slug",
                version = item.optString("version").takeIf { it.isNotBlank() },
                size = 0L,
                thumbnail = thumbnail,
            )
        }
        return categories to modules
    }

    /** Writes the merged index as a self-describing JSON for offline-cache reload. */
    private fun toCachedJson(index: CatalogIndex): String {
        val root = JSONObject()
        root.put("version", index.version)
        root.put("categories", JSONArray().apply {
            index.categories.forEach { category ->
                put(JSONObject().apply {
                    put("id", category.id)
                    put("title", category.title)
                    put("order", category.order)
                })
            }
        })
        root.put("modules", JSONArray().apply {
            index.modules.forEach { module ->
                put(JSONObject().apply {
                    put("id", module.id)
                    put("name", module.name)
                    put("category", module.category)
                    put("repo", module.repo)
                    put("description", module.description ?: "")
                    put("note", module.note ?: "")
                    put("zipUrl", module.zipUrl ?: "")
                    put("version", module.version ?: "")
                    put("size", module.size)
                    put("thumbnail", module.thumbnail ?: "")
                })
            }
        })
        return root.toString()
    }

    private fun parseIndex(text: String): CatalogIndex {
        val root = JSONObject(text)
        val categories = root.optJSONArray("categories")?.let { array ->
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                CatalogCategory(
                    id = item.optString("id"),
                    title = item.optString("title"),
                    order = item.optInt("order", i),
                )
            }
        }.orEmpty()
        val modules = root.optJSONArray("modules")?.let { array ->
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val repo = item.optString("repo").trim()
                val id = item.optString("id").trim()
                val name = item.optString("name").trim()
                // The old format uses repo as the primary key; the MMRL cache format only needs id/name.
                if (repo.isBlank() && (id.isBlank() || name.isBlank())) return@mapNotNull null
                CatalogModule(
                    id = id.ifBlank { repo.replace('/', '-') },
                    name = name.ifBlank { repo.substringAfter('/') },
                    category = item.optString("category"),
                    repo = repo,
                    description = item.optString("description").takeIf { it.isNotBlank() },
                    note = item.optString("note").takeIf { it.isNotBlank() },
                    zipUrl = item.optString("zipUrl").takeIf { it.isNotBlank() },
                    version = item.optString("version").takeIf { it.isNotBlank() },
                    size = item.optLong("size"),
                    thumbnail = item.optString("thumbnail").takeIf { it.isNotBlank() },
                )
            }
        }.orEmpty()
        return CatalogIndex(
            version = root.optInt("version", 1),
            updatedAt = root.optString("updatedAt").takeIf { it.isNotBlank() },
            categories = categories,
            modules = modules,
        )
    }

    // ---------------------------------------------------------------- Latest version

    @Synchronized
    fun loadReleases(context: Context): Map<String, ModuleRelease> = runCatching {
        val file = AtomicFile(releasesPath(context))
        val root = JSONObject(file.readFully().toString(Charsets.UTF_8))
        buildMap {
            root.keys().forEach { repo ->
                val item = root.optJSONObject(repo) ?: return@forEach
                put(repo, parseRelease(repo, item))
            }
        }
    }.getOrDefault(emptyMap())

    private val releaseRefresh = Mutex()

    /** Manual refresh revalidates eligible entries through the shared HTTP cache. */
    suspend fun refreshReleases(
        context: Context,
        repos: List<String>,
        force: Boolean,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): Map<String, ModuleRelease> = withContext(Dispatchers.IO) {
        releaseRefresh.withLock {
            val cached = loadReleases(context).toMutableMap()
            val now = System.currentTimeMillis()
            val targets = repos.distinct().filter { repo ->
                force || cached[repo]?.let { now - it.fetchedAt in 0 until RELEASE_TTL_MS } != true
            }
            var done = 0
            onProgress?.invoke(0, targets.size)
            for (repo in targets) {
                val release = queryRelease(context, repo, force)
                if (release.tag.isNotBlank() || cached[repo]?.tag.isNullOrBlank()) {
                    cached[repo] = release
                }
                done++
                onProgress?.invoke(done, targets.size)
            }
            if (targets.isNotEmpty()) saveReleases(context, cached)
            cached.filterKeys { it in repos }
        }
    }

    private suspend fun queryRelease(context: Context, repo: String, manual: Boolean): ModuleRelease {
        return try {
            toRelease(repo, fetchReleaseJson(context, repo, manual))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Exception) {
            val message = t.message.orEmpty()
            ModuleRelease(
                repo = repo,
                fetchedAt = System.currentTimeMillis(),
                error = when {
                    t is GitHubReleases.RateLimited -> tr("GitHub API rate limit reached; try again later")
                    message.contains("404") -> tr("Repository or Release not found")
                    else -> tr("Query failed: {0}", t.javaClass.simpleName)
                },
            )
        }
    }

    /**
     * First looks at the Release list and picks the latest **stable** release; only falls back to the latest pre-release when there is no stable one.
     *
     * The reason for not using `releases/latest`: on some repos (e.g. forks or projects that ship canary for a long time)
     * `latest` points to a very old version that does not match the actually maintained version line.
     */
    private suspend fun fetchReleaseJson(context: Context, repo: String, manual: Boolean): JSONObject {
        val list = JSONArray(GitHubReleases.get(context, repo, manual, list = true))
        if (list.length() > 0) {
            val all = (0 until list.length())
                .mapNotNull { list.optJSONObject(it) }
                .filter { !it.optBoolean("draft") }
                .sortedByDescending { it.optString("published_at") }
            val chosen = all.firstOrNull { !it.optBoolean("prerelease") } ?: all.firstOrNull()
            if (chosen != null) return chosen
        }
        throw Http.HttpException("HTTP 404")
    }

    private fun toRelease(repo: String, json: JSONObject): ModuleRelease {
        val assets = json.optJSONArray("assets")?.let { array ->
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                ReleaseAsset(
                    name = item.optString("name"),
                    size = item.optLong("size"),
                    url = item.optString("browser_download_url"),
                )
            }
        }.orEmpty()
        val asset = pickAsset(assets)
        return ModuleRelease(
            repo = repo,
            tag = json.optString("tag_name"),
            title = json.optString("name").ifBlank { json.optString("tag_name") },
            publishedAt = json.optString("published_at").takeIf { it.isNotBlank() },
            pageUrl = json.optString("html_url"),
            asset = asset,
            fetchedAt = System.currentTimeMillis(),
            error = if (asset == null) tr("This Release has no downloadable apk / zip") else null,
        )
    }

    /**
     * Prefer standard packages compatible with the device. Among equivalent variants, prefer APKs
     * over ZIPs and a matching ABI over an unmarked package.
     */
    private fun pickAsset(assets: List<ReleaseAsset>): ReleaseAsset? {
        fun usable(asset: ReleaseAsset) =
            asset.name.endsWith(".apk", true) || asset.name.endsWith(".zip", true)
        fun isDebug(asset: ReleaseAsset) =
            DEBUG_NAME.containsMatchIn(asset.name)

        val pool = assets.filter(::usable)
        if (pool.isEmpty()) return null
        fun normalizeAbi(abi: String) = when (abi.lowercase(Locale.ROOT)) {
            "aarch64", "arm64" -> "arm64-v8a"
            "armv7", "armv7a" -> "armeabi-v7a"
            "x86-64" -> "x86_64"
            else -> abi.lowercase(Locale.ROOT)
        }
        val abiOrder = android.os.Build.SUPPORTED_ABIS.map(::normalizeAbi)
        return pool.mapNotNull { asset ->
            val abis = ASSET_ABI.findAll(asset.name).map { normalizeAbi(it.value) }.toSet()
            val rank = abiOrder.indexOfFirst { it in abis }
            if (rank == -1 && abis.isNotEmpty()) return@mapNotNull null
            asset to if (rank == -1) abiOrder.size else rank
        }.minWithOrNull(compareBy<Pair<ReleaseAsset, Int>> {
            when {
                isDebug(it.first) -> 2
                SPOOFED_NAME.containsMatchIn(it.first.name) -> 1
                else -> 0
            }
        }.thenBy { !it.first.name.endsWith(".apk", true) }
            .thenBy { it.second }
            .thenByDescending { it.first.size })?.first
    }

    private fun parseRelease(repo: String, item: JSONObject): ModuleRelease {
        val assetJson = item.optJSONObject("asset")
        return ModuleRelease(
            repo = repo,
            tag = item.optString("tag"),
            title = item.optString("title"),
            publishedAt = item.optString("publishedAt").takeIf { it.isNotBlank() },
            pageUrl = item.optString("pageUrl"),
            asset = assetJson?.let {
                ReleaseAsset(it.optString("name"), it.optLong("size"), it.optString("url"))
            },
            fetchedAt = item.optLong("fetchedAt"),
            error = item.optString("error").takeIf { it.isNotBlank() },
        )
    }

    @Synchronized
    private fun saveReleases(context: Context, releases: Map<String, ModuleRelease>) {
        val root = JSONObject()
        releases.forEach { (repo, release) ->
            root.put(repo, JSONObject().apply {
                put("tag", release.tag)
                put("title", release.title)
                put("publishedAt", release.publishedAt ?: "")
                put("pageUrl", release.pageUrl)
                put("fetchedAt", release.fetchedAt)
                put("error", release.error ?: "")
                release.asset?.let { asset ->
                    put("asset", JSONObject().apply {
                        put("name", asset.name)
                        put("size", asset.size)
                        put("url", asset.url)
                    })
                }
            })
        }
        runCatching {
            val file = AtomicFile(releasesPath(context))
            val out = file.startWrite()
            try {
                out.write(root.toString().toByteArray(Charsets.UTF_8))
                file.finishWrite(out)
            } catch (failure: java.io.IOException) {
                file.failWrite(out)
                throw failure
            }
        }
    }

    fun assetTtlMs(): Long = ASSET_TTL_MS
}

/** A module download file (apk / zip), separate from the "module update" temp directory. */
data class CatalogDownload(
    val name: String,
    val path: String,
    val size: Long,
    val modifiedAt: Long,
    /** SHA-256 recorded at download time; null for files downloaded by older builds. */
    val sha256: String? = null,
)

object CatalogDownloadStore {

    private fun dir(context: Context): File =
        File(context.filesDir, "module-downloads").apply { mkdirs() }

    /** Each download keeps a `.sha256` sidecar; hidden from listings, removed with its file. */
    private fun sidecarOf(file: File): File = File(file.parentFile, "${file.name}.sha256")

    private fun readSidecar(file: File): String? = runCatching {
        val sidecar = sidecarOf(file)
        if (!sidecar.isFile) return null
        sidecar.readText().trim().takeIf { it.length == 64 }
    }.getOrNull()

    fun list(context: Context): List<CatalogDownload> =
        dir(context).listFiles().orEmpty()
            .filter { it.isFile && !it.name.endsWith(".sha256", ignoreCase = true) }
            .map {
                CatalogDownload(
                    name = it.name,
                    path = it.absolutePath,
                    size = it.length(),
                    modifiedAt = it.lastModified(),
                    sha256 = readSidecar(it),
                )
            }
            .sortedByDescending { it.modifiedAt }

    /** Extensions a downloaded package may keep; anything else is stored as a plain zip. */
    private val ALLOWED_ASSET_EXTS = setOf("apk", "zip", "jar")

    fun fileName(moduleId: String, tag: String, assetName: String): String {
        // Normalize the extension: assetName comes from the Release API, so a crafted name could
        // smuggle double extensions or path separators into the download directory.
        val ext = assetName.substringAfterLast('.', "zip").lowercase(Locale.US)
            .takeIf { it in ALLOWED_ASSET_EXTS } ?: "zip"
        val safeTag = tag.replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "latest" }
        val safeId = moduleId.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        return "$safeId-$safeTag.$ext"
    }

    fun find(context: Context, moduleId: String): CatalogDownload? =
        list(context).firstOrNull { it.name.startsWith("$moduleId-") }

    suspend fun save(context: Context, fileName: String, bytes: ByteArray): File =
        withContext(Dispatchers.IO) {
            val file = File(dir(context), fileName)
            file.writeBytes(bytes)
            // Files persist until the user deletes them, so record a SHA-256 sidecar for integrity.
            val digest = KeyboxMeta.sha256Hex(bytes)
            runCatching { sidecarOf(file).writeText(digest) }
            DiagLog.info("catalog", tr("Downloaded {0} ({1}B)", fileName, bytes.size))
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
}

/** Hands a file from the download directory to the system via FileProvider for opening. */
fun openCatalogFile(context: Context, path: String): Boolean = runCatching {
    val file = File(path)
    if (!file.isFile) return false
    val uri = androidx.core.content.FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val mime = when {
        file.name.endsWith(".apk", true) -> "application/vnd.android.package-archive"
        file.name.endsWith(".zip", true) -> "application/zip"
        else -> "*/*"
    }
    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    true
}.getOrDefault(false)
