package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.i18n.tr

/** One keybox.xml file that already exists on the device. */
data class KeyboxCandidate(
    val path: String,
    val size: Long,
    val modifiedAt: Long,
    /** Where this path came from, shown to the user when several candidates exist. */
    val origin: String,
)

data class ModuleInfo(
    val installed: Boolean,
    val installDir: String?,
    val moduleName: String?,
    val version: String?,
    val versionCode: String?,
    val description: String?,
)

data class TrickyStoreScan(
    val module: ModuleInfo,
    val candidates: List<KeyboxCandidate>,
    val defaultTarget: String,
    val warnings: List<String>,
    /** Oh My Keymint module info; null when OMK is not present. */
    val omk: ModuleInfo? = null,
    /** Whether the OMK keymint daemon is alive (its keybox would take precedence). */
    val omkRunning: Boolean = false,
    /** The target the scanner recommends writing to; equals [defaultTarget]. */
    val recommendedTarget: String = defaultTarget,
)

/**
 * Locates the keybox.xml the device actually uses. Two backend families are understood:
 *
 * - **Tricky Store family** (Tricky Store, Tricky Store OSS, TEESimulator, TEESimulator-RS):
 *   `/data/adb/tricky_store/keybox.xml` (root:root, 600). They share the same module id and
 *   configuration layout; only the daemon process name and module.prop display name differ.
 * - **Oh My Keymint (OMK)**: `/data/adb/omk/omkdata/keybox.xml`, falling back to
 *   `/data/misc/keystore/omk/keybox.xml`, owned by the **keystore user** (dir 770 / file 600).
 *   When OMK's keymint daemon is running, its keybox is the one that matters.
 */
object TrickyStoreScanner {

    const val TS_TARGET = "/data/adb/tricky_store/keybox.xml"
    const val OMK_TARGET = "/data/adb/omk/omkdata/keybox.xml"

    /** Legacy name: most installs mean the Tricky Store target. */
    const val PRIMARY_TARGET = TS_TARGET

    /** Tricky Store family module directories, in detection priority order. */
    private val tsModuleDirs = listOf(
        "/data/adb/modules/tricky_store",
        "/data/adb/modules/teesimulator",
        "/data/adb/modules/teesim",
        "/data/adb/modules_update/tricky_store",
        "/data/adb/modules_update/teesimulator",
        "/data/adb/modules_update/teesim",
    )

    private val omkModuleDirs = listOf(
        "/data/adb/modules/oh_my_keymint",
        "/data/adb/modules_update/oh_my_keymint",
    )

    private val moduleDirs = tsModuleDirs + omkModuleDirs

    private val candidatePaths = listOf(
        TS_TARGET,
        OMK_TARGET,
        "/data/adb/modules/tricky_store/keybox.xml",
        "/data/adb/modules/teesimulator/keybox.xml",
        "/data/adb/modules/teesim/keybox.xml",
        "/data/adb/modules_update/tricky_store/keybox.xml",
        "/data/adb/modules_update/teesimulator/keybox.xml",
        "/data/adb/modules_update/teesim/keybox.xml",
        // OMK's module directory also carries a keybox: post-fs-data may have copied it to the
        // keystore directory already, but probing it makes an OMK-only install detectable.
        "/data/adb/modules/oh_my_keymint/keybox.xml",
        // No longer treat *.bak as a candidate: it would always be filtered out below anyway (it used to be a dead entry that never appeared),
        // and backup files are now managed centrally by BackupStore.
    ).distinct()

    suspend fun scan(): TrickyStoreScan {
        val warnings = mutableListOf<String>()

        val script = buildString {
            appendLine("for d in ${moduleDirs.joinToString(" ")}; do")
            appendLine("  if [ -d \"\$d\" ]; then echo \"DIR|\$d\"; fi")
            appendLine("done")
            appendLine("for f in ${candidatePaths.joinToString(" ")}; do")
            appendLine("  if [ -f \"\$f\" ]; then")
            appendLine("    echo \"FILE|\$f|\$(stat -c %s \"\$f\" 2>/dev/null)|\$(stat -c %Y \"\$f\" 2>/dev/null)\"")
            appendLine("  fi")
            appendLine("done")
            appendLine("TSPROP_PATH=")
            appendLine("for d in ${tsModuleDirs.joinToString(" ")}; do")
            appendLine("  if [ -f \"\$d/module.prop\" ]; then TSPROP_PATH=\"\$d/module.prop\"; break; fi")
            appendLine("done")
            appendLine("echo MDPROP_START")
            appendLine("cat \"\$TSPROP_PATH\" 2>/dev/null")
            appendLine("echo MDPROP_END")
            appendLine("echo OMKPROP_START")
            appendLine("cat /data/adb/modules/oh_my_keymint/module.prop 2>/dev/null || cat /data/adb/modules_update/oh_my_keymint/module.prop 2>/dev/null")
            appendLine("echo OMKPROP_END")
            // OMK's keybox is consumed by its keymint daemon; probing the pid tells whether the
            // daemon (and therefore the OMK keybox) is actually live. The pid file may point to the
            // wrapper script (oh_my_keymint/daemon) or the keymint binary itself, so verify cmdline.
            appendLine("echo OMKSTATE_START")
            appendLine("if [ -f /data/adb/omk/keymint-daemon.pid ]; then")
            appendLine("  p=\$(cat /data/adb/omk/keymint-daemon.pid 2>/dev/null)")
            appendLine("  if [ -n \"\$p\" ] && kill -0 \"\$p\" 2>/dev/null; then")
            appendLine("    c=\$(tr '\\0' ' ' < \"/proc/\$p/cmdline\" 2>/dev/null)")
            appendLine("    case \"\$c\" in *oh_my_keymint/daemon*|*oh_my_keymint/keymint*|*omk/keymint*) echo RUNNING;; *) echo STALE;; esac")
            appendLine("  else echo STALE; fi")
            appendLine("else echo ABSENT; fi")
            appendLine("echo OMKSTATE_END")
        }

        val result = Shell.su(script)
        if (!result.ok) {
            warnings += tr("Failed to read the module directory: {0}", result.brief())
            DiagLog.warn("scan", tr("Scan failed: {0}", result.brief()))
        }
        // When output exceeds the 8MB cap it is truncated; missing lines would be misread as
        // "module / candidate absent", so discard the whole result.
        if (result.truncated) {
            DiagLog.error("scan", tr("Scan output truncated (over 8MB); parsing abandoned"))
            return TrickyStoreScan(
                module = ModuleInfo(
                    installed = false,
                    installDir = null,
                    moduleName = null,
                    version = null,
                    versionCode = null,
                    description = null,
                ),
                candidates = emptyList(),
                defaultTarget = TS_TARGET,
                warnings = warnings + tr("Scan output exceeded the 8MB limit and was discarded. Check for an abnormally large module.prop and try again."),
                omk = null,
                omkRunning = false,
                recommendedTarget = TS_TARGET,
            )
        }

        val body = result.out
        val dirs = body.lineSequence().filter { it.startsWith("DIR|") }.map { it.removePrefix("DIR|") }.toList()

        val files = body.lineSequence()
            .filter { it.startsWith("FILE|") }
            .mapNotNull { line ->
                val parts = line.split("|")
                if (parts.size < 4) return@mapNotNull null
                val path = parts[1]
                val size = parts[2].toLongOrNull() ?: 0L
                val modified = (parts[3].toLongOrNull() ?: 0L) * 1000L
                KeyboxCandidate(path, size, modified, originOf(path))
            }
            .filterNot { it.path.contains(".bak") }
            .toList()

        // k=v parser shared by the Tricky Store and Oh My Keymint module.prop blobs.
        fun parseProps(text: String): Map<String, String> = text.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .toMap()

        val props = parseProps(body.substringAfter("MDPROP_START", "").substringBefore("MDPROP_END", ""))
        val omkProps = parseProps(body.substringAfter("OMKPROP_START", "").substringBefore("OMKPROP_END", ""))
        val omkState = body.substringAfter("OMKSTATE_START", "").substringBefore("OMKSTATE_END", "").trim()
        val omkRunning = omkState == "RUNNING"

        val moduleDir = tsModuleDirs.firstOrNull { it in dirs }
        val omkDir = omkModuleDirs.firstOrNull { it in dirs }

        // The candidate paths include both TS and OMK keyboxes, so a non-empty files list cannot be
        // used as "TS installed": a leftover /data/adb/tricky_store config directory may contain a
        // keybox.xml even after the module was uninstalled. Only the module directory/prop counts.
        val installed = moduleDir != null || props.isNotEmpty()
        val omkInstalled = omkDir != null || omkProps.isNotEmpty() || files.any { isOmkPath(it.path) }

        val module = ModuleInfo(
            installed = installed,
            installDir = moduleDir,
            moduleName = props["name"],
            version = props["version"],
            versionCode = props["versionCode"],
            description = props["description"],
        )

        val omk = if (omkInstalled) {
            ModuleInfo(
                installed = true,
                installDir = omkDir,
                moduleName = omkProps["name"],
                version = omkProps["version"],
                versionCode = omkProps["versionCode"],
                description = omkProps["description"],
            )
        } else {
            null
        }

        if (!installed && !omkInstalled) {
            warnings += tr("No Tricky Store module directory or keybox.xml found")
        }
        if (installed && omkInstalled) {
            warnings += if (omkRunning) {
                tr("Both Tricky Store and Oh My Keymint are installed; the OMK daemon is running, so its keybox takes precedence")
            } else {
                tr("Both Tricky Store and Oh My Keymint are installed; the OMK daemon is not running, so Tricky Store takes precedence")
            }
        }
        if (files.size > 1) {
            warnings += tr("Found {0} keybox.xml files; using {1} by default", files.size, PRIMARY_TARGET)
        }

        // The recommended target follows whichever backend actually provides the keybox:
        // - OMK with a live keymint daemon wins — write to its keybox;
        // - only OMK installed (no TS) — write to OMK;
        // - otherwise Tricky Store, the classic target.
        val defaultTarget = when {
            omkInstalled && omkRunning -> OMK_TARGET
            omkInstalled && !installed -> OMK_TARGET
            else -> TS_TARGET
        }

        DiagLog.info(
            "scan",
            tr("TS={0} OMK={1} OMKRunning={2} Directory={3} Candidates={4} Default={5}", installed, omkInstalled, omkRunning, moduleDir ?: "-", files.size, defaultTarget),
        )

        return TrickyStoreScan(
            module = module,
            candidates = files,
            defaultTarget = defaultTarget,
            warnings = warnings,
            omk = omk,
            omkRunning = omkRunning,
            recommendedTarget = defaultTarget,
        )
    }

    /** Whether this candidate path belongs to Oh My Keymint (runtime directory / bundled module keybox). */
    private fun isOmkPath(path: String): Boolean =
        path.startsWith("/data/adb/omk/") ||
            path.startsWith("/data/adb/modules/oh_my_keymint/") ||
            path.startsWith("/data/adb/modules_update/oh_my_keymint/")

    /** Whether this candidate path belongs to the Tricky Store family (including OSS and TEESimulator derivatives). */
    private fun isTsPath(path: String): Boolean =
        path.startsWith("/data/adb/tricky_store/") ||
            path.startsWith("/data/adb/modules/tricky_store/") ||
            path.startsWith("/data/adb/modules_update/tricky_store/") ||
            path.startsWith("/data/adb/modules/teesimulator/") ||
            path.startsWith("/data/adb/modules_update/teesimulator/") ||
            path.startsWith("/data/adb/modules/teesim/") ||
            path.startsWith("/data/adb/modules_update/teesim/")

    private fun originOf(path: String): String = when {
        path == TS_TARGET -> tr("Tricky Store / TEESimulator runtime directory")
        path == OMK_TARGET -> tr("Oh My Keymint runtime directory (keystore user)")
        path.startsWith("/data/adb/modules/oh_my_keymint/") -> tr("Oh My Keymint module directory")
        path.startsWith("/data/adb/modules_update/") -> tr("Module update directory pending reboot")
        path.contains("teesim") -> tr("TEE Simulator module")
        path.startsWith("/data/adb/modules/") -> tr("Module installation directory")
        else -> tr("Other path")
    }
}
