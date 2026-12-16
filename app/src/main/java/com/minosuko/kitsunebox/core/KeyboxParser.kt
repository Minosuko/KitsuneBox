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
        // Per-<Key> pairing state: the private key must match its certificate.
        var currentPrivateKey: String? = null
        var currentCertificate: String? = null
        var pairChecked = 0
        var pairMismatch = false

        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            // Disable DTD processing, then inspect tokens so a DOCTYPE is rejected
            // even when the parser would otherwise silently skip it.
            if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            }
            parser.setInput(ByteArrayInputStream(bytes), null)
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.DOCDECL -> error(tr("DOCTYPE is not allowed in keybox XML"))

                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name
                        when (parser.name) {
                            "AndroidAttestation" -> sawRootTag = true
                            "Keybox" -> {
                                keyboxCount++
                                if (deviceId == null) deviceId = parser.getAttributeValue(null, "DeviceID")
                            }
                            "Key" -> {
                                if (algorithm == null) algorithm = parser.getAttributeValue(null, "algorithm")
                                currentPrivateKey = null
                                currentCertificate = null
                            }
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

                    XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                        val text = parser.text ?: error(tr("Unresolved XML entity"))
                        when (currentTag) {
                            "Certificate" -> certificateBuffer.append(text)
                            "PrivateKey" -> privateKeyBuffer.append(text)
                        }
                    }

                    XmlPullParser.END_TAG -> {
                        when (parser.name) {
                            "Certificate" -> {
                                certificates++
                                val text = certificateBuffer.toString()
                                parseCertificate(text)?.let { expiryCandidates += it }
                                if (currentCertificate == null) currentCertificate = text
                            }
                            "PrivateKey" -> {
                                if (privateKeyBuffer.isNotBlank()) {
                                    privateKeys++
                                    currentPrivateKey = privateKeyBuffer.toString()
                                }
                            }
                            "Key" -> {
                                val key = currentPrivateKey
                                val cert = currentCertificate
                                if (key != null && cert != null) {
                                    // null = not verifiable (unsupported key type), not a mismatch
                                    when (privateKeyMatchesCertificate(key, cert)) {
                                        true -> pairChecked++
                                        false -> pairMismatch = true
                                        null -> Unit
                                    }
                                }
                                currentPrivateKey = null
                                currentCertificate = null
                            }
                        }
                        currentTag = null
                    }
                }
                event = parser.nextToken()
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
            pairMismatch -> tr("Private key does not match its certificate: Tricky Store would fail to load this keybox")
            else -> null
        }

        if (pairChecked > 0) {
            DiagLog.info("keybox", tr("Key/certificate pairing verified for {0} pair(s)", pairChecked))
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
     * Signs a probe with the private key and verifies the signature against the certificate's
     * public key. Selects the ECDSA digest by curve size, with SHA-256 as the fallback
     * when the provider does not expose the EC parameters.
     *
     * @return true = match, false = mismatch, null = not verifiable (unsupported key type / parse error).
     */
    private fun privateKeyMatchesCertificate(privateKeyPem: String, certificatePem: String): Boolean? {
        val keyDer = pemBody(privateKeyPem, "PRIVATEKEY") ?: return null
        val certDer = pemBody(certificatePem, "CERTIFICATE") ?: return null
        val privateKey = runCatching {
            val spec = java.security.spec.PKCS8EncodedKeySpec(keyDer)
            runCatching { java.security.KeyFactory.getInstance("EC").generatePrivate(spec) }
                .recoverCatching { java.security.KeyFactory.getInstance("RSA").generatePrivate(spec) }
                .getOrNull()
        }.getOrNull() ?: return null

        val cert = runCatching {
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        }.getOrNull() ?: return null

        val signatureAlgorithm = when (privateKey.algorithm.uppercase(Locale.US)) {
            "EC", "ECDSA" -> {
                val bits = runCatching {
                    (privateKey as? java.security.interfaces.ECPrivateKey)?.params?.curve?.field?.fieldSize
                }.getOrNull()
                when {
                    bits == null || bits <= 256 -> "SHA256withECDSA"
                    bits <= 384 -> "SHA384withECDSA"
                    else -> "SHA512withECDSA"
                }
            }
            "RSA" -> "SHA256withRSA"
            else -> return null
        }
        return runCatching {
            val probe = "kitsunebox-keybox-pairing-probe".toByteArray()
            val signer = java.security.Signature.getInstance(signatureAlgorithm)
            signer.initSign(privateKey)
            signer.update(probe)
            val signature = signer.sign()
            val verifier = java.security.Signature.getInstance(signatureAlgorithm)
            verifier.initVerify(cert.publicKey)
            verifier.update(probe)
            verifier.verify(signature)
        }.getOrNull()
    }

    /** Extracts the base64 body from a PEM block (or bare base64); null when too short to be a key/cert. */
    private fun pemBody(text: String, marker: String): ByteArray? {
        val compact = text.filterNot { it.isWhitespace() }
        val body = if (compact.contains("BEGIN$marker")) {
            compact.substringAfter("BEGIN$marker").substringBefore("END$marker")
        } else {
            compact
        }.filter { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
        if (body.length < 32) return null
        return runCatching { android.util.Base64.decode(body, android.util.Base64.DEFAULT) }.getOrNull()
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
