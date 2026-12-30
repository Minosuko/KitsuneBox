package com.minosuko.kitsunebox.core

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboxParserTest {

    @Test
    fun formatsLeafSerialAsUppercaseEvenHex() {
        assertEquals(
            "01815384A5D61F0E777DD4B6282CEF21B689E513",
            KeyboxParser.formatLeafSerial(BigInteger("01815384a5d61f0e777dd4b6282cef21b689e513", 16)),
        )
        assertEquals("0A", KeyboxParser.formatLeafSerial(BigInteger("a", 16)))
        assertEquals("FF", KeyboxParser.formatLeafSerial(BigInteger("ff", 16)))
    }
}
