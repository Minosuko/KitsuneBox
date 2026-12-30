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
    /** The notBefore of the same certificate as [earliestExpiry], used to compute the remaining-lifetime percentage. */
    val earliestIssuedAt: Long? = null,
    val sha256: String,
    val size: Int,
    /** Manufacturer from the RKP provisioning extension (map[3]); null for non-RKP keyboxes. */
    val rkpManufacturer: String? = null,
    /**
     * Security level declared by every leaf certificate's Subject O. TEE / StrongBox only when
     * every chain's leaf agrees; any missing, unknown or mixed value returns null.
     */
    val securityLevel: KeyboxSecurityLevel? = null,
    /**
     * Leaf certificate serial in normalized uppercase hex. Used as the stable DeviceID for
     * display and logs; falls back to the XML `DeviceID` attribute when no leaf serial exists.
     */
    val leafSerialNumber: String? = null,
    val error: String? = null,
) {
    /** The manufacturer's resolved brand; null when the certificate is not RKP. */
    val rkpBrand: RkpBrand? get() = RkpBrandCatalog.resolve(rkpManufacturer)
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
        var declaredDeviceId: String? = null
        var leafSerialNumber: String? = null
        var algorithm: String? = null
        var declaredCerts: Int? = null
        var privateKeys = 0
        var certificates = 0
        val validityCandidates = mutableListOf<CertValidity>()
        // One leaf certificate per <Key>: collect its Subject O so a mixed TEE / StrongBox keybox
        // is reported as unknown instead of silently picking the first chain's level.
        val leafOrganizations = mutableListOf<String?>()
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
                                if (declaredDeviceId == null) declaredDeviceId = parser.getAttributeValue(null, "DeviceID")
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
                                parseCertificate(text)?.let { validityCandidates += it }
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
                                leafOrganizations += cert?.let(::certificateOrganization)
                                if (leafSerialNumber == null && cert != null) {
                                    leafSerialNumber = certificateSerial(cert)
                                }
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


        // Take the issue/expiry time of the same certificate so the percentage is remaining / that certificate's own lifetime.
        val earliest = validityCandidates.minByOrNull { it.expiresAt }
        val rkpManufacturer = validityCandidates.firstNotNullOfOrNull { it.manufacturer }
        // DeviceID in keybox.xml is free-form and is sometimes used as a source watermark. Prefer
        // the leaf certificate serial (normalized uppercase hex) as the stable, neutral identifier.
        val deviceId = leafSerialNumber ?: declaredDeviceId
        return KeyboxMeta(
            valid = error == null,
            keyboxCount = keyboxCount,
            deviceId = deviceId,
            algorithm = algorithm,
            declaredCertificates = declaredCerts,
            certificateCount = certificates,
            earliestExpiry = earliest?.expiresAt,
            earliestIssuedAt = earliest?.issuedAt,
            sha256 = sha,
            size = bytes.size,
            rkpManufacturer = rkpManufacturer,
            securityLevel = keyboxSecurityLevelOf(leafOrganizations),
            leafSerialNumber = leafSerialNumber,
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
        val keyDer = privateKeyDer(privateKeyPem) ?: return null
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

        // Different key families (e.g. EC key with RSA cert) are definitely a mismatch, not "unverifiable".
        val keyAlg = privateKey.algorithm.uppercase(Locale.US)
        val certAlg = cert.publicKey.algorithm.uppercase(Locale.US)
        val sameFamily = when {
            (keyAlg == "EC" || keyAlg == "ECDSA") && (certAlg == "EC" || certAlg == "ECDSA") -> true
            keyAlg == "RSA" && certAlg == "RSA" -> true
            else -> false
        }
        if (!sameFamily) return false

        val signatureAlgorithm = when (keyAlg) {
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
        return try {
            val probe = "kitsunebox-keybox-pairing-probe".toByteArray()
            val signer = java.security.Signature.getInstance(signatureAlgorithm)
            signer.initSign(privateKey)
            signer.update(probe)
            val signature = signer.sign()
            val verifier = java.security.Signature.getInstance(signatureAlgorithm)
            verifier.initVerify(cert.publicKey)
            verifier.update(probe)
            verifier.verify(signature)
        } catch (t: Throwable) {
            // Within the same key family a signing/verification exception usually means a mismatched key
            // (different curve, key length, etc.); do not treat it as "unverifiable" or a bad keybox would pass.
            DiagLog.warn("keybox", tr("Private key / certificate pairing check failed: {0}: {1}", t.javaClass.simpleName, t.message))
            false
        }
    }

    /**
     * Extracts the private key DER: supports PKCS#8 (`BEGIN PRIVATE KEY`) and SEC1 (`BEGIN EC PRIVATE KEY`).
     * Wrapping SEC1 as PKCS#8 lets the same KeyFactory path verify the pairing.
     */
    private fun privateKeyDer(pem: String): ByteArray? {
        val compact = pem.filterNot { it.isWhitespace() }
        val isSec1 = compact.contains("BEGINECPRIVATEKEY")
        val marker = if (isSec1) "ECPRIVATEKEY" else "PRIVATEKEY"
        val wrapped = compact.contains("BEGIN$marker") && compact.contains("END$marker")
        val body = if (wrapped) {
            compact.substringAfter("BEGIN$marker").substringBefore("END$marker")
        } else {
            compact
        }.filter { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
        if (body.length < 32) return null
        val der = runCatching { android.util.Base64.decode(body, android.util.Base64.DEFAULT) }.getOrNull() ?: return null
        return if (isSec1) wrapSec1AsPkcs8(der) else der
    }

    /**
     * SEC1 ECPrivateKey cannot be handed directly to PKCS8EncodedKeySpec: wrap it as
     * `SEQUENCE { INTEGER 0, SEQUENCE { id-ecPublicKey OID, curve OID }, OCTET STRING(sec1) }` per RFC 5958.
     * The curve OID comes from SEC1's [0] parameters; null when the curve parameters are missing.
     */
    private fun wrapSec1AsPkcs8(sec1: ByteArray): ByteArray? {
        if (sec1.size < 8 || (sec1[0].toInt() and 0xFF) != 0x30) return null
        val (seqLen, seqOffset) = derLength(sec1, 1) ?: return null
        val seqEnd = seqOffset + seqLen
        if (seqEnd > sec1.size) return null
        var pos = seqOffset
        var oidTlv: ByteArray? = null
        val innerBody = java.io.ByteArrayOutputStream()
        while (pos < seqEnd) {
            val tag = sec1[pos].toInt() and 0xFF
            val (len, contentStart) = derLength(sec1, pos + 1) ?: return null
            val contentEnd = contentStart + len
            if (contentEnd > seqEnd) return null
            if (tag == 0xA0) {
                val inner = sec1.copyOfRange(contentStart, contentEnd)
                if (inner.isNotEmpty() && (inner[0].toInt() and 0xFF) == 0x06) oidTlv = inner
            } else {
                innerBody.write(sec1, pos, contentEnd - pos)
            }
            pos = contentEnd
        }
        val curveOid = oidTlv ?: return null
        val ecPublicKeyOid = byteArrayOf(0x06, 0x07, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01)
        val algorithm = derTlv(0x30, ecPublicKeyOid + curveOid)
        val version = byteArrayOf(0x02, 0x01, 0x00)
        val innerSec1 = derTlv(0x30, innerBody.toByteArray())
        val octet = derTlv(0x04, innerSec1)
        return derTlv(0x30, version + algorithm + octet)
    }

    /** Reads a DER length field: returns (content length, content start offset). */
    private fun derLength(data: ByteArray, offset: Int): Pair<Int, Int>? {
        if (offset >= data.size) return null
        val first = data[offset].toInt() and 0xFF
        if (first < 0x80) return first to offset + 1
        val count = first and 0x7F
        if (count == 0 || count > 4 || offset + 1 + count > data.size) return null
        var len = 0L
        for (i in 0 until count) {
            len = (len shl 8) or (data[offset + 1 + i].toInt() and 0xFF).toLong()
        }
        if (len < 0 || len > Int.MAX_VALUE) return null
        return len.toInt() to (offset + 1 + count)
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val header = when {
            len < 0x80 -> byteArrayOf(tag.toByte(), len.toByte())
            len < 0x100 -> byteArrayOf(tag.toByte(), 0x81.toByte(), len.toByte())
            else -> byteArrayOf(tag.toByte(), 0x82.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte())
        }
        return header + content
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

    private data class CertValidity(
        val issuedAt: Long,
        val expiresAt: Long,
        val manufacturer: String?,
    )

    /**
     * The <Certificate> in keybox.xml usually appears in one of two forms: a full PEM (with BEGIN/END headers) or bare base64 (no headers),
     * and it may also be split by XML line breaks / indentation. Recognising only PEM would make parsing fail, causing "earliest expiry" to
     * occasionally show as unknown, so here whitespace is stripped and the result is base64-decoded, then handed to X509 for parsing; only a failure returns null.
     */
    /** Normalizes a leaf certificate serial into uppercase hex with an even number of digits. */
    internal fun formatLeafSerial(serial: java.math.BigInteger): String {
        val hex = serial.toString(16).uppercase(Locale.US)
        return if (hex.length % 2 == 0) hex else "0$hex"
    }

    /** Reads the certificate serial as a normalized hex string; null when the PEM cannot be parsed. */
    private fun certificateSerial(pem: String): String? = runCatching {
        val body = pemBody(pem, "CERTIFICATE") ?: return null
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(body)) as X509Certificate
        formatLeafSerial(certificate.serialNumber)
    }.getOrNull()

    private fun parseCertificate(pem: String): CertValidity? = try {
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
            CertValidity(
                issuedAt = certificate.notBefore.time,
                expiresAt = certificate.notAfter.time,
                manufacturer = RkpExtension.manufacturerOf(certificate),
            )
        }
    } catch (_: Throwable) {
        null
    }
}
