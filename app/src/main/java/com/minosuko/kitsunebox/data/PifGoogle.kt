package com.minosuko.kitsunebox.data

import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.i18n.tr
import org.json.JSONObject

/** Build channel a Pixel fingerprint is taken from. */
enum class PifChannel { RELEASE, BETA, CANARY }

/** A Pixel device as listed by Google's beta download pages. */
data class PixelDevice(
    val codename: String,
    val model: String,
) {
    val initialSdk: Int get() = PifGoogle.initialSdk(codename)
}

/** A build resolved from Google's Pixel build service, ready to fill into a PIF config. */
data class GooglePifBuild(
    val codename: String,
    val model: String,
    val channel: PifChannel,
    /** `ro.build.id` (the build number such as `CP4A.261205.008.B2`). */
    val buildId: String,
    /** `ro.build.version.incremental` (Google's numeric build id). */
    val incremental: String,
    /** Release field of the fingerprint: `CANARY` for preview builds, the Android version otherwise. */
    val release: String,
    /** Human-readable release track, for the result summary. */
    val track: String,
    val securityPatch: String,
    val fingerprint: String,
) {
    val product: String get() = if (channel == PifChannel.RELEASE) codename else "${codename}_beta"

    /** The build fields PIF needs, in the order its own scripts write them. */
    val fields: Map<String, String>
        get() = linkedMapOf(
            "MANUFACTURER" to "Google",
            "MODEL" to model,
            "FINGERPRINT" to fingerprint,
            "PRODUCT" to product,
            "DEVICE" to codename,
            "SECURITY_PATCH" to securityPatch,
            "DEVICE_INITIAL_SDK_INT" to PifGoogle.initialSdk(codename).toString(),
        )
}

/**
 * Fetches Pixel build data directly from Google:
 * - device names from the Android beta download pages,
 * - builds and channels from the Pixel flash-station build API that powers flash.android.com,
 * - security patch levels from the Pixel Update Bulletin table.
 *
 * Nothing comes from third-party fingerprint repositories.
 */
object PifGoogle {

    private const val FLASH_PAGE = "https://flash.android.com/"
    private const val BUILD_API = "https://content-flashstation-pa.googleapis.com/v1/builds"
    private const val VERSIONS_INDEX = "https://developer.android.com/about/versions"
    private const val VERSIONS_DOWNLOAD = "https://developer.android.com/about/versions/%d/download"
    private const val BULLETIN_PAGE = "https://source.android.com/docs/security/bulletin/pixel"

    private val apiKeyPattern = Regex("""AIza[0-9A-Za-z_\-]{35}""")
    private val versionLinkPattern = Regex("""/about/versions/(\d+)""")
    private val deviceRowPattern = Regex("""<tr\s+id="([a-z0-9_]+)"[^>]*>\s*<td>([^<]+)</td>""")
    private val buildDatePattern = Regex("""\.(\d{2})(\d{2})(\d{2})(?:\.|$)""")
    private val canaryMonthPattern = Regex("""canary-(\d{4})(\d{2})""")
    private val androidVersionPattern = Regex("""Android\s+(\d+)""")
    private val bulletinRowPattern = Regex("""<tr[^>]*>(.*?)</tr>""", RegexOption.DOT_MATCHES_ALL)
    private val bulletinLinkPattern = Regex("""/docs/security/bulletin/pixel/\d{4}/(\d{4}-\d{2})-\d{2}""")
    private val bulletinLevelPattern = Regex("""<td>\s*(20\d{2}-\d{2}-\d{2})\s*</td>""")

    private val initialSdkByCodename = mapOf(
        "oriole" to 31, // Pixel 6
        "raven" to 31, // Pixel 6 Pro
        "bluejay" to 32, // Pixel 6a
        "panther" to 33, // Pixel 7
        "cheetah" to 33, // Pixel 7 Pro
        "lynx" to 33, // Pixel 7a
        "felix" to 33, // Pixel Fold
        "tangorpro" to 33, // Pixel Tablet
        "shiba" to 34, // Pixel 8
        "husky" to 34, // Pixel 8 Pro
        "akita" to 34, // Pixel 8a
        "tokay" to 34, // Pixel 9
        "caiman" to 34, // Pixel 9 Pro
        "komodo" to 34, // Pixel 9 Pro XL
        "comet" to 34, // Pixel 9 Pro Fold
        "tegu" to 35, // Pixel 9a
        "frankel" to 36, // Pixel 10
        "blazer" to 36, // Pixel 10 Pro
        "mustang" to 36, // Pixel 10 Pro XL
        "rango" to 36, // Pixel 10 Pro Fold
        "stallion" to 36, // Pixel 10a
        "cubs" to 37, // Pixel 11
        "grizzly" to 37, // Pixel 11 Pro
        "kodiak" to 37, // Pixel 11 Pro XL
        "yogi" to 37, // Pixel 11 Pro Fold
    )

    /** First API level of a Pixel codename; unknown codenames fall back to the newest level. */
    fun initialSdk(codename: String): Int = initialSdkByCodename[codename] ?: 37

    /** All supported Pixel devices, newest generation first. */
    suspend fun fetchDevices(): List<PixelDevice> {
        val index = Http.getText(VERSIONS_INDEX)
        val versions = versionLinkPattern.findAll(index)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .distinct()
            .sortedDescending()
            .take(4)
            .toList()
        if (versions.isEmpty()) throw IllegalStateException(tr("Unexpected response from Google"))

        val devices = LinkedHashMap<String, String>()
        var lastError: Throwable? = null
        var pagesOk = 0
        for (version in versions) {
            try {
                val page = Http.getText(String.format(java.util.Locale.US, VERSIONS_DOWNLOAD, version))
                pagesOk++
                deviceRowPattern.findAll(page).forEach { match ->
                    val codename = match.groupValues[1].removeSuffix("_beta")
                    val model = match.groupValues[2].replace("&amp;", "&").trim()
                    if (codename.isNotEmpty() && model.isNotEmpty()) devices.putIfAbsent(codename, model)
                }
            } catch (error: Throwable) {
                lastError = error
            }
        }
        if (devices.isEmpty()) throw lastError ?: IllegalStateException(tr("No Pixel devices found on Google's download pages"))
        DiagLog.info("pif", "Loaded ${devices.size} Pixel devices from $pagesOk Google pages")
        return devices.map { (codename, model) -> PixelDevice(codename, model) }
            .sortedWith(compareByDescending<PixelDevice> { it.initialSdk }.thenBy { it.model })
    }

    /** Resolves the newest build for [device] on [channel]. */
    suspend fun fetchBuild(device: PixelDevice, channel: PifChannel): GooglePifBuild {
        val key = fetchApiKey()
        val product = if (channel == PifChannel.RELEASE) device.codename else "${device.codename}_beta"
        val entries = fetchBuilds(product, key)
        val levels = runCatching { fetchPatchLevels() }.getOrDefault(emptyMap())

        val entry = when (channel) {
            PifChannel.RELEASE -> entries
                .filter { it.latestRelease }
                .sortedWith(
                    compareByDescending<BuildEntry> { buildMonth(it.id) ?: "" }
                        .thenBy { !it.notes.isNullOrBlank() },
                )
                .firstOrNull()
            PifChannel.BETA -> entries
                .filter { it.active && !it.canary }
                .sortedWith(
                    compareByDescending<BuildEntry> { majorVersion(it.trackName) }
                        .thenByDescending { it.previewId ?: "" },
                )
                .firstOrNull()
            PifChannel.CANARY -> entries
                .filter { it.canary }
                .sortedByDescending { it.previewId ?: "" }
                .firstOrNull()
        } ?: throw IllegalStateException(tr("Google returned no build for this device and channel"))

        val id = entry.id
        val incremental = entry.incremental
        if (id.isBlank() || incremental.isBlank()) {
            throw IllegalStateException(tr("Unexpected response from Google"))
        }
        val idMonth = buildMonth(id)
        val canaryMonth = entry.previewId?.let { preview ->
            canaryMonthPattern.find(preview)?.let { "${it.groupValues[1]}-${it.groupValues[2]}" }
        }
        val month = canaryMonth ?: idMonth ?: levels.keys.maxOrNull()
        val securityPatch = month?.let { levels[it] } ?: month?.let { "$it-05" }
            ?: throw IllegalStateException(tr("Unexpected response from Google"))

        return when (channel) {
            PifChannel.RELEASE -> {
                val version = entry.versionName?.removePrefix("Android ")?.trim().orEmpty()
                if (version.isBlank()) throw IllegalStateException(tr("Unexpected response from Google"))
                val track = entry.versionName?.trim()?.takeIf { it.isNotEmpty() } ?: "Android $version"
                GooglePifBuild(
                    codename = device.codename,
                    model = device.model,
                    channel = channel,
                    buildId = id,
                    incremental = incremental,
                    release = version,
                    track = track,
                    securityPatch = securityPatch,
                    fingerprint = "google/${device.codename}/${device.codename}:$version/$id/$incremental:user/release-keys",
                )
            }
            PifChannel.BETA, PifChannel.CANARY -> {
                val betaProduct = "${device.codename}_beta"
                val track = listOfNotNull(entry.trackName, entry.trackVersion)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                GooglePifBuild(
                    codename = device.codename,
                    model = device.model,
                    channel = channel,
                    buildId = id,
                    incremental = incremental,
                    release = "CANARY",
                    track = track,
                    securityPatch = securityPatch,
                    fingerprint = "google/$betaProduct/${device.codename}:CANARY/$id/$incremental:user/release-keys",
                )
            }
        }
    }

    private suspend fun fetchApiKey(): String {
        val html = Http.getText(FLASH_PAGE)
        return apiKeyPattern.find(html)?.value
            ?: throw IllegalStateException(tr("Unexpected response from Google"))
    }

    private suspend fun fetchBuilds(product: String, key: String): List<BuildEntry> {
        val url = "$BUILD_API?product=$product&key=$key"
        val text = Http.getText(url, mapOf("Referer" to FLASH_PAGE))
        val root = JSONObject(text)
        val array = root.optJSONArray("flashstationBuild")
            ?: throw IllegalStateException(tr("Unexpected response from Google"))
        val entries = mutableListOf<BuildEntry>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val preview = item.optJSONObject("previewMetadata")
            val release = item.optJSONObject("releaseBuildMetadata")
            entries += BuildEntry(
                id = item.optString("releaseCandidateName"),
                incremental = item.optString("buildId"),
                versionName = item.optString("versionName").takeIf { it.isNotBlank() },
                notes = release?.optString("notes")?.takeIf { it.isNotBlank() },
                trackName = preview?.optString("releaseTrackName")?.takeIf { it.isNotBlank() },
                trackVersion = preview?.optString("releaseTrackVersionName")?.takeIf { it.isNotBlank() },
                previewId = preview?.optString("id")?.takeIf { it.isNotBlank() },
                active = preview?.optBoolean("active") == true,
                canary = preview?.optBoolean("canary") == true,
                latestRelease = release?.optBoolean("latest") == true,
            )
        }
        return entries
    }

    /** Maps `YYYY-MM` to the Pixel security patch level Google lists for that bulletin. */
    private suspend fun fetchPatchLevels(): Map<String, String> {
        val page = Http.getText(BULLETIN_PAGE)
        val levels = mutableMapOf<String, String>()
        bulletinRowPattern.findAll(page).forEach { row ->
            val month = bulletinLinkPattern.find(row.value)?.groupValues?.get(1) ?: return@forEach
            val level = bulletinLevelPattern.findAll(row.value).lastOrNull()?.groupValues?.get(1) ?: return@forEach
            if (level.startsWith(month)) levels[month] = level
        }
        return levels
    }

    /** `YYMMDD` segment of a build id as `YYYY-MM`, e.g. `CP4A.261205.008.B2` -> `2026-12`. */
    internal fun buildMonth(id: String): String? {
        val match = buildDatePattern.find(id) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        if (month !in 1..12) return null
        return String.format(java.util.Locale.US, "%04d-%02d", 2000 + year, month)
    }

    private fun majorVersion(trackName: String?): Int =
        trackName?.let { androidVersionPattern.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0

    private data class BuildEntry(
        val id: String,
        val incremental: String,
        val versionName: String?,
        val notes: String?,
        val trackName: String?,
        val trackVersion: String?,
        val previewId: String?,
        val active: Boolean,
        val canary: Boolean,
        val latestRelease: Boolean,
    )
}
