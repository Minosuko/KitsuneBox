package com.minosuko.kitsunebox.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr

/** A certificate in the chain, displayed in "root -> leaf" order. */
data class AttestationCert(
    val index: Int,
    val subject: String,
    val notBefore: Long,
    val notAfter: Long,
    val serial: String,
    val valid: Boolean,
    val problems: List<String>,
)

/** Kind of root certificate, corresponding to the reference implementation's RootCertificateStatus. */
enum class RootKind { GOOGLE, GOOGLE_RKP, AOSP, KNOX, OEM, UNKNOWN, FAILED }

enum class BootTone { SAFE, WARN, NEUTRAL }

enum class AttestationVerdict { VALID, UNVERIFIED, INVALID, UNSUPPORTED }

/**
 * Key-attestation result, structured to match the reference implementation:
 * the top is the root-certificate grade (e.g. "Google remote key configuration"), below it the bootloader state, then the certificate chain and details.
 *
 * Verdict criteria: root is a Google hardware root or Google remote-key root + chain signatures valid + challenge matches +
 * not revoked by Google + key generated in TEE / StrongBox -> valid; anything else is invalid with a reason given.
 */
data class AttestationResult(
    val checkedAt: Long,
    val grade: String,
    val gradeSummary: String? = null,
    val rootKind: RootKind? = null,
    val bootTitle: String,
    val bootSummary: String? = null,
    val bootTone: BootTone = BootTone.NEUTRAL,
    val certs: List<AttestationCert> = emptyList(),
    val teeStatus: String? = null,
    val fingerprint: String = "",
    val verifiedBootKey: String? = null,
    val verifiedBootHash: String? = null,
    val verifiedBootState: String? = null,
    val deviceLocked: Boolean? = null,
    val challenge: String? = null,
    /** Revocation-check conclusion, e.g. "check passed (list updated ...)" or "revoked: KEY_COMPROMISE". */
    val revocation: String? = null,
    /** Whether the certificate serial number is a hit in Google's revocation list. */
    val revoked: Boolean = false,
    /** Whether the AuthorizationList tag order in the attestation data was altered (trusted-execution-environment anomaly). */
    val teeTampered: Boolean = false,
    /** Fetch time of the revocation list; null means there is no cache yet. */
    val revocationAt: Long? = null,
    /** Whether the cache is older than 24 hours. */
    val revocationStale: Boolean = true,
    /** Number of entries in the cache. */
    val revocationCount: Int? = null,
    val securityLevel: Int? = null,
    val verdict: AttestationVerdict = AttestationVerdict.INVALID,
    val error: String? = null,
) {
    val valid: Boolean get() = verdict == AttestationVerdict.VALID
}

object AttestationChecker {

    private const val OID_KEY_DESCRIPTION = "1.3.6.1.4.1.11129.2.1.17"
    private const val STATUS_URL = "https://android.googleapis.com/attestation/status"

    // Root public keys identical to the reference implementation (Base64 of SubjectPublicKeyInfo).
    // Google hardware attestation root (RSA)
    private const val GOOGLE_ROOT_KEY =
        "MIICIjANBgkqhkiG9w0BAQEFAAOCAg8AMIICCgKCAgEAr7bHgiuxpwHsK7Qui8xU" +
            "FmOr75gvMsd/dTEDDJdSSxtf6An7xyqpRR90PL2abxM1dEqlXnf2tqw1Ne4Xwl5j" +
            "lRfdnJLmN0pTy/4lj4/7tv0Sk3iiKkypnEUtR6WfMgH0QZfKHM1+di+y9TFRtv6y" +
            "//0rb+T+W8a9nsNL/ggjnar86461qO0rOs2cXjp3kOG1FEJ5MVmFmBGtnrKpa73X" +
            "pXyTqRxB/M0n1n/W9nGqC4FSYa04T6N5RIZGBN2z2MT5IKGbFlbC8UrW0DxW7AYI" +
            "mQQcHtGl/m00QLVWutHQoVJYnFPlXTcHYvASLu+RhhsbDmxMgJJ0mcDpvsC4PjvB" +
            "+TxywElgS70vE0XmLD+OJtvsBslHZvPBKCOdT0MS+tgSOIfga+z1Z1g7+DVagf7q" +
            "uvmag8jfPioyKvxnK/EgsTUVi2ghzq8wm27ud/mIM7AY2qEORR8Go3TVB4HzWQgp" +
            "Zrt3i5MIlCaY504LzSRiigHCzAPlHws+W0rB5N+er5/2pJKnfBSDiCiFAVtCLOZ7" +
            "gLiMm0jhO2B6tUXHI/+MRPjy02i59lINMRRev56GKtcd9qO/0kUJWdZTdA2XoS82" +
            "ixPvZtXQpUpuL12ab+9EaDK8Z4RHJYYfCT3Q5vNAXaiWQ+8PTWm2QgBR/bkwSWc+" +
            "NpUFgNPN9PvQi8WEg5UmAGMCAwEAAQ=="

    // Google remote key configuration root (RKP, EC P-384)
    private const val GOOGLE_RKP_ROOT_KEY =
        "MHYwEAYHKoZIzj0CAQYFK4EEACIDYgAEI9ojcU7fPlsFCjxy6IRqzgeOoK0b+YsV" +
            "9FPQywiyw8EQRTkJ9u3qwfnI4DGoSLlBqClTXJfgfCcZvs60FikNMHnu4fkRzObf" +
            "gDkU2KNXezT9/RQ+XvNslxPHrHCowhGr"

    // AOSP software attestation root (EC / RSA)
    private const val AOSP_ROOT_EC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE7l1ex+HA220Dpn7mthvsTWpdamgu" +
            "D/9/SQ59dx9EIm29sa/6FsvHrcV30lacqrewLVQBXT5DKyqO107sSHVBpA=="
    private const val AOSP_ROOT_RSA_KEY =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQCia63rbi5EYe/VDoLmt5TRdSMf" +
            "d5tjkWP/96r/C3JHTsAsQ+wzfNes7UA+jCigZtX3hwszl94OuE4TQKuvpSe/lWmg" +
            "MdsGUmX4RFlXYfC78hdLt0GAZMAoDo9Sd47b0ke2RekZyOmLw9vCkT/X11DEHTVm" +
            "+Vfkl5YLCazOkjWFmwIDAQAB"

    // Samsung Knox attestation root (SAKv1 / SAKv2 / SAKMv1)
    private const val KNOX_SAKV1_KEY =
        "MIGbMBAGByqGSM49AgEGBSuBBAAjA4GGAAQBs9Qjr//REhkXW7jUqjY9KNwWac4r" +
            "5+kdUGk+TZjRo1YEa47Axwj6AJsbOjo4QsHiYRiWTELvFeiuBsKqyuF0xyAAKvDo" +
            "fBqrEq1/Ckxo2mz7Q4NQes3g4ahSjtgUSh0k85fYwwHjCeLyZ5kEqgHG9OpOH526" +
            "FFAK3slSUgC8RObbxys="
    private const val KNOX_SAKV2_KEY =
        "MIGbMBAGByqGSM49AgEGBSuBBAAjA4GGAAQBhbGuLrpql5I2WJmrE5kEVZOo+dgA" +
            "46mKrVJf/sgzfzs2u7M9c1Y9ZkCEiiYkhTFE9vPbasmUfXybwgZ2EM30A1ABPd12" +
            "4n3JbEDfsB/wnMH1AcgsJyJFPbETZiy42Fhwi+2BCA5bcHe7SrdkRIYSsdBRaKBo" +
            "ZsapxB0gAOs0jSPRX5M="
    private const val KNOX_SAKMV1_KEY =
        "MIGbMBAGByqGSM49AgEGBSuBBAAjA4GGAAQB9XeEN8lg6p5xvMVWG42P2Qi/aRKX" +
            "2rPRNgK92UlO9O/TIFCKHC1AWCLFitPVEow5W+yEgC2wOiYxgepY85TOoH0AuEkL" +
            "oiC6ldbF2uNVU3rYYSytWAJg3GFKd1l9VLDmxox58Hyw2Jmdd5VSObGiTFQ/SgKs" +
            "n2fbQPtpGlNxgEfd6Y8="

    private val googleKey: ByteArray by lazy { decodeKey(GOOGLE_ROOT_KEY) }
    private val googleRkpKey: ByteArray by lazy { decodeKey(GOOGLE_RKP_ROOT_KEY) }
    private val aospEcKey: ByteArray by lazy { decodeKey(AOSP_ROOT_EC_KEY) }
    private val aospRsaKey: ByteArray by lazy { decodeKey(AOSP_ROOT_RSA_KEY) }
    private val knoxKeys: List<ByteArray> by lazy {
        listOf(KNOX_SAKV1_KEY, KNOX_SAKV2_KEY, KNOX_SAKMV1_KEY).map { decodeKey(it) }
    }

    private fun decodeKey(base64: String): ByteArray = Base64.decode(base64, Base64.DEFAULT)

    @Volatile
    private var oemKeys: List<ByteArray>? = null

    /** Called on cold start or when the user manually taps "Re-check"; returns an error result on timeout instead of spinning forever. */
    suspend fun check(context: Context, timeoutMs: Long): AttestationResult {
        val started = System.currentTimeMillis()
        // Keystore's generateKeyPair / getCertificateChain are blocking JNI calls: cancelling the
        // coroutine does not interrupt them, and coroutineScope waits for the cancelled child before
        // returning — a hung Keystore would hang the whole check. Run the work on a daemon executor
        // and bound the wait with Future.get(timeout) instead, so the timeout is always honoured.
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "attestation-check").apply { isDaemon = true }
        }
        return try {
            val future = executor.submit<AttestationResult> {
                // Revocation-list cache first: if a cache exists (even if stale) it is used directly, so detection is not slowed by networking;
                // only when it has never been fetched (first install / cleared data) is it fetched online during detection.
                val snapshot = runBlocking {
                    withContext(Dispatchers.IO) {
                        RevocationStore.load(context) ?: runCatching { RevocationStore.fetch(context) }.getOrNull()
                    }
                }
                runCheck(context, snapshot)
            }
            val result = runCatching {
                future.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            }.getOrElse { cause ->
                future.cancel(true)
                DiagLog.warn(
                    "attest",
                    tr("Check failed after {0}ms: {1}", System.currentTimeMillis() - started, cause.javaClass.simpleName),
                )
                errorResult(
                    tr("Unable to attest"),
                    tr("Key attestation did not return within {0} seconds. The system Keystore may be unresponsive; increase the timeout in Settings and try again.", timeoutMs / 1000),
                )
            }
            result ?: errorResult(
                tr("Unable to attest"),
                tr("Key attestation did not return within {0} seconds. The system Keystore may be unresponsive; increase the timeout in Settings and try again.", timeoutMs / 1000),
            ).also {
                DiagLog.warn("attest", tr("Check timed out after {0}ms", System.currentTimeMillis() - started))
            }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun runCheck(
        context: Context,
        revocationSnapshot: RevocationStore.Snapshot?,
    ): AttestationResult {
        val checkedAt = System.currentTimeMillis()
        val challenge = Date(checkedAt).toString()
        val keyStore = runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        }.getOrElse { t ->
            return errorResult(tr("Unable to attest"), tr("Cannot open AndroidKeyStore: {0}", brief(t)))
        }
        val alias = "kitsunebox_attest_$checkedAt"

        val chain: List<X509Certificate> = try {
            generateChain(context, alias, challenge, preferStrongBox = true)
        } catch (t: AttestationKeyUnavailableException) {
            val reason = brief(t.cause ?: t)
            DiagLog.error("attest", tr("Failed to generate attestation key"), t.cause ?: t)
            return errorResult(
                tr("Unable to attest"),
                tr(
                    "The Keystore refused to sign an attestation certificate: {0}. Ordinary keys can still be created, so the attestation key is missing, revoked, or blocked by the ROM or a keybox module.",
                    reason,
                ),
            )
        } catch (t: Throwable) {
            DiagLog.error("attest", tr("Failed to generate attestation key"), t)
            return errorResult(
                tr("Unable to attest"),
                tr("Cannot generate attestation key: {0}. The device may not support key attestation, or Keystore is temporarily unavailable.", brief(t)),
            )
        } finally {
            runCatching { keyStore.deleteEntry(alias) }
        }

        if (chain.isEmpty()) {
            return errorResult(tr("Unable to attest"), tr("The system returned no certificate chain. The device may not support key attestation."))
        }

        // The system returns "leaf -> root"; the reference implementation reverses it to display "root -> leaf".
        val ordered = chain.reversed()
        val root = ordered.first()
        val leaf = ordered.last()

        val problems = validateChain(ordered)
        val certs = ordered.mapIndexed { index, cert -> cert.toInfo(index, problems[index]) }

        val description = runCatching { parseKeyDescription(leaf) }.getOrNull()
        val rootKind = runCatching { classifyRoot(context, root) }.getOrElse {
            DiagLog.warn("attest", tr("Root certificate status check error: {0}", it.message))
            RootKind.FAILED
        }

        val grade = when {
            ordered.size < 3 -> tr("Incomplete root certificate")
            rootKind == RootKind.GOOGLE -> tr("Google hardware attestation root")
            rootKind == RootKind.GOOGLE_RKP -> tr("Google remote key provisioning")
            rootKind == RootKind.AOSP -> tr("AOSP software attestation root")
            rootKind == RootKind.KNOX -> tr("Samsung Knox attestation root")
            rootKind == RootKind.OEM -> tr("OEM attestation root")
            else -> tr("Unknown root certificate")
        }
        val gradeSummary = when (rootKind) {
            RootKind.GOOGLE -> tr("GMS-compatible devices can use attestation keys signed by Google.")
            RootKind.GOOGLE_RKP -> tr("Remotely provisioned attestation keys offer stronger security and higher availability.")
            RootKind.AOSP -> tr("The attestation key's private key is publicly known, so the certificate chain can be tampered with.")
            RootKind.KNOX -> tr("Knox attestation is signed with Samsung Attestation Keys (SAK).")
            RootKind.OEM -> tr("This device trusts this root certificate, but others may not.")
            RootKind.UNKNOWN -> tr("The root certificate is not a known trusted certificate authority")
            else -> null
        }

        val boot = bootState(description)
        val softwareLevel = description?.securityLevel == 0
        val bootSummary = if (softwareLevel) tr("This device does not support hardware-level key attestation.") else null

        val revocation = if (description == null) null else checkRevocation(revocationSnapshot, leaf.serialNumber)

        // The reference app's "trusted execution environment" only gives "normal / abnormal", decided by whether the tag order in the attestation data was rewritten.
        val teeStatus = when {
            description == null -> tr("Unknown")
            description.tampered -> tr("Abnormal")
            else -> tr("Normal")
        }

        val challengeOk = description?.challenge?.contentEquals(challenge.toByteArray()) == true
        val chainOk = problems.all { it.isEmpty() }
        val knownGoogleRoot = rootKind == RootKind.GOOGLE || rootKind == RootKind.GOOGLE_RKP
        val hardware = description?.securityLevel == 1 || description?.securityLevel == 2

        val verdict: AttestationVerdict
        val error: String?
        when {
            description == null -> {
                verdict = AttestationVerdict.INVALID
                error = tr("The certificate has no KeyDescription attestation extension; the device may only provide software certificates.")
            }
            !chainOk -> {
                verdict = AttestationVerdict.INVALID
                error = tr("Certificate chain validation failed: ") + problems.flatten().distinct().joinToString(tr("; "))
            }
            ordered.size < 3 -> {
                verdict = AttestationVerdict.INVALID
                error = tr("The certificate chain has only {0} certificates and is incomplete; the root certificate cannot be confirmed.", ordered.size)
            }
            !knownGoogleRoot -> {
                verdict = AttestationVerdict.INVALID
                error = tr("The root certificate is not a Google attestation root, so this cannot be confirmed as the device's Google key.")
            }
            !challengeOk -> {
                verdict = AttestationVerdict.INVALID
                error = tr("The attestation challenge does not match the string generated for this check; the certificate may be replayed.")
            }
            revocation?.revoked == true -> {
                verdict = AttestationVerdict.INVALID
                error = tr("The certificate serial number is in Google's revocation list ({0}).", revocation.reason)
            }
            !hardware -> {
                verdict = AttestationVerdict.INVALID
                error = tr("The key is provided by software (SecurityLevel = Software) and is not hardware key attestation.")
            }
            revocation?.known == false -> {
                verdict = AttestationVerdict.UNVERIFIED
                error = tr("Cannot verify revocation status: Google's revocation list has not been fetched yet. Connect to the network and check again.")
            }
            else -> {
                verdict = AttestationVerdict.VALID
                error = null
            }
        }

        DiagLog.info(
            "attest",
            tr("Grade={0} Boot={1} Security level={2} Revoked={3}", grade, boot.title, description?.securityLevel, revocation?.text),
        )

        return AttestationResult(
            checkedAt = checkedAt,
            grade = grade,
            gradeSummary = gradeSummary,
            rootKind = rootKind,
            bootTitle = boot.title,
            bootSummary = bootSummary,
            bootTone = boot.tone,
            certs = certs,
            teeStatus = teeStatus,
            fingerprint = Build.FINGERPRINT.orEmpty(),
            verifiedBootKey = description?.verifiedBootKey?.let { hex(it) },
            verifiedBootHash = description?.verifiedBootHash?.let { hex(it) },
            verifiedBootState = description?.verifiedBootState,
            deviceLocked = description?.deviceLocked,
            challenge = description?.challenge?.toString(Charsets.UTF_8) ?: challenge,
            revocation = revocation?.text,
            revoked = revocation?.revoked == true,
            teeTampered = description?.tampered == true,
            revocationAt = revocation?.fetchedAt,
            revocationStale = revocation?.stale ?: true,
            revocationCount = revocation?.count,
            securityLevel = description?.securityLevel,
            verdict = verdict,
            error = error,
        )
    }

    // ---------------------------------------------------------------- Key generation

    /**
     * Thrown when the Keystore can create ordinary keys but refuses to sign an attestation
     * certificate. That points at the device's attestation (KeyMint/RKP) key or at a keybox module
     * interposing the Keystore, not at a broken Keystore.
     */
    private class AttestationKeyUnavailableException(cause: Throwable?) :
        Exception("Keystore refused the attestation certificate", cause)

    /**
     * Matches the reference implementation: EC P-256, SIGN, SHA-256, challenge uses the current time string.
     * Device-property attestation and StrongBox are both "use-if-available" capabilities: some devices (e.g. emulators) directly report
     * CANNOT_ATTEST_IDS, so it retries degrading level by level to avoid failing the whole check.
     *
     * Every attempt gets a fresh alias and a fresh AndroidKeyStore handle. On some ROMs a rejected
     * StrongBox request leaves the reused handle answering "Failed to generate key pair" for the
     * following TEE requests as well, so the check failed even though the TEE could attest fine.
     */
    private fun generateChain(
        context: Context,
        baseAlias: String,
        challenge: String,
        preferStrongBox: Boolean,
    ): List<X509Certificate> {
        val pm = context.packageManager
        val hasStrongBox = pm.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        val canAttestIds = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching {
                pm.hasSystemFeature("android.software.device_id_attestation")
            }.getOrDefault(false)

        fun build(alias: String, strongBox: Boolean, includeProps: Boolean, attested: Boolean) =
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN,
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .apply {
                    if (attested) setAttestationChallenge(challenge.toByteArray())
                    if (strongBox) {
                        setIsStrongBoxBacked(true)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && includeProps) {
                        runCatching { setDevicePropertiesAttestationIncluded(true) }
                    }
                }
                .build()

        fun generate(
            alias: String,
            strongBox: Boolean,
            includeProps: Boolean,
            attested: Boolean,
        ): List<X509Certificate> {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            runCatching { store.deleteEntry(alias) }
            try {
                val generator = KeyPairGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_EC,
                    "AndroidKeyStore",
                )
                generator.initialize(build(alias, strongBox, includeProps, attested))
                generator.generateKeyPair()
                return (store.getCertificateChain(alias) ?: emptyArray())
                    .filterIsInstance<X509Certificate>()
            } finally {
                runCatching { store.deleteEntry(alias) }
            }
        }

        val attempts = buildList {
            if (preferStrongBox && hasStrongBox) {
                if (canAttestIds) add(true to true)
                add(true to false)
            }
            if (canAttestIds) add(false to true)
            add(false to false)
        }

        var lastError: Throwable? = null
        attempts.forEachIndexed { index, (strongBox, includeProps) ->
            val alias = "${baseAlias}_$index"
            val chain = runCatching { generate(alias, strongBox, includeProps, attested = true) }
                .onFailure {
                    lastError = it
                    DiagLog.warn(
                        "attest",
                        tr("Generation failed. StrongBox={0}, device properties={1}: {2}", strongBox, includeProps, brief(it)),
                    )
                }
                .getOrNull()
            if (!chain.isNullOrEmpty()) return chain
        }

        // Every attested attempt was rejected. Create one plain key to separate "this device
        // cannot attest" from "the Keystore is broken": if the plain key works, only the
        // attestation certificate is being refused (missing/revoked KeyMint key, exhausted RKP
        // pool, or an installed keybox that cannot sign attestations). The plain key is deleted
        // again inside generate(), so nothing leaks.
        val plainKeyWorks = runCatching {
            generate("${baseAlias}_probe", strongBox = false, includeProps = false, attested = false)
                .isNotEmpty()
        }.getOrDefault(false)
        if (plainKeyWorks) throw AttestationKeyUnavailableException(lastError)

        lastError?.let { throw it }
        return emptyList()
    }

    // ---------------------------------------------------------------- Chain validation

    /** Validates in "root -> leaf" order: signature, validity, CA constraints; returns an error list with one entry per certificate. */
    private fun validateChain(ordered: List<X509Certificate>): List<MutableList<String>> {
        val problems = ordered.map { mutableListOf<String>() }

        // The root is self-signed; the others are signed by the previous one (the one closer to the root).
        ordered.forEachIndexed { index, cert ->
            val issuer = if (index == 0) cert else ordered[index - 1]
            val ok = runCatching {
                cert.verify(issuer.publicKey)
                true
            }.getOrDefault(false)
            if (!ok) {
                problems[index] += if (index == 0) tr("Invalid root certificate") else tr("Signature verification failed")
            }
        }

        ordered.forEachIndexed { index, cert ->
            val validity = runCatching {
                cert.checkValidity()
                null
            }.getOrElse { t ->
                if (t is java.security.cert.CertificateExpiredException) tr("Certificate expired") else tr("Certificate not yet valid")
            }
            if (validity != null) problems[index] += validity

            val isCa = cert.basicConstraints >= 0
            if (index == ordered.lastIndex) {
                if (isCa) problems[index] += tr("End-entity certificate should not have CA constraints")
            } else {
                if (!isCa) problems[index] += tr("Intermediate certificate should have CA constraints")
            }
        }
        return problems
    }

    private fun X509Certificate.toInfo(index: Int, problems: List<String>): AttestationCert =
        AttestationCert(
            index = index,
            subject = subjectX500Principal.name,
            notBefore = notBefore.time,
            notAfter = notAfter.time,
            serial = serialNumber.toString(16),
            valid = problems.isEmpty(),
            problems = problems.toList(),
        )

    // ---------------------------------------------------------------- Root-certificate identification

    private fun classifyRoot(context: Context, root: X509Certificate): RootKind {
        val key = root.publicKey.encoded
        return when {
            key.contentEquals(googleKey) -> RootKind.GOOGLE
            key.contentEquals(googleRkpKey) -> RootKind.GOOGLE_RKP
            key.contentEquals(aospEcKey) || key.contentEquals(aospRsaKey) -> RootKind.AOSP
            knoxKeys.any { it.contentEquals(key) } -> RootKind.KNOX
            isOemKey(context, key) -> RootKind.OEM
            else -> RootKind.UNKNOWN
        }
    }

    /**
     * The OEM root comes from the framework resource `android:array/vendor_required_attestation_certificates`,
     * the same data the reference implementation reads; Google roots are removed before comparing.
     */
    @SuppressLint("DiscouragedApi") // framework resource, only reachable by name
    private fun isOemKey(context: Context, key: ByteArray): Boolean {
        val keys = oemKeys ?: synchronized(this) {
            oemKeys ?: runCatching {
                val id = context.resources.getIdentifier(
                    "vendor_required_attestation_certificates",
                    "array",
                    "android",
                )
                if (id == 0) {
                    emptyList()
                } else {
                    val factory = CertificateFactory.getInstance("X.509")
                    context.resources.getStringArray(id).mapNotNull { text ->
                        runCatching {
                            val normalized = text.replace(Regex("\\s+"), "\n")
                                .replace("-BEGIN\nCERTIFICATE-", "-BEGIN CERTIFICATE-")
                                .replace("-END\nCERTIFICATE-", "-END CERTIFICATE-")
                            (factory.generateCertificate(
                                ByteArrayInputStream(normalized.toByteArray()),
                            ) as X509Certificate).publicKey.encoded
                        }.getOrNull()
                    }.filterNot { it.contentEquals(googleKey) }
                }
            }.getOrElse {
                DiagLog.warn("attest", tr("Failed to get OEM public key: {0}", it.message))
                emptyList()
            }.also { oemKeys = it }
        }
        return keys.any { it.contentEquals(key) }
    }

    // ---------------------------------------------------------------- Revocation check

    private data class Revocation(
        val revoked: Boolean,
        val reason: String,
        val known: Boolean,
        val stale: Boolean,
        val fetchedAt: Long?,
        val count: Int?,
        val text: String,
    )

    /**
     * Local-only query: the list comes from [RevocationStore]'s cache; a hit means revoked.
     * With no cache it reports "not checked" rather than pretending it passed.
     */
    private fun checkRevocation(
        snapshot: RevocationStore.Snapshot?,
        serial: BigInteger,
    ): Revocation {
        if (snapshot == null) {
            return Revocation(
                revoked = false,
                reason = "",
                known = false,
                stale = true,
                fetchedAt = null,
                count = null,
                text = tr("Not verified: Google's revocation list has not been fetched; a network connection is required"),
            )
        }
        val reason = snapshot.reasonFor(serial)
        val stale = snapshot.isStale()
        val days = snapshot.ageDays()
        return when {
            reason != null -> Revocation(
                revoked = true,
                reason = reason.ifBlank { "REVOKED" },
                known = true,
                stale = stale,
                fetchedAt = snapshot.fetchedAt,
                count = snapshot.count,
                text = tr("Revoked: {0} (list updated {1})", reason.ifBlank { "REVOKED" }, formatTime(snapshot.fetchedAt)),
            )
            stale -> Revocation(
                revoked = false,
                reason = "",
                known = true,
                stale = true,
                fetchedAt = snapshot.fetchedAt,
                count = snapshot.count,
                text = tr("No revocation entry found, but the list is stale (updated {0} days ago). Fetching the latest list is recommended", days),
            )
            else -> Revocation(
                revoked = false,
                reason = "",
                known = true,
                stale = false,
                fetchedAt = snapshot.fetchedAt,
                count = snapshot.count,
                text = tr("Verification passed (list updated {0}, {1} entries)", formatTime(snapshot.fetchedAt), snapshot.count),
            )
        }
    }

    // ---------------------------------------------------------------- KeyDescription

    private class KeyDescription(
        val securityLevel: Int,
        val challenge: ByteArray,
        val verifiedBootState: String?,
        val deviceLocked: Boolean?,
        val verifiedBootKey: ByteArray?,
        val verifiedBootHash: ByteArray?,
        /** The AuthorizationList tag order was altered; the reference implementation uses this to detect tampered attestation data. */
        val tampered: Boolean,
    )

    private data class Boot(val title: String, val tone: BootTone)

    private fun bootState(description: KeyDescription?): Boot {
        val locked = description?.deviceLocked
        val state = description?.verifiedBootState
        return when {
            locked == null -> Boot(tr("Bootloader state unknown"), BootTone.NEUTRAL)
            !locked -> Boot(tr("Bootloader unlocked"), BootTone.WARN)
            state != "Verified" -> Boot(tr("Trust root set by the end user"), BootTone.NEUTRAL)
            else -> Boot(tr("Bootloader locked"), BootTone.SAFE)
        }
    }

    private class Der(
        val tagClass: Int,
        val constructed: Boolean,
        val tag: Int,
        val value: ByteArray,
    ) {
        fun children(): List<Der> {
            if (!constructed) return emptyList()
            val list = mutableListOf<Der>()
            var pos = 0
            while (pos < value.size) {
                val (child, next) = readDer(value, pos, value.size)
                list += child
                pos = next
            }
            return list
        }
    }

    private fun readDer(bytes: ByteArray, offset: Int, limit: Int): Pair<Der, Int> {
        var pos = offset
        require(pos < limit) { tr("DER out of bounds") }
        val first = bytes[pos].toInt() and 0xFF
        pos++
        val tagClass = first ushr 6
        val constructed = (first and 0x20) != 0
        var tag = first and 0x1F
        if (tag == 0x1F) {
            tag = 0
            while (true) {
                require(pos < limit) { tr("DER tag out of bounds") }
                val b = bytes[pos].toInt() and 0xFF
                pos++
                tag = (tag shl 7) or (b and 0x7F)
                if (b and 0x80 == 0) break
            }
        }
        require(pos < limit) { tr("DER length out of bounds") }
        var length = bytes[pos].toInt() and 0xFF
        pos++
        if (length and 0x80 != 0) {
            val count = length and 0x7F
            length = 0
            repeat(count) {
                require(pos < limit) { tr("DER long-form length out of bounds") }
                length = (length shl 8) or (bytes[pos].toInt() and 0xFF)
                pos++
            }
        }
        val end = pos + length
        require(end <= limit) { tr("DER content out of bounds") }
        return Der(tagClass, constructed, tag, bytes.copyOfRange(pos, end)) to end
    }

    private fun parseKeyDescription(cert: X509Certificate): KeyDescription? {
        val extension = cert.getExtensionValue(OID_KEY_DESCRIPTION) ?: return null
        var (node, _) = readDer(extension, 0, extension.size)
        // getExtensionValue returns an OCTET STRING wrapping the extension value; some implementations wrap it once more.
        repeat(2) {
            if (node.tag == 4) {
                val (inner, _) = readDer(node.value, 0, node.value.size)
                node = inner
            }
        }
        if (node.tag != 16) return null
        val fields = node.children()
        if (fields.size < 6) return null

        val securityLevel = fields[1].value.lastOrNull()?.toInt() ?: 0
        val challenge = fields[4].value

        val software = fields.getOrNull(6)?.children().orEmpty()
        val tee = fields.getOrNull(7)?.children().orEmpty()
        val auth = tee + software

        // The AuthorizationList fields are all [n] EXPLICIT: the outer tag's content is a whole inner TLV block,
        // which must be unwrapped one more level, otherwise the INTEGER / SEQUENCE tag and length would be mistaken for values.
        fun item(tag: Int): Der? = auth.firstOrNull { it.tag == tag }?.let { outer ->
            if (outer.value.isEmpty()) null
            else runCatching { readDer(outer.value, 0, outer.value.size).first }.getOrNull()
        }

        val rootOfTrust = item(704)?.children().orEmpty()
        val verifiedBootKey = rootOfTrust.getOrNull(0)?.value
        val deviceLocked = rootOfTrust.getOrNull(1)?.value?.firstOrNull()?.let { it.toInt() != 0 }
        val bootState = rootOfTrust.getOrNull(2)?.value?.lastOrNull()?.toInt()
        val verifiedBootHash = rootOfTrust.getOrNull(3)?.value

        return KeyDescription(
            securityLevel = securityLevel,
            challenge = challenge,
            tampered = isTagOrderMisordered(tee) || isTagOrderMisordered(software),
            verifiedBootState = when (bootState) {
                0 -> "Verified"
                1 -> "SelfSigned"
                2 -> "Unverified"
                3 -> "Failed"
                else -> null
            },
            deviceLocked = deviceLocked,
            verifiedBootKey = verifiedBootKey,
            verifiedBootHash = verifiedBootHash,
        )
    }

    /** AuthorizationList fields should be ordered by ascending tag; a reordering indicates the certificate may have been rewritten. */
    private fun isTagOrderMisordered(fields: List<Der>): Boolean {
        val tags = fields.map { it.tag }
        return tags.zipWithNext().any { (a, b) -> a > b }
    }

    // ---------------------------------------------------------------- Utilities

    private fun errorResult(grade: String, message: String) = AttestationResult(
        checkedAt = System.currentTimeMillis(),
        grade = grade,
        gradeSummary = message,
        bootTitle = tr("Bootloader state unknown"),
        bootTone = BootTone.NEUTRAL,
        fingerprint = Build.FINGERPRINT.orEmpty(),
        verdict = AttestationVerdict.UNSUPPORTED,
        error = message,
    )

    /**
     * Short description of an exception including its cause chain. The Keystore hides the actual
     * KeyMint error (e.g. -49 or "attestation keys unavailable") in the cause, so reporting only
     * the top-level "ProviderException: Failed to generate key pair" told the user nothing.
     */
    private fun brief(t: Throwable): String {
        val parts = mutableListOf<String>()
        var cause: Throwable? = t
        var depth = 0
        while (cause != null && depth < 4) {
            val name = cause.javaClass.simpleName
            val message = cause.message?.trim()?.takeIf { it.isNotEmpty() }
            parts += if (message == null) name else "$name: $message"
            cause = cause.cause
            depth++
        }
        val text = parts.distinct().joinToString(" <- ")
        return if (text.length <= 320) text else text.take(317) + "..."
    }

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    private val DATE = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun formatTime(millis: Long): String = synchronized(DATE) { DATE.format(Date(millis)) }
}
