package com.minosuko.kitsunebox.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {

    private fun release(version: String) = AppRelease(
        version = version.removePrefix("v"),
        tag = "v${version.removePrefix("v")}",
        name = null,
        notes = null,
        htmlUrl = "https://example.invalid/release",
        publishedAt = null,
        prerelease = false,
    )

    @Test
    fun isNewerComparesVersionsAndIgnoresInvalidOnes() {
        assertTrue(AppUpdateChecker.isNewer("3.7.1", "3.7.2"))
        assertTrue(AppUpdateChecker.isNewer("3.7.1", "v3.8.0"))
        assertFalse(AppUpdateChecker.isNewer("3.7.2", "3.7.2"))
        assertFalse(AppUpdateChecker.isNewer("3.8.0", "3.7.2"))
        assertFalse(AppUpdateChecker.isNewer("dev", "3.7.2"))
    }

    @Test
    fun startupUpdateOnlyPromptsForNewerRelease() {
        val newer = release("v3.8.0")
        assertSame(newer, AppUpdateChecker.startupUpdate("3.7.1", newer))
        assertNull(AppUpdateChecker.startupUpdate("3.8.0", newer))
        assertNull(AppUpdateChecker.startupUpdate("3.9.0", newer))
        assertNull(AppUpdateChecker.startupUpdate("3.7.1", release("dev")))
        assertNull(AppUpdateChecker.startupUpdate("dev", newer))
        assertNull(AppUpdateChecker.startupUpdate("3.7.1", null))
    }

    @Test
    fun displayNotesStripsHtmlAndMarkdownForDialog() {
        val raw = """
            <!-- hidden -->
            <p align="center"><img src="https://example.invalid/icon.png" width="140" /></p>
            ## KitsuneBox v3.7.2
            - **New feature**: supports [details](https://example.invalid) and `auto`
            > hint
        """.trimIndent()
        val clean = AppUpdateChecker.displayNotes(raw)
        assertFalse(clean.contains("<p"))
        assertFalse(clean.contains("<img"))
        assertFalse(clean.contains("<!--"))
        assertFalse(clean.contains("**"))
        assertFalse(clean.contains("##"))
        assertFalse(clean.contains("```"))
        assertTrue(clean.contains("KitsuneBox v3.7.2"))
        assertTrue(clean.contains("• New feature: supports details and auto"))
        assertTrue(clean.contains("hint"))
        assertTrue(AppUpdateChecker.displayNotes("x".repeat(2000)).length <= 1801)
    }
}
