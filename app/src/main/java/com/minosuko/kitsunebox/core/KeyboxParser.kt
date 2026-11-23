package com.minosuko.kitsunebox.core

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr

data class KeyboxMeta(
    val valid: Boolean,
    val keyboxCount: Int,
    val deviceId: String?,
    val algorithm: String?,
    val declaredCertificates: Int?,
    val certificateCount: Int,
    val earliestExpiry: Long?,
    val sha256: String,
    val size: Int,
    val error: String? = null,
) {
    fun expiryText(): String = earliestExpiry?.let { formatDate(it) } ?: tr("Unknown")

    companion object {
        private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        fun formatDate(epochMillis: Long): String = synchronized(dateFormat) {
            dateFormat.format(Date(epochMillis))
        }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

/** Parses keybox.xml and validates the pieces Tricky Store actually needs. */
object KeyboxParser {

    fun parse(bytes: ByteArray): KeyboxMeta {
        val sha = KeyboxMeta.sha256Hex(bytes)
        var keyboxCount = 0
        var deviceId: String? = null
        var algorithm: String? = null
        var declaredCerts: Int? = null
        var privateKeys = 0
        var certificates = 0
        val expiryCandidates = mutableListOf<Long>()
        var sawRootTag = false
        var currentTag: String? = null
        val certificateBuffer = StringBuilder()
        val privateKeyBuffer = StringBuilder()

        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(ByteArrayInputStream(bytes), null)
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name
                        when (parser.name) {
                            "AndroidAttestation" -> sawRootTag = true
                            "Keybox" -> {
                                keyboxCount++
                                if (deviceId == null) deviceId = parser.getAttributeValue(null, "DeviceID")
                            }
                            "Key" -> if (algorithm == null) algorithm = parser.getAttributeValue(null, "algorithm")
                            "NumberOfCertificates" -> {
                                if (declaredCerts == null) {
                                    declaredCerts = parser.nextText().trim().toIntOrNull()
                                    currentTag = null
                                }
                            }
                            "Certificate" -> certificateBuffer.setLength(0)
                            "PrivateKey" -> privateKeyBuffer.setLength(0)
                        }
                    }

                    XmlPullParser.TEXT -> {
                        when (currentTag) {
                            "Certificate" -> certificateBuffer.append(parser.text)
                            "PrivateKey" -> privateKeyBuffer.append(parser.text)
                        }
                    }

                    XmlPullParser.END_TAG -> {
                        when (parser.name) {
                            "Certificate" -> {
                                certificates++
                                parseCertificate(certificateBuffer.toString())?.let { expiryCandidates += it }
                            }
                            "PrivateKey" -> if (privateKeyBuffer.isNotBlank()) privateKeys++
                        }
                        currentTag = null
                    }
                }
                event = parser.next()
            }
        } catch (t: Throwable) {
            DiagLog.error("keybox", tr("XML parsing failed"), t)
            return KeyboxMeta(
                valid = false,
                keyboxCount = 0,
                deviceId = null,
                algorithm = null,
                declaredCertificates = null,
                certificateCount = 0,
                earliestExpiry = null,
                sha256 = sha,
                size = bytes.size,
                error = tr("XML parsing failed: {0}: {1}", t.javaClass.simpleName, t.message),
            )
        }

        val error = when {
            !sawRootTag -> tr("Missing <AndroidAttestation> root tag")
            keyboxCount == 0 -> tr("No <Keybox> node")
            privateKeys == 0 -> tr("No usable <PrivateKey>")
            certificates == 0 -> tr("No usable <Certificate>")
            else -> null
        }

        return KeyboxMeta(
            valid = error == null,
            keyboxCount = keyboxCount,
            deviceId = deviceId,
            algorithm = algorithm,
            declaredCertificates = declaredCerts,
            certificateCount = certificates,
            earliestExpiry = expiryCandidates.minOrNull(),
            sha256 = sha,
            size = bytes.size,
            error = error,
        )
    }

    /**
     * The <Certificate> in keybox.xml usually appears in one of two forms: a full PEM (with BEGIN/END headers) or bare base64 (no headers),
     * and it may also be split by XML line breaks / indentation. Recognising only PEM would make parsing fail, causing "earliest expiry" to
     * occasionally show as unknown, so here whitespace is stripped and the result is base64-decoded, then handed to X509 for parsing; only a failure returns null.
     */
    private fun parseCertificate(pem: String): Long? = try {
        val compact = pem.filterNot { it.isWhitespace() }
        val body = if (compact.contains("BEGINCERTIFICATE")) {
            compact.substringAfter("BEGINCERTIFICATE").substringBefore("ENDCERTIFICATE")
        } else {
            compact
        }.filter { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
        if (body.length < 64) {
            null
        } else {
            val der = android.util.Base64.decode(body, android.util.Base64.DEFAULT)
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
            certificate.notAfter.time
        }
    } catch (_: Throwable) {
        null
    }
}
