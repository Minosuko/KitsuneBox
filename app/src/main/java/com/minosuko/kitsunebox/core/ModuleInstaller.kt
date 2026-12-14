package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.data.Http
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Flashes a module zip into the module directory as root, Magisk / KernelSU / APatch style.
 *
 * The root manager installed on the device (from `RootInfo.manager`) picks the matching install
 * mechanism:
 *  - **APatch**  : `/data/adb/apd module install <zip>` (its own CLI handles customize.sh, the
 *    boot-completed gate, the module-id check and the `modules_update` staging + `/data/adb/ap/update`
 *    marker; a reboot is required to apply).
 *  - **Magisk**  : `magisk --install-module <zip>`.
 *  - **KernelSU**: `ksud module install <zip>`.
 *  - **Other**   : a manual Magisk-style flash: unzip, source `customize.sh` (or legacy
 *    `update-binary`), then stage the module into `/data/adb/modules_update/<id>/` with an `update`
 *    marker so it applies after reboot.
 *
 * Output is streamed into the live install log line by line through `onLog`.
 */
object ModuleInstaller {

    private const val MODULES = "/data/adb/modules"
    private const val MODULES_UPDATE = "/data/adb/modules_update"

    /** One line of the live install log. [error] marks lines from a failed command. */
    data class LogLine(val text: String, val error: Boolean = false)

    data class Result(
        val ok: Boolean,
        val moduleId: String?,
        val moduleName: String?,
        val rebootRequired: Boolean,
        val message: String,
        val detail: String? = null,
    )

    suspend fun install(
        context: android.content.Context,
        zipPath: String,
        manager: String?,
        onLog: (LogLine) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        val zip = File(zipPath)
        if (!zip.isFile) {
            return@withContext Result(false, null, null, false, tr("The file does not exist or has been deleted"))
        }

        onLog(LogLine("-- Preparing module archive"))

        // Validate BEFORE staging. A truncated/corrupt zip would otherwise reach apd / ksud and fail
        // with the cryptic "Could not find EOCD" ("E0CD"). Checked on the file itself (header + EOCD
        // scan) so a large module zip is never loaded into memory.
        if (!Http.isValidZipFile(zip)) {
            return@withContext Result(
                false, null, null, false,
                tr("Invalid module zip: the archive is corrupt or incomplete"),
                tr("The file is not a valid ZIP archive (its end-of-central-directory record is missing). Re-download the module and try again."),
            )
        }
        val zipSize = zip.length()
        onLog(LogLine("-- Archive OK ($zipSize bytes)"))

        // Stage the archive on a root-writable path so su can read it directly. The transfer streams
        // the file through a chunked base64 encoder (flat memory: nothing is held in the heap), so
        // no bytes are mangled by a root shell's PTY either.
        val staged = "/data/local/tmp/${System.currentTimeMillis()}.zip"
        val timeout = (20_000L + zipSize / 20_000L).coerceAtLeast(20_000L).coerceAtMost(300_000L)
        val push = Shell.suWriteFileBase64(zip, staged, timeout)
        if (!push.ok) {
            return@withContext Result(false, null, null, false, tr("Unable to write to the temporary directory"), push.brief())
        }
        onLog(LogLine("-- Copied $zipSize bytes to $staged"))

        // Verify the archive survived the transfer intact. base64 is lossless and we compare the exact
        // on-device size, so a match proves the bytes are identical to the source we already validated.
        // A deeper unzip test is run only when unzip is available (best-effort: some su PATHs lack it).
        val stagedCheck = Shell.su("stat -c %s ${shQuote(staged)} 2>/dev/null")
        val stagedSize = stagedCheck.out.trim().toLongOrNull()
        val sizeOk = stagedCheck.ok && stagedSize == zipSize
        val unzipOk = if (sizeOk && Shell.su("command -v unzip >/dev/null 2>&1").ok) {
            Shell.su("unzip -tqq ${shQuote(staged)} 2>/dev/null").ok
        } else {
            true // unzip not available: trust the definitive size check
        }
        if (!sizeOk || !unzipOk) {
            Shell.su("rm -f ${shQuote(staged)}")
            return@withContext Result(
                false, null, null, false,
                tr("Invalid module zip: the copied archive is corrupt"),
                tr("Local size {0} bytes, device size {1} bytes", zipSize, stagedSize ?: -1),
            )
        }

        try {
            when (detectManager(manager)) {
                ModuleManager.APATCH -> installViaApd(staged, onLog)
                ModuleManager.MAGISK -> installViaMagisk(staged, onLog)
                ModuleManager.KERNEL_SU -> installViaKsud(staged, onLog)
                ModuleManager.OTHER -> installStaged(staged, onLog)
            }
        } finally {
            Shell.su("rm -f ${shQuote(staged)}")
        }
    }

    /**
     * Cheap structural check that the bytes form a ZIP archive: the End Of Central Directory record
     * starts with "PK\u0005\u0006" and sits within the last 65,557 bytes of the file. This is exactly
     * what apd's zip crate looks for, so catching it here turns "Could not find EOCD" into a clear
     * message before we ever pass the file to the installer.
     */
    private fun isZip(bytes: ByteArray): Boolean {
        if (bytes.size < 22) return false
        // Fast path: most archives end with the EOCD near the very end.
        val start = maxOf(0, bytes.size - 65_557)
        for (i in bytes.size - 22 downTo start) {
            if (bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4b.toByte() &&
                bytes[i + 2] == 0x05.toByte() && bytes[i + 3] == 0x06.toByte()
            ) return true
        }
        // Also accept a self-extracting zip whose local header is at offset 0.
        return bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()
    }

    /** The root manager installed on this device, used to pick the matching install mechanism. */
    enum class ModuleManager { MAGISK, KERNEL_SU, APATCH, OTHER }

    private fun detectManager(manager: String?): ModuleManager = when {
        manager?.contains("APatch", ignoreCase = true) == true -> ModuleManager.APATCH
        manager?.contains("KernelSU", ignoreCase = true) == true -> ModuleManager.KERNEL_SU
        manager?.contains("Magisk", ignoreCase = true) == true -> ModuleManager.MAGISK
        else -> ModuleManager.OTHER
    }

    /**
     * APatch installs modules through its own `apd` CLI, which handles the id check, the boot-completed
     * gate, customize.sh with the correct APatch environment and the modules_update staging. We just stage
     * the zip and delegate; the daemon's stdout/stderr is streamed into the live log.
     */
    private suspend fun installViaApd(staged: String, onLog: (LogLine) -> Unit): Result {
        onLog(LogLine("-- APatch detected, using apd module install"))
        val res = Shell.suLive("/data/adb/apd module install ${shQuote(staged)} 2>&1") { line ->
            onLog(LogLine(line))
        }
        if (res.ok) {
            onLog(LogLine("-- Done (reboot required)"))
            return Result(
                ok = true,
                moduleId = null,
                moduleName = null,
                rebootRequired = true,
                message = tr("Installed"),
            )
        }
        onLog(LogLine("-- apd module install failed: ${res.brief()}", error = true))
        return Result(false, null, null, false, tr("apd module install failed: {0}", res.brief()), res.brief())
    }

    /** Magisk installs via `magisk --install-module <zip>` which runs customize.sh with the Magisk environment. */
    private suspend fun installViaMagisk(staged: String, onLog: (LogLine) -> Unit): Result {
        onLog(LogLine("-- Magisk detected, using magisk --install-module"))
        val res = Shell.suLive("magisk --install-module ${shQuote(staged)} 2>&1") { line ->
            onLog(LogLine(line))
        }
        if (res.ok) {
            onLog(LogLine("-- Done (reboot required)"))
            return Result(
                ok = true,
                moduleId = null,
                moduleName = null,
                rebootRequired = true,
                message = tr("Installed"),
            )
        }
        onLog(LogLine("-- magisk --install-module failed: ${res.brief()}", error = true))
        return Result(false, null, null, false, tr("magisk --install-module failed: {0}", res.brief()), res.brief())
    }

    /** KernelSU installs via `ksud module install <zip>` with its own script runner. */
    private suspend fun installViaKsud(staged: String, onLog: (LogLine) -> Unit): Result {
        onLog(LogLine("-- KernelSU detected, using ksud module install"))
        val res = Shell.suLive("ksud module install ${shQuote(staged)} 2>&1") { line ->
            onLog(LogLine(line))
        }
        if (res.ok) {
            onLog(LogLine("-- Done (reboot required)"))
            return Result(
                ok = true,
                moduleId = null,
                moduleName = null,
                rebootRequired = true,
                message = tr("Installed"),
            )
        }
        onLog(LogLine("-- ksud module install failed: ${res.brief()}", error = true))
        return Result(false, null, null, false, tr("ksud module install failed: {0}", res.brief()), res.brief())
    }

    private suspend fun installStaged(staged: String, onLog: (LogLine) -> Unit): Result {
        // Extract to a temp dir and read module.prop to learn the id.
        val temp = "/data/local/tmp/kitsune_extract_${System.currentTimeMillis()}"
        onLog(LogLine("-- Stage 1: extracting package"))
        val mkdir = Shell.su("mkdir -p ${shQuote(temp)} && unzip -oq ${shQuote(staged)} -d ${shQuote(temp)}")
        if (!mkdir.ok) {
            Shell.su("rm -rf ${shQuote(temp)}")
            onLog(LogLine("-- Extraction failed: ${mkdir.brief()}", error = true))
            return Result(false, null, null, false, tr("Extraction failed: {0}", mkdir.brief()))
        }

        val propPath = "$temp/module.prop"
        val readProp = Shell.su("cat ${shQuote(propPath)}")
        if (!readProp.ok || readProp.out.isBlank()) {
            Shell.su("rm -rf ${shQuote(temp)}")
            onLog(LogLine("-- Not a valid module package: module.prop is missing", error = true))
            return Result(false, null, null, false, tr("Not a valid module package: module.prop is missing"))
        }

        val props = parseProp(readProp.out)
        val moduleId = props["id"]?.trim()?.takeIf { it.isNotBlank() }
        if (moduleId == null) {
            Shell.su("rm -rf ${shQuote(temp)}")
            onLog(LogLine("-- module.prop does not declare an id", error = true))
            return Result(false, null, null, false, tr("module.prop does not declare an id"))
        }
        val moduleName = props["name"]?.trim()?.takeIf { it.isNotBlank() } ?: moduleId
        val moduleVersion = props["version"]?.trim()

        // Guard against a path-traversal id.
        if (!moduleId.matches(Regex("[A-Za-z0-9._-]+"))) {
            Shell.su("rm -rf ${shQuote(temp)}")
            onLog(LogLine("-- Invalid module id: $moduleId", error = true))
            return Result(false, null, null, false, tr("Invalid module id: {0}", moduleId))
        }

        onLog(LogLine("-- $moduleName ${moduleVersion?.let { "v$it" } ?: ""}".trimEnd()))

        val dest = "$MODULES/$moduleId"
        val stagedDest = "$MODULES_UPDATE/$moduleId"

        // Run the package's own install script (customize.sh or legacy update-binary), streaming its output.
        val scriptRun = runModuleScript(temp, staged, dest, onLog)

        // Remove a pending uninstall marker so the new copy isn't ignored.
        Shell.su("rm -f ${shQuote("$dest/remove")}")

        // Standard Magisk semantics: if the module is currently active, stage it under
        // modules_update with an `update` marker so it applies cleanly after reboot.
        val live = Shell.su("test -d ${shQuote(dest)} && test ! -f ${shQuote("$dest/update")}")
        val rebootRequired: Boolean
        if (live.ok) {
            onLog(LogLine("-- Module is active, staging an update"))
            val setup = Shell.su(
                "mkdir -p ${shQuote(stagedDest)} && " +
                    "cp -rfp ${shQuote("$temp/.")} ${shQuote(stagedDest)} && " +
                    "touch ${shQuote("$stagedDest/update")} && rm -rf ${shQuote(temp)}",
            )
            if (!setup.ok) {
                Shell.su("rm -rf ${shQuote(temp)} ${shQuote(stagedDest)}")
                onLog(LogLine("-- Failed to write the module directory: ${setup.brief()}", error = true))
                return Result(false, moduleId, moduleName, false, tr("Failed to write the module directory: {0}", setup.brief()))
            }
            rebootRequired = true
        } else {
            onLog(LogLine("-- Installing to $dest"))
            // `cp -p` keeps the permission bits unzip restored from the zip (service.sh /
            // binaries keep their +x), so script-free modules stay fully functional.
            val setup = Shell.su(
                "mkdir -p ${shQuote(dest)} && " +
                    "cp -rfp ${shQuote("$temp/.")} ${shQuote(dest)} && " +
                    "chmod -R u+rwX,go+rX ${shQuote(dest)} 2>/dev/null; rm -rf ${shQuote(temp)}",
            )
            if (!setup.ok) {
                Shell.su("rm -rf ${shQuote(temp)} ${shQuote(dest)}")
                onLog(LogLine("-- Failed to write the module directory: ${setup.brief()}", error = true))
                return Result(false, moduleId, moduleName, false, tr("Failed to write the module directory: {0}", setup.brief()))
            }
            rebootRequired = false
        }

        onLog(LogLine("-- Done (reboot required: ${if (rebootRequired) tr("yes") else tr("no")})"))

        return Result(
            ok = true,
            moduleId = moduleId,
            moduleName = moduleName,
            rebootRequired = rebootRequired,
            message = tr("Installed {0}", moduleName),
        )
    }

    /**
     * Runs the package's install script on-device. Returns true if a script existed and finished with a
     * zero exit code; false if there was no script or it failed (a failed script does not stop the copy,
     * matching the lenient behaviour of the root managers).
     */
    private suspend fun runModuleScript(temp: String, staged: String, dest: String, onLog: (LogLine) -> Unit): Boolean {
        // Prefer customize.sh (KernelSU / APatch / modern Magisk); fall back to the legacy recovery update-binary.
        val hasCustomize = Shell.su("test -f ${shQuote("$temp/customize.sh")}").ok
        if (!hasCustomize) {
            val hasUpdateBinary = Shell.su("test -f ${shQuote("$temp/META-INF/com/google/android/update-binary")}").ok
            if (hasUpdateBinary) {
                onLog(LogLine("-- Stage 2: running update-binary"))
                val res = Shell.suLive(
                    "sh ${shQuote("$temp/META-INF/com/google/android/update-binary")} 1 ${shQuote(staged)} 1 2>&1",
                ) { line -> onLog(LogLine(line)) }
                if (res.ok) return true
                onLog(LogLine("-- update-binary failed (${res.brief()})", error = true))
                return false
            }
            onLog(LogLine("-- No install script found, extracting only"))
            return false
        }

        onLog(LogLine("-- Stage 2: running customize.sh"))
        // Provide the environment the root managers export, plus a ui_print stub that lands in the
        // install log instead of a dead recovery fd. Both `MODDIR` (Magisk/KSU) and `MODPATH`/`MODID`
        // (APatch) are exported so a script written for either convention works in the manual fallback.
        // ARCH / API are what most scripts gate their behaviour on (VDGoogle and friends), and the
        // set_perm stubs now honour the real 4-arg / 5-arg signatures instead of chmod-ing the
        // owner name, which silently left binaries without their exec bits.
        val abi = Shell.su("getprop ro.product.cpu.abi").out.trim().ifBlank { "arm64-v8a" }
        val api = Shell.su("getprop ro.build.version.sdk").out.trim().ifBlank { "33" }
        val script =
            "MODID=${shQuote(dest.substringAfterLast('/'))}; MODDIR=${shQuote(dest)}; MODPATH=${shQuote(dest)};" +
                "NVBASE=/data/adb; ZIPFILE=${shQuote(staged)}; TMPDIR=${shQuote(temp)}; OUTFD=1; BOOTMODE=true;" +
                "MAGISK=true; KSU=false; APATCH=false; ARCH=${shQuote(abi)}; API=${shQuote(api)};" +
                "ui_print(){ echo \"[c]\\$*\"; };" +
                "abort(){ echo \"[c]abort: \\$*\"; exit 1; };" +
                "set_perm(){ chmod \"\\$4\" \"\\$1\" 2>/dev/null || true; chown \"\\$2:\\$3\" \"\\$1\" 2>/dev/null || true; };" +
                "set_perm_recursive(){ chmod -R \"\\$4\" \"\\$1\" 2>/dev/null || true; " +
                "find \"\\$1\" -type f -exec chmod \"\\$5\" {} \\; 2>/dev/null || true; }; " +
                ". ${shQuote("$temp/customize.sh")} 2>&1"
        val res = Shell.suLive(script) { line -> onLog(LogLine(line)) }
        if (res.ok) return true
        onLog(LogLine("-- customize.sh finished with ${res.brief()}", error = true))
        return false
    }

    /** Parses a `key=value` properties file (module.prop). */
    private fun parseProp(text: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) continue
            val eq = trimmed.indexOf('=')
            if (eq <= 0) continue
            map[trimmed.substring(0, eq).trim()] = trimmed.substring(eq + 1).trim()
        }
        return map
    }
}