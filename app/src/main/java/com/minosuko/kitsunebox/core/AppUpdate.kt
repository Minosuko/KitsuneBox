package com.minosuko.kitsunebox.core

import org.json.JSONObject

/** Latest GitHub Release information for KitsuneBox itself. */
data class AppRelease(
    val version: String,
    val tag: String,
    val name: String?,
    val notes: String?,
    val htmlUrl: String,
    val publishedAt: String?,
    val prerelease: Boolean,
)

/** Pure helpers for in-app update checks and their dialog text. */
object AppUpdateChecker {

    const val REPO = "Minosuko/KitsuneBox"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"

    internal fun parseRelease(json: JSONObject): AppRelease {
        val tag = json.optString("tag_name").trim()
        val version = tag.removePrefix("v").removePrefix("V").ifBlank {
            json.optString("name").trim().removePrefix("v").removePrefix("V")
        }
        return AppRelease(
            version = version,
            tag = tag,
            name = json.optString("name").takeIf { it.isNotBlank() },
            notes = json.optString("body").takeIf { it.isNotBlank() },
            htmlUrl = json.optString("html_url").takeIf { it.isNotBlank() } ?: RELEASES_PAGE,
            publishedAt = json.optString("published_at").takeIf { it.isNotBlank() },
            prerelease = json.optBoolean("prerelease", false),
        )
    }

    /** Whether the online version is newer than the running one; unparseable versions do not report an update. */
    fun isNewer(currentVersion: String, latestVersion: String): Boolean {
        val current = currentVersion.trim().removePrefix("v").removePrefix("V")
        val latest = latestVersion.trim().removePrefix("v").removePrefix("V")
        if (current.isBlank() || latest.isBlank()) return false
        val numeric = Regex("""^\d+(\.\d+)*$""")
        if (!numeric.matches(current) || !numeric.matches(latest)) return false
        val cmp = ModuleUpdateChecker.compareVersions(current, latest) ?: return false
        return cmp < 0
    }

    /** Cold-start auto-check prompt decision: returns only a release genuinely newer than the running build. */
    fun startupUpdate(currentVersion: String, release: AppRelease?): AppRelease? =
        release?.takeIf { isNewer(currentVersion, it.version) }

    /** Plain-text summary for the update dialog: strips HTML tags and common Markdown markup. */
    fun displayNotes(raw: String?, maxChars: Int = 1800): String {
        var text = raw.orEmpty().replace("\r\n", "\n").replace('\r', '\n')
        text = text.replace(Regex("""(?is)<!--.*?-->"""), "")
        text = text.replace(Regex("""(?is)<(script|style)[^>]*>.*?</\1>"""), "")
        text = text.replace(Regex("""(?is)<img[^>]*>"""), "")
        text = text.replace(Regex("""(?is)<br\s*/?>"""), "\n")
        text = text.replace(Regex("""(?is)</(p|div|li|ul|ol|h[1-6]|details|summary)>"""), "\n")
        text = text.replace(Regex("""(?is)<[^>]+>"""), "")
        text = text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        text = text.replace(Regex("""(?m)^\s{0,3}#{1,6}\s*"""), "")
        text = text.replace(Regex("""\*\*(.+?)\*\*"""), "$1")
        text = text.replace(Regex("""__(.+?)__"""), "$1")
        text = text.replace(Regex("""`([^`]+)`"""), "$1")
        text = text.replace(Regex("""```[A-Za-z0-9_-]*\n?"""), "")
        text = text.replace(Regex("""!\[[^\]]*]\([^)]*\)"""), "")
        text = text.replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")
        text = text.replace(Regex("""(?m)^\s*>\s?"""), "")
        text = text.replace(Regex("""(?m)^\s*[-*+]\s+"""), "• ")
        text = text.replace(Regex("""\n{3,}"""), "\n\n").trim()
        return if (text.length > maxChars) text.take(maxChars).trimEnd() + "…" else text
    }
}
