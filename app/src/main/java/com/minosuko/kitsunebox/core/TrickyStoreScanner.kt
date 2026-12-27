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
 * Locates the currently used keybox.xml and builds the existing [TrickyStoreScan] view model.
 *
 * Only keybox candidates are probed here; "installed / enabled / running" comes from the passed
 * [ModuleLoadStatus] collected once by [ModuleLoadChecker], instead of a second pid / module.prop
 * implementation.
 *
 * Supported keybox paths:
 * - **Tricky Store family** (Tricky Store, AlwaysStrong, TrickyStoreOSS, TEESimulator-RS,
 *   TEESimulator): `/data/adb/tricky_store/keybox.xml` (root:root 600).
 * - **Oh My Keymint family** (OMK, CustomMyKeymint): `/data/adb/omk/omkdata/keybox.xml`
 *   where `/data/adb/omk/omkdata` is a directory symlink (`ln -s /data/misc/keystore/omk`);
 *   keybox.xml itself is `/data/misc/keystore/omk/keybox.xml`, owned by the **keystore user**
 *   (dir 770 / file 600). Writes resolve the intermediate directory link to the real file so
 *   `mv` does not replace the symlink. The owners and directory modes differ, and writes must
 *   distinguish them or the OMK daemon cannot read the file.
 */
object TrickyStoreScanner {

    const val TS_TARGET = "/data/adb/tricky_store/keybox.xml"
    const val OMK_TARGET = "/data/adb/omk/omkdata/keybox.xml"

    /** Legacy name: most installs mean the Tricky Store target. */
    const val PRIMARY_TARGET = TS_TARGET

    /** All known keybox paths, including module-bundled copies and teesimulator / teesim variants. */
    private val candidatePaths = listOf(
        TS_TARGET,
        OMK_TARGET,
        "/data/misc/keystore/omk/keybox.xml",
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

    suspend fun scan(load: ModuleLoadStatus): TrickyStoreScan {
        val warnings = mutableListOf<String>()

        val script = buildString {
            for (path in candidatePaths) {
                appendLine("if [ -f \"$path\" ]; then")
                appendLine("  echo \"FILE|$path|\$(stat -c %s \"$path\" 2>/dev/null)|\$(stat -c %Y \"$path\" 2>/dev/null)\"")
                appendLine("fi")
            }
        }

        val result = Shell.su(script)
        if (!result.ok) {
            warnings += tr("Failed to read the module directory: {0}", result.brief())
            DiagLog.warn("scan", tr("Scan failed: {0}", result.brief()))
        }
        // When output exceeds the 8MB cap it is truncated; missing lines would be misread as
        // "candidate absent", so discard the whole result.
        if (result.truncated) {
            DiagLog.error("scan", tr("Scan output truncated (over 8MB); parsing abandoned"))
            return TrickyStoreScan(
                module = moduleInfo(load, ModuleFamily.TRICKY_STORE, installDir = null),
                candidates = emptyList(),
                defaultTarget = TS_TARGET,
                warnings = warnings + tr("Scan output exceeded the 8MB limit and was discarded. Check for an abnormally large module.prop and try again."),
                omk = null,
                omkRunning = false,
                recommendedTarget = TS_TARGET,
            )
        }

        val files = result.out.lineSequence()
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

        val module = moduleInfo(load, ModuleFamily.TRICKY_STORE)
        val omk = if (load.omkInstalled) moduleInfo(load, ModuleFamily.OH_MY_KEYMINT) else null

        if (!load.tsInstalled && !load.omkInstalled) {
            warnings += load.detail
        }
        if (load.tsMultipleInstalled || load.tsMultipleEnabled || load.bothEnabled) {
            warnings += load.detail
        }

        // Default target follows the module actually serving keystore requests:
        // - only OMK running (TS not running) -> OMK;
        // - TS running -> TS (including both-running conflict, keeping the old default while detail warns);
        // - only OMK installed (no TS) -> OMK;
        // - otherwise TS, for backwards compatibility.
        val defaultTarget = when {
            load.omkRunning && !load.tsRunning -> OMK_TARGET
            load.tsRunning -> TS_TARGET
            load.omkInstalled && !load.tsInstalled -> OMK_TARGET
            else -> TS_TARGET
        }

        DiagLog.info(
            "scan",
            tr(
                "TS={0} OMK={1} OMKRunning={2} Directory={3} Candidates={4} Default={5}",
                load.tsInstalled, load.omkInstalled, load.omkRunning,
                module.installDir ?: "-", files.size, defaultTarget,
            ),
        )

        return TrickyStoreScan(
            module = module,
            candidates = files,
            defaultTarget = defaultTarget,
            warnings = warnings,
            omk = omk,
            omkRunning = load.omkRunning,
            recommendedTarget = defaultTarget,
        )
    }

    /**
     * Converts the unified [ModuleLoadStatus] into the [ModuleInfo] used by UI.
     * Prefers module.prop `name`; falls back to the recognized variant brand.
     */
    private fun moduleInfo(
        load: ModuleLoadStatus,
        family: ModuleFamily,
        installDir: String? = null,
    ): ModuleInfo {
        return when (family) {
            ModuleFamily.TRICKY_STORE -> {
                val primary = load.tsPrimary
                val id = primary?.id ?: "tricky_store"
                ModuleInfo(
                    installed = load.tsInstalled,
                    installDir = installDir ?: when {
                        primary == null && load.tsInstalled -> "/data/adb/modules/tricky_store"
                        primary?.activeDirExists == true -> "/data/adb/modules/$id"
                        primary?.updateDirExists == true -> "/data/adb/modules_update/$id"
                        else -> null
                    },
                    moduleName = primary?.name?.takeIf { it.isNotBlank() }
                        ?: primary?.variant?.displayName()
                        ?: if (load.tsInstalled) ModuleVariant.TRICKY_STORE.displayName() else null,
                    version = primary?.version ?: load.tsVersion,
                    versionCode = primary?.versionCode,
                    description = primary?.description,
                )
            }
            ModuleFamily.OH_MY_KEYMINT -> {
                val primary = load.omkPrimary
                val id = primary?.id ?: "oh_my_keymint"
                if (!load.omkInstalled) {
                    ModuleInfo(
                        installed = false,
                        installDir = null,
                        moduleName = null,
                        version = null,
                        versionCode = null,
                        description = null,
                    )
                } else {
                    ModuleInfo(
                        installed = true,
                        installDir = installDir ?: when {
                            primary == null -> "/data/adb/modules/oh_my_keymint"
                            primary.activeDirExists -> "/data/adb/modules/$id"
                            primary.updateDirExists -> "/data/adb/modules_update/$id"
                            else -> null
                        },
                        moduleName = primary?.name?.takeIf { it.isNotBlank() }
                            ?: primary?.variant?.displayName()
                            ?: ModuleVariant.OH_MY_KEYMINT.displayName(),
                        version = primary?.version ?: load.omkVersion,
                        versionCode = primary?.versionCode,
                        description = primary?.description,
                    )
                }
            }
        }
    }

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
