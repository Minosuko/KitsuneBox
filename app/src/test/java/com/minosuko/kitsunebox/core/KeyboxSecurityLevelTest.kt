package com.minosuko.kitsunebox.core

import javax.security.auth.x500.X500Principal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyboxSecurityLevelTest {

    private val teeName = byteArrayOf(
        0x30, 0x0e, 0x31, 0x0c, 0x30, 0x0a,
        0x06, 0x03, 0x55, 0x04, 0x0a, 0x0c, 0x03, 0x54, 0x45, 0x45,
    )

    private val strongBoxName = byteArrayOf(
        0x30, 0x14, 0x31, 0x12, 0x30, 0x10,
        0x06, 0x03, 0x55, 0x04, 0x0a, 0x13, 0x09,
        0x53, 0x74, 0x72, 0x6f, 0x6e, 0x67, 0x42, 0x6f, 0x78,
    )

    @Test
    fun readsUtf8OrganizationFromDerSubjectName() {
        assertEquals("TEE", subjectOrganization(teeName))
    }

    @Test
    fun readsPrintableOrganizationFromDerSubjectName() {
        assertEquals("StrongBox", subjectOrganization(strongBoxName))
    }

    @Test
    fun readsOrganizationFromRealX500PrincipalDer() {
        val principal = X500Principal("CN=KitsuneBox,O=TEE")
        assertEquals("TEE", subjectOrganization(principal.encoded))
    }

    @Test
    fun missingOrMalformedOrganizationIsUnknown() {
        assertNull(subjectOrganization(X500Principal("CN=NoOrg").encoded))
        assertNull(subjectOrganization(byteArrayOf()))
        assertNull(subjectOrganization(byteArrayOf(0x30, 0x05, 0x31, 0x03, 0x30)))
    }

    @Test
    fun securityLevelRequiresEveryLeafOrganizationToAgree() {
        assertEquals(KeyboxSecurityLevel.TEE, keyboxSecurityLevelOf(listOf("TEE", "TEE")))
        assertEquals(KeyboxSecurityLevel.STRONGBOX, keyboxSecurityLevelOf(listOf("StrongBox")))
        assertEquals(KeyboxSecurityLevel.TEE, keyboxSecurityLevelOf(listOf(" TEE ")))

        assertNull(keyboxSecurityLevelOf(emptyList()))
        assertNull(keyboxSecurityLevelOf(listOf("TEE", "StrongBox")))
        assertNull(keyboxSecurityLevelOf(listOf("TEE", "Google LLC")))
        assertNull(keyboxSecurityLevelOf(listOf("TEE", null)))
        assertNull(keyboxSecurityLevelOf(listOf("")))
    }
}
