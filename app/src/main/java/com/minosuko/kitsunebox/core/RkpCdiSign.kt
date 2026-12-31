package com.minosuko.kitsunebox.core

import android.content.Context
import com.minosuko.kitsunebox.i18n.tr
import java.time.Instant
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class RkpCdiResult(
    val success: Boolean,
    val keyboxXml: String? = null,
    val error: String? = null,
    val errorCode: String? = null,
    val install: RkpInstallResult? = null,
    val completedAt: Long = System.currentTimeMillis(),
    val log: String = "",
)

data class RkpCdiUi(
    val seedSaved: Boolean = false,
    val running: Boolean = false,
    val result: RkpCdiResult? = null,
    val log: String = "",
    val installProgress: RkpInstallUi = RkpInstallUi(),
)

/**
 * CDI_Leaf seed signer backed by the bundled Duck ToolBox `rkp` profile workflow.
 *
 * The saved seed is written to a throwaway Duck profile through stdin, used for one `rkp keybox`
 * issuance, and the runtime directory (profile, secrets and generated keybox) is removed in a
 * `finally` block. The seed and keybox XML never enter the run log or diagnostics.
 */
object RkpCdiSign {

    private const val KEYBOX_RELATIVE = "var/outputs/keybox.xml"
    private const val KEYBOX_XML = "${RkpSelfSign.VAR_DIR}/outputs/keybox.xml"
    private const val RUN_TIMEOUT_MS = 180_000L
    private const val WAIT_LOG_INTERVAL_MS = 5_000L
    private const val PROFILE_HEADER = "KitsuneBox CDI_Leaf signer"

    private val rcRegex = Regex("__KITSUNEBOX_RKP_RC__=(-?\\d+)")

    /**
     * Accepts a 32-byte CDI_Leaf seed as 64 hex characters (optional `0x` prefix and whitespace)
     * or standard/URL-safe base64 with optional padding. Returns lowercase hex or null.
     */
    fun normalizeSeed(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val hex = trimmed.removePrefix("0x").removePrefix("0X").filterNot { it.isWhitespace() }
        if (hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return hex.lowercase(Locale.US)
        }
        val compact = trimmed.filterNot { it.isWhitespace() }.trimEnd('=')
        if (compact.isEmpty()) return null
        val padded = compact + "=".repeat((4 - compact.length % 4) % 4)
        val bytes = runCatching { Base64.getDecoder().decode(padded) }
            .recoverCatching { Base64.getUrlDecoder().decode(padded) }
            .getOrNull()
            ?: return null
        if (bytes.size != 32) return null
        return bytes.joinToString("") { "%02x".format(Locale.US, it) }
    }

    suspend fun sign(
        context: Context,
        seedInput: String,
        autoOverwrite: Boolean = false,
        installTarget: String? = null,
        onLog: (String) -> Unit = {},
    ): RkpCdiResult {
        val started = System.currentTimeMillis()
        val log = RkpLog(onLog)
        val seedHex = normalizeSeed(seedInput)
        if (seedHex == null) {
            val result = failure(
                tr("Invalid CDI_Leaf seed: enter 32 bytes as 64 hex characters or base64"),
                "invalid_seed",
                started,
            )
            log.add("KitsuneBox · CDI_Leaf signer")
            log.add("result: FAILED (invalid seed)")
            return result.copy(log = log.text())
        }
        log.add(PROFILE_HEADER)
        log.add("time: ${Instant.ofEpochMilli(started)}")
        log.add("key source: saved CDI_Leaf seed")
        log.status("running")
        lateinit var result: RkpCdiResult
        try {
            log.add("prepare runtime...")
            val prepareFailure = RkpSelfSign.prepareRuntime(context)
            if (prepareFailure != null) {
                result = failure(prepareFailure, "prepare_failed", started)
            } else {
                log.add("runtime ready")
                RkpSelfSign.cleanupRuntime()
                result = invoke(seedHex, started, log)
            }
        } catch (cancelled: CancellationException) {
            log.add("cancelled")
            throw cancelled
        } catch (t: Throwable) {
            log.add("unexpected error: ${t.javaClass.simpleName}")
            result = failure(
                tr("CDI_Leaf signing error: {0}", t.javaClass.simpleName),
                "unexpected_error",
                started,
            )
        } finally {
            log.add("cleanup...")
            withContext(NonCancellable) { RkpSelfSign.cleanupRuntime() }
        }

        var finalResult = result
        if (autoOverwrite && finalResult.success) {
            log.add("auto overwrite...")
            finalResult = applyAutoOverwrite(finalResult, installTarget)
        }
        log.status("finished")
        resultLogLines(finalResult).forEach(log::add)
        log.add("done")
        return finalResult.copy(log = log.text())
    }

    private suspend fun invoke(seedHex: String, started: Long, log: RkpLog): RkpCdiResult {
        log.add("detect device profile...")
        val detect = Shell.su(
            """
                rm -rf '${RkpSelfSign.VAR_DIR}' '${RkpSelfSign.RESULT_JSON}' '${RkpSelfSign.RESULT_ERR}'
                DUCK_TOOLBOX_ROOT='${RkpSelfSign.ROOT_DIR}' DUCK_TOOLBOX_DATA_ROOT='${RkpSelfSign.DATA_DIR}' '${RkpSelfSign.DUCK_BIN}' rkp profile detect >'${RkpSelfSign.RESULT_JSON}' 2>'${RkpSelfSign.RESULT_ERR}'
                printf '__KITSUNEBOX_RKP_RC__=%s\n' "${'$'}?"
                exit 0
            """.trimIndent(),
            30_000,
            sensitive = true,
        )
        if (detect.timedOut) {
            return failure(tr("CDI_Leaf signing timed out; check the network connection and try again."), "timeout", started)
        }
        if (detect.truncated || !detect.ok) {
            return failure(
                tr("Failed to run the Duck RKP component: {0}", RkpSelfSign.shellIssue(detect)),
                "invoke_failed",
                started,
            )
        }
        val detectRaw = readResultJson()
        val detectRoot = runCatching { JSONObject(detectRaw) }.getOrNull()
        if (detectRoot?.optBoolean("ok") == true) {
            val profile = detectRoot.optJSONObject("data")?.optJSONObject("profile")
                ?: return failure(
                    tr("Duck RKP component returned no valid result (exit code 0): {0}", tr("No error output")),
                    "invalid_output",
                    started,
                )
            log.add("profile detected")
            val profileJson = buildProfileJson(profile, seedHex)
            val saveScript = """
                DUCK_TOOLBOX_ROOT='${RkpSelfSign.ROOT_DIR}' DUCK_TOOLBOX_DATA_ROOT='${RkpSelfSign.DATA_DIR}' '${RkpSelfSign.DUCK_BIN}' rkp profile save --stdin-json >/dev/null 2>'${RkpSelfSign.RESULT_ERR}'
                printf '__KITSUNEBOX_RKP_RC__=%s\n' "${'$'}?"
                exit 0
            """.trimIndent()
            log.add("save device profile with seed...")
            val save = Shell.suStdin(
                saveScript,
                profileJson.toString().toByteArray(Charsets.UTF_8),
                30_000,
                sensitive = true,
            )
            val saveRc = rcRegex.find(save.out)?.groupValues?.get(1)?.toIntOrNull()
            if (save.timedOut || save.truncated || !save.ok || saveRc == null) {
                return failure(
                    tr("Failed to run the Duck RKP component: {0}", RkpSelfSign.shellIssue(save)),
                    "profile_save_failed",
                    started,
                )
            }
            if (saveRc != 0) {
                val detail = readStderr().ifBlank { tr("No error output") }
                return failure(
                    tr("Duck RKP component could not save the signing profile: {0}", detail),
                    "profile_save_failed",
                    started,
                )
            }
        } else {
            val error = detectRoot?.optJSONObject("error")
            if (error != null) {
                return failure(
                    error.optNullableString("message") ?: tr("Unknown error"),
                    error.optNullableString("code"),
                    started,
                )
            }
            val detail = readStderr().ifBlank { tr("No error output") }
            val rc = rcRegex.find(detect.out)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            return failure(
                tr("Duck RKP component returned no valid result (exit code {0}): {1}", rc, detail),
                "invalid_output",
                started,
            )
        }
        return invokeKeybox(started, log)
    }

    private suspend fun invokeKeybox(started: Long, log: RkpLog): RkpCdiResult = coroutineScope {
        val script = """
            DUCK_TOOLBOX_ROOT='${RkpSelfSign.ROOT_DIR}' DUCK_TOOLBOX_DATA_ROOT='${RkpSelfSign.DATA_DIR}' '${RkpSelfSign.DUCK_BIN}' rkp keybox --output '$KEYBOX_RELATIVE' >'${RkpSelfSign.RESULT_JSON}' 2>'${RkpSelfSign.RESULT_ERR}'
            printf '__KITSUNEBOX_RKP_RC__=%s\n' "${'$'}?"
            exit 0
        """.trimIndent()
        log.add("invoke duckd (seed keybox, timeout=${RUN_TIMEOUT_MS / 1000}s)...")
        val waiter = launch {
            var waited = 0L
            while (isActive) {
                delay(WAIT_LOG_INTERVAL_MS)
                waited += WAIT_LOG_INTERVAL_MS
                log.add("waiting for RKP provisioning... ${waited / 1000}s")
            }
        }
        val exec = try {
            Shell.su(script, RUN_TIMEOUT_MS, sensitive = true)
        } finally {
            waiter.cancel()
        }
        log.add("duckd finished (exit=${exec.code}${if (exec.timedOut) ", timed out" else ""})")
        if (exec.timedOut) {
            return@coroutineScope failure(
                tr("CDI_Leaf signing timed out; check the network connection and try again."),
                "timeout",
                started,
            )
        }
        if (exec.truncated || !exec.ok) {
            return@coroutineScope failure(
                tr("Failed to run the Duck RKP component: {0}", RkpSelfSign.shellIssue(exec)),
                "invoke_failed",
                started,
            )
        }
        val rc = rcRegex.find(exec.out)?.groupValues?.get(1)?.toIntOrNull()
            ?: return@coroutineScope failure(
                tr("Could not read the self-signing process exit status."),
                "invoke_failed",
                started,
            )
        log.add("reading result...")
        val raw = readResultJson()
        val root = runCatching { JSONObject(raw) }.getOrNull()
        if (root == null || !root.has("ok")) {
            val detail = readStderr().ifBlank { tr("No error output") }
            return@coroutineScope failure(
                tr("Duck RKP component returned no valid result (exit code {0}): {1}", rc, detail),
                "invalid_output",
                started,
            )
        }
        if (!root.optBoolean("ok", false)) {
            val error = root.optJSONObject("error")
            return@coroutineScope failure(
                error?.optNullableString("message") ?: tr("Unknown error"),
                error?.optNullableString("code"),
                started,
            )
        }
        val data = root.optJSONObject("data")
        val verified = data?.optBoolean("server_accepted") == true &&
            data.optBoolean("certificates_verified") == true &&
            data.optBoolean("keybox_exported") == true
        if (!verified) {
            return@coroutineScope failure(
                tr("Duck RKP component did not verify the exported keybox."),
                "keybox_not_verified",
                started,
            )
        }
        log.add("reading exported keybox...")
        val xmlResult = Shell.su("cat '$KEYBOX_XML'", 15_000, sensitive = true)
        if (!xmlResult.ok || xmlResult.timedOut || xmlResult.truncated || xmlResult.out.isBlank()) {
            return@coroutineScope failure(
                tr("Duck RKP component returned an empty keybox."),
                "empty_keybox",
                started,
            )
        }
        val xml = xmlResult.out
        val meta = KeyboxParser.parse(xml.toByteArray(Charsets.UTF_8))
        if (!meta.valid) {
            return@coroutineScope failure(
                tr("Invalid keybox file: {0}", meta.error ?: ""),
                "invalid_keybox",
                started,
            )
        }
        RkpCdiResult(
            success = true,
            keyboxXml = xml,
            completedAt = started,
        )
    }

    /** Converts the detected public profile into a seed profile; used before writing to stdin. */
    internal fun buildProfileJson(detected: JSONObject, seedHex: String): JSONObject {
        val profile = JSONObject(detected.toString())
        profile.put(
            "key_source",
            JSONObject()
                .put("kind", "seed")
                .put("seed_hex", seedHex),
        )
        profile.put("output_path", KEYBOX_RELATIVE)
        profile.put("num_keys", 1)
        return profile
    }

    private suspend fun readResultJson(): String {
        val json = Shell.su("cat '${RkpSelfSign.RESULT_JSON}'", 15_000, sensitive = true)
        if (!json.ok || json.timedOut || json.truncated) return ""
        return json.out.trim()
    }

    private suspend fun readStderr(): String {
        val err = Shell.su("cat '${RkpSelfSign.RESULT_ERR}'", 10_000, sensitive = true)
        if (!err.ok || err.timedOut || err.truncated) return ""
        return err.out.trim().takeLast(1_500)
    }

    private suspend fun applyAutoOverwrite(result: RkpCdiResult, target: String?): RkpCdiResult {
        val xml = result.keyboxXml.orEmpty()
        if (xml.isBlank()) {
            return result.copy(
                install = RkpInstallResult(
                    success = false,
                    title = tr("Cannot auto-overwrite"),
                    detail = tr("The keybox is empty; the device file was not modified."),
                ),
            )
        }
        if (target.isNullOrBlank()) {
            return result.copy(
                install = RkpInstallResult(
                    success = false,
                    title = tr("Cannot auto-overwrite"),
                    detail = tr("The keybox path is not determined yet; re-check the Root environment first."),
                ),
            )
        }
        val installed = KeyboxInstaller.install(target, xml.toByteArray(Charsets.UTF_8)) { }
        DiagLog.info(
            "cdi-signer",
            "auto overwrite ${if (installed.success) "ok" else "failed"} target=${installed.target}" +
                " backup=${installed.backupPath ?: "-"}",
        )
        return result.copy(
            install = RkpInstallResult(
                success = installed.success,
                title = installed.title,
                detail = installed.detail,
                target = installed.target,
                backupPath = installed.backupPath,
            ),
        )
    }

    /** Log only uses metadata; seed and keyboxXml never enter the log. */
    internal fun resultLogLines(result: RkpCdiResult): List<String> = buildList {
        if (result.success) {
            add("result: OK")
            add("key source: CDI_Leaf seed")
        } else {
            add("result: FAILED")
            if (!result.errorCode.isNullOrBlank()) add("error code: ${result.errorCode}")
            if (!result.error.isNullOrBlank()) add("error: ${result.error}")
        }
        result.install?.let { install ->
            add("auto overwrite: ${if (install.success) "OK" else "FAILED"}")
            if (!install.target.isNullOrBlank()) add("target: ${install.target}")
            add("install title: ${install.title}")
            add("install detail: ${install.detail}")
            if (!install.backupPath.isNullOrBlank()) add("backup: ${install.backupPath}")
        }
        if (result.success) add("keybox and private key data omitted")
    }

    private fun failure(message: String, code: String?, started: Long): RkpCdiResult =
        RkpCdiResult(
            success = false,
            error = message,
            errorCode = code,
            completedAt = started,
        )

    private fun JSONObject.optNullableString(name: String): String? {
        if (!has(name) || isNull(name)) return null
        return optString(name).takeIf { it.isNotBlank() }
    }
}
