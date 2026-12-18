package com.minosuko.kitsunebox.core

import java.security.cert.X509Certificate

/**
 * RKP (Remote Key Provisioning) device-source detection.
 *
 * RKP keybox certificates carry a Provisioning Information extension (OID 1.3.6.1.4.1.11129.2.1.30)
 * whose value is a CBOR map; `map[3]` holds the device manufacturer name recorded by Google
 * (for example Xiaomi / OnePlus / nubia). A minimal DER / CBOR reader extracts just that field
 * without pulling in BouncyCastle or verifying the whole chain.
 */
object RkpExtension {

    const val OID = "1.3.6.1.4.1.11129.2.1.30"

    /** Reads the manufacturer from the certificate's provisioning extension; null if not RKP. */
    fun manufacturerOf(certificate: X509Certificate): String? = try {
        manufacturerFromExtensionValue(certificate.getExtensionValue(OID))
    } catch (_: Throwable) {
        null
    }

    /**
     * [X509Certificate.getExtensionValue] returns a DER OCTET STRING wrapping the extension value;
     * the AOSP encoding may wrap another OCTET STRING before the CBOR map. Peel OCTET STRINGs
     * until a CBOR map (first byte 0xA0..0xBF) is reached, then parse it.
     */
    internal fun manufacturerFromExtensionValue(extensionValue: ByteArray?): String? {
        var data = extensionValue ?: return null
        repeat(4) {
            val first = data.firstOrNull()?.let { it.toInt() and 0xFF } ?: return null
            if (first in 0xA0..0xBF) return parseManufacturerCbor(data)
            if (first != 0x04) return null
            val tlv = readDer(0, data) ?: return null
            val content = data.copyOfRange(tlv.valueStart, tlv.valueEnd)
            if (content.isEmpty()) return null
            val next = content[0].toInt() and 0xFF
            if (next in 0xA0..0xBF) return parseManufacturerCbor(content)
            data = content
        }
        return null
    }

    internal fun parseManufacturerCbor(cbor: ByteArray): String? =
        runCatching { CborReader(cbor).readManufacturer() }.getOrNull()

    internal fun sanitizeManufacturer(raw: String?): String? {
        val text = raw
            ?.filter { it.code in 0x20..0x7E }
            ?.replace(whitespace, " ")
            ?.trim()
            ?.take(48)
            ?.trim()
        return text?.takeIf { it.isNotEmpty() }
    }

    private val whitespace = Regex("\\s+")

    private data class DerTlv(val tag: Int, val valueStart: Int, val valueEnd: Int)

    private fun readDer(start: Int, data: ByteArray): DerTlv? {
        var p = start
        if (p >= data.size) return null
        var tag = data[p++].toInt() and 0xFF
        if ((tag and 0x1F) == 0x1F) {
            // High tag numbers: skip continuation bytes; we only need single-byte tags here.
            while (p < data.size && (data[p].toInt() and 0x80) != 0) p++
            if (p >= data.size) return null
            p++
            tag = -1
        }
        if (p >= data.size) return null
        val lenByte = data[p++].toInt() and 0xFF
        val length: Int = when {
            lenByte < 0x80 -> lenByte
            lenByte == 0x80 || lenByte == 0xFF -> return null
            else -> {
                val count = lenByte and 0x7F
                if (count > 4 || p + count > data.size) return null
                var value = 0
                repeat(count) {
                    value = (value shl 8) or (data[p++].toInt() and 0xFF)
                }
                value
            }
        }
        if (length < 0) return null
        val valueStart = p
        val valueEnd = p + length
        if (valueEnd < valueStart || valueEnd > data.size) return null
        return DerTlv(tag, valueStart, valueEnd)
    }

    private class CborReader(private val data: ByteArray) {
        private var pos = 0

        private data class Head(val major: Int, val argument: Long)

        fun readManufacturer(): String? {
            val map = readHead() ?: return null
            if (map.major != 5 || map.argument < 0 || map.argument > 512) return null
            var index = 0L
            while (index < map.argument) {
                val keyHead = readHead() ?: return null
                if (keyHead.major == 3) {
                    val keyText = readText(keyHead) ?: return null
                    if (keyText == "3") {
                        val valueHead = readHead() ?: return null
                        if (valueHead.major == 3) {
                            val text = readText(valueHead)
                            sanitizeManufacturer(text)?.let { return it }
                        } else if (!skipBody(valueHead)) {
                            return null
                        }
                        index++
                        continue
                    }
                    if (!skipValue()) return null
                    index++
                    continue
                }
                val isKeyThree = keyHead.major == 0 && keyHead.argument == 3L
                if (isKeyThree) {
                    val valueHead = readHead() ?: return null
                    if (valueHead.major == 3) {
                        val text = readText(valueHead)
                        sanitizeManufacturer(text)?.let { return it }
                    } else if (!skipBody(valueHead)) {
                        return null
                    }
                } else {
                    if (keyHead.major != 0 && keyHead.major != 1) {
                        if (!skipBody(keyHead)) return null
                    }
                    if (!skipValue()) return null
                }
                index++
            }
            return null
        }

        private fun readHead(): Head? {
            if (pos >= data.size) return null
            val b = data[pos++].toInt() and 0xFF
            val major = b ushr 5
            val ai = b and 0x1F
            val argument: Long = when {
                ai < 24 -> ai.toLong()
                ai == 24 -> {
                    if (pos + 1 > data.size) return null
                    (data[pos++].toLong() and 0xFF)
                }
                ai == 25 -> {
                    if (pos + 2 > data.size) return null
                    val v = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                    pos += 2
                    v.toLong()
                }
                ai == 26 -> {
                    if (pos + 4 > data.size) return null
                    var v = 0L
                    repeat(4) { v = (v shl 8) or (data[pos++].toLong() and 0xFF) }
                    v
                }
                ai == 27 -> {
                    if (pos + 8 > data.size) return null
                    var v = 0L
                    repeat(8) { v = (v shl 8) or (data[pos++].toLong() and 0xFF) }
                    v
                }
                ai == 31 -> -1L
                else -> return null
            }
            return Head(major, argument)
        }

        private fun readText(head: Head): String? {
            if (head.major != 3 || head.argument < 0) return null
            val length = head.argument
            if (length > 4096 || pos + length > data.size) return null
            val start = pos
            pos += length.toInt()
            return String(data, start, length.toInt(), Charsets.UTF_8)
        }

        private fun skipValue(): Boolean {
            val head = readHead() ?: return false
            return skipBody(head)
        }

        private fun skipBody(head: Head): Boolean = when (head.major) {
            0, 1, 7 -> true
            2, 3 -> {
                if (head.argument < 0 || head.argument > (data.size - pos)) return false
                pos += head.argument.toInt()
                true
            }
            4 -> skipCollection(head.argument)
            5 -> {
                if (head.argument < 0) {
                    while (pos < data.size) {
                        if ((data[pos].toInt() and 0xFF) == 0xFF) {
                            pos++
                            return true
                        }
                        if (!skipValue() || !skipValue()) return false
                    }
                    false
                } else {
                    if (head.argument > 100_000) return false
                    var i = 0L
                    while (i < head.argument) {
                        if (!skipValue() || !skipValue()) return false
                        i++
                    }
                    true
                }
            }
            6 -> skipValue()
            else -> false
        }

        private fun skipCollection(count: Long): Boolean {
            if (count < 0) {
                while (pos < data.size) {
                    if ((data[pos].toInt() and 0xFF) == 0xFF) {
                        pos++
                        return true
                    }
                    if (!skipValue()) return false
                }
                return false
            }
            if (count > 100_000) return false
            var i = 0L
            while (i < count) {
                if (!skipValue() || !skipValue()) return false
                i++
            }
            return true
        }
    }
}
