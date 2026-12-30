package com.minosuko.kitsunebox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class KeyboxSecurityFingerprintTest {

    private fun item(
        sha256: String? = "a",
        updatedAt: Long? = 100L,
        downloadUrl: String? = "https://example.test/a.xml",
    ) = KeyboxItem(
        uid = "evoker:a.xml",
        sourceId = "evoker",
        sourceTitle = "evoker",
        name = "a.xml",
        updatedAt = updatedAt,
        expiresAt = null,
        status = KeyboxStatus.USABLE,
        strong = true,
        green = GreenRating.THREE_GREEN,
        greenCount = 3,
        redCount = 0,
        hasGreenRating = true,
        rkp = true,
        detailParts = listOf("RKP"),
        downloadUrl = downloadUrl,
        certCount = null,
        sizeBytes = null,
        sha256 = sha256,
        sourcePageUrl = "https://example.test/",
    )

    @Test
    fun fingerprintIsStableForSameRevision() {
        assertEquals(keyboxSecurityFingerprint(item()), keyboxSecurityFingerprint(item()))
    }

    @Test
    fun fingerprintChangesWhenContentShaChanges() {
        assertNotEquals(
            keyboxSecurityFingerprint(item(sha256 = "a")),
            keyboxSecurityFingerprint(item(sha256 = "b")),
        )
    }

    @Test
    fun fingerprintChangesWhenRevisionOrUrlChanges() {
        assertNotEquals(
            keyboxSecurityFingerprint(item(updatedAt = 100L)),
            keyboxSecurityFingerprint(item(updatedAt = 101L)),
        )
        assertNotEquals(
            keyboxSecurityFingerprint(item(downloadUrl = "https://example.test/a.xml")),
            keyboxSecurityFingerprint(item(downloadUrl = "https://example.test/b.xml")),
        )
    }
}
