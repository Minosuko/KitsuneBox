package com.minosuko.kitsunebox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RkpSelfSignTest {

    @Test
    fun protocolWireNamesRoundTrip() {
        assertEquals(RkpProtocol.AUTO, RkpProtocol.fromWire("auto"))
        assertEquals(RkpProtocol.V2, RkpProtocol.fromWire(" V2 "))
        assertEquals(RkpProtocol.V1, RkpProtocol.fromWire("v1"))
        assertEquals(RkpProtocol.V1_NATIVE, RkpProtocol.fromWire("v1-native"))
        assertNull(RkpProtocol.fromWire(null))
        assertNull(RkpProtocol.fromWire("v3"))
    }

    @Test
    fun parsesEveryAttemptFromAutoFailureMessage() {
        val message = "all available issuance methods failed: " +
            "v2 [ta_rejected]: device rejected request; retry later; " +
            "v1 [ta_timeout]: timed out; " +
            "v1-native [unsupported_device]: provider does not support this command"
        val attempts = RkpSelfSign.parseAttemptsFromMessage(message)

        assertEquals(listOf("v2", "v1", "v1-native"), attempts.map { it.method })
        assertEquals(listOf("ta_rejected", "ta_timeout", "unsupported_device"), attempts.map { it.code })
        assertEquals("device rejected request; retry later", attempts[0].message)
        assertEquals("timed out", attempts[1].message)
        assertEquals("provider does not support this command", attempts[2].message)
        assertTrue(attempts.none { it.succeeded })
        assertTrue(RkpSelfSign.parseAttemptsFromMessage(message).none { it.succeeded })
    }

    @Test
    fun parsesSingleAttemptAndMultilineMessage() {
        val attempts = RkpSelfSign.parseAttemptsFromMessage(
            "v1-native [invalid_ta_response]: first line\nsecond line",
        )

        assertEquals(1, attempts.size)
        assertEquals("v1-native", attempts.single().method)
        assertEquals("invalid_ta_response", attempts.single().code)
        assertEquals("first line\nsecond line", attempts.single().message)
    }

    @Test
    fun unrelatedErrorTextHasNoAttempts() {
        assertTrue(
            RkpSelfSign.parseAttemptsFromMessage("Root access is required").isEmpty(),
        )
    }

    @Test
    fun resultLogNeverIncludesKeyboxXml() {
        val result = RkpRunResult(
            success = true,
            keyboxXml = "<keybox>TOP_SECRET_PRIVATE_KEY</keybox>",
            protocol = "v2",
        )
        val lines = RkpSelfSign.resultLogLines(result)
        val log = lines.joinToString("\n")

        assertTrue(lines.contains("result: OK"))
        assertTrue(lines.contains("csr protocol: v2"))
        assertTrue(lines.contains("keybox and private key data omitted"))
        assertFalse(log.contains("TOP_SECRET_PRIVATE_KEY"))
        assertFalse(log.contains("keybox_xml"))
    }

    @Test
    fun resultLogShowsFailureAttemptsAndInstall() {
        val result = RkpRunResult(
            success = false,
            protocol = "auto",
            attempts = listOf(RkpAttempt("v2", "ta_timeout", "timed out")),
            error = "all available issuance methods failed",
            errorCode = "all_methods_failed",
            install = RkpInstallResult(
                success = false,
                title = "Cannot auto-overwrite",
                detail = "The keybox path is not determined yet.",
                target = "/data/adb/tricky_store/keybox.xml",
                backupPath = "/data/adb/tricky_store/keybox.xml.bak",
            ),
        )
        val lines = RkpSelfSign.resultLogLines(result)

        assertTrue(lines.contains("result: FAILED"))
        assertTrue(lines.contains("error code: all_methods_failed"))
        assertTrue(lines.contains("- v2 [ta_timeout]: timed out"))
        assertTrue(lines.contains("auto overwrite: FAILED"))
        assertTrue(lines.contains("backup: /data/adb/tricky_store/keybox.xml.bak"))
        assertFalse(lines.any { it.contains("keybox_xml") })
    }
}
