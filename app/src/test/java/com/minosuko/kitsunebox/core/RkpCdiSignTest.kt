package com.minosuko.kitsunebox.core

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RkpCdiSignTest {

    @Test
    fun normalizesHexSeedWithOptionalPrefixAndWhitespace() {
        val hex = "00112233445566778899AABBCCDDEEFF00112233445566778899aabbccddeeff"
        val expected = hex.lowercase()
        assertEquals(expected, RkpCdiSign.normalizeSeed(hex))
        assertEquals(expected, RkpCdiSign.normalizeSeed("0x$hex"))
        assertEquals(expected, RkpCdiSign.normalizeSeed(" 00 11 22 33 44 55 66 77 88 99 AA BB CC DD EE FF 00 11 22 33 44 55 66 77 88 99 aa bb cc dd ee ff  "))
        assertEquals(expected, RkpCdiSign.normalizeSeed("0X$hex"))
    }

    @Test
    fun normalizesBase64SeedVariants() {
        val bytes = ByteArray(32) { it.toByte() }
        val expected = bytes.joinToString("") { "%02x".format(it) }
        val standard = Base64.getEncoder().encodeToString(bytes)
        assertEquals(expected, RkpCdiSign.normalizeSeed(standard))
        assertEquals(expected, RkpCdiSign.normalizeSeed(standard.trimEnd('=')))
        assertEquals(expected, RkpCdiSign.normalizeSeed(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)))
        assertEquals(expected, RkpCdiSign.normalizeSeed(standard.chunked(8).joinToString(" ")))
    }

    @Test
    fun rejectsWrongLengthAndInvalidInput() {
        assertNull(RkpCdiSign.normalizeSeed(""))
        assertNull(RkpCdiSign.normalizeSeed("   "))
        assertNull(RkpCdiSign.normalizeSeed("00".repeat(31)))
        assertNull(RkpCdiSign.normalizeSeed("00".repeat(33)))
        assertNull(RkpCdiSign.normalizeSeed("not a seed"))
        assertNull(RkpCdiSign.normalizeSeed(Base64.getEncoder().encodeToString(ByteArray(31))))
        assertNull(RkpCdiSign.normalizeSeed(Base64.getEncoder().encodeToString(ByteArray(33))))
    }

    @Test
    fun resultLogNeverContainsKeyboxOrErrorDetailsBeyondMessage() {
        val result = RkpCdiResult(
            success = true,
            keyboxXml = "<AndroidAttestation>SECRET KEY MATERIAL</AndroidAttestation>",
            log = "",
        )
        val log = RkpCdiSign.resultLogLines(result).joinToString("\n")
        assertEquals(true, log.contains("result: OK"))
        assertEquals(false, log.contains("SECRET KEY MATERIAL"))
        assertEquals(false, log.contains("<AndroidAttestation>"))
    }
}
