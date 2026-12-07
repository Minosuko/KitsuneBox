package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.i18n.tr

/** A four-state conclusion. The wording always distinguishes "file written successfully" from "the module is really active". */
enum class ModuleLoadState { LOADED, PENDING_REBOOT, NOT_INSTALLED, UNKNOWN }

data class ModuleLoadStatus(
    val state: ModuleLoadState,
    val headline: String,
    val reasons: List<String>,
    val advice: String?,
    val facts: List<Pair<String, String>>,
    val evidenceNote: String?,
    val expectedSha256: String?,
    val actualSha256: String?,
    val checkedAt: Long,
    val needsReboot: Boolean = false,
)

/**
 * Read-only check of whether the Tricky Store module is actually active.
 *
 * Everything here is evidence, never inference: the module directory, the marker files Magisk /
 * KernelSU maintain, the pending-update directory, and the on-disk keybox compared against the hash
 * we just wrote. When the evidence is insufficient the result is [ModuleLoadState.UNKNOWN] — the app
 * must not claim "loaded" just because a file write returned success.
 */
object ModuleLoadChecker {

    const val MODULE_DIR = "/data/adb/modules/tricky_store"
    const val UPDATE_DIR = "/data/adb/modules_update/tricky_store"
    private const val TS_KEYBOX = "/data/adb/tricky_store/keybox.xml"

    /** Oh My Keymint: module id fixed; its keybox lives in the keystore OMK data directory. */
    private const val OMK_MODULE_DIR = "/data/adb/modules/oh_my_keymint"
    private const val OMK_UPDATE_DIR = "/data/adb/modules_update/oh_my_keymint"
    private const val OMK_KEYBOX = "/data/adb/omk/omkdata/keybox.xml"

    /** The selected target belongs to Oh My Keymint, so its module paths must be probed instead. */
    private fun isOmkTarget(targetPath: String?): Boolean =
        targetPath != null &&
            (targetPath.startsWith("/data/adb/omk/") || targetPath.startsWith("/data/misc/keystore/omk/"))

    suspend fun check(
        expectedSha256: String?,
        root: RootInfo?,
        targetPath: String? = null,
    ): ModuleLoadStatus {
        val now = System.currentTimeMillis()
        if (root?.granted != true) {
            return ModuleLoadStatus(
                state = ModuleLoadState.UNKNOWN,
                headline = tr("Status unknown"),
                reasons = listOf(tr("Root permission not granted; cannot read module status under /data/adb.")),
                advice = tr("Grant this app permission in your Root manager, then check again."),
                facts = listOf("Root" to (root?.message ?: tr("Not authorized"))),
                evidenceNote = tr("Insufficient evidence; no conclusion is given per the rules."),
                expectedSha256 = expectedSha256,
                actualSha256 = null,
                checkedAt = now,
            )
        }

        val omk = isOmkTarget(targetPath)
        // The module id and paths follow the selected target: an OMK keybox must be checked against
        // the Oh My Keymint module rather than Tricky Store, otherwise the verdict is meaningless.
        val moduleLabel = if (omk) "Oh My Keymint" else "Tricky Store"
        val moduleDirLabel = if (omk) OMK_MODULE_DIR else MODULE_DIR
        val updateDirLabel = if (omk) OMK_UPDATE_DIR else UPDATE_DIR
        val result = Shell.su(
            script(
                moduleDir = if (omk) OMK_MODULE_DIR else MODULE_DIR,
                updateDir = if (omk) OMK_UPDATE_DIR else UPDATE_DIR,
                keyboxPath = if (omk) OMK_KEYBOX else TS_KEYBOX,
            ),
        )
        if (!result.ok) {
            return ModuleLoadStatus(
                state = ModuleLoadState.UNKNOWN,
                headline = tr("Status unknown"),
                reasons = listOf(tr("Failed to read module status: {0}", result.brief())),
                advice = tr("Try again later; if it keeps failing, copy the logs from the Diagnostics page."),
                facts = emptyList(),
                evidenceNote = null,
                expectedSha256 = expectedSha256,
                actualSha256 = null,
                checkedAt = now,
            )
        }

        val body = result.out
        fun field(name: String): String =
            body.lineSequence().firstOrNull { it.startsWith("$name|") }?.substringAfter("|").orEmpty()

        val moduleDir = field("MODDIR")
        val updateDir = field("UPDATEDIR")
        val disable = field("DISABLE") == "1"
        val remove = field("REMOVE") == "1"
        val updateFlag = field("UPDATEFLAG") == "1"
        val keybox = field("KEYBOX")
        val selinux = field("SELINUX").ifBlank { null }

        val keyboxParts = keybox.split("|")
        val keyboxSize = keyboxParts.getOrNull(0)?.toLongOrNull()
        val keyboxMtime = keyboxParts.getOrNull(1)?.toLongOrNull()?.times(1000)
        val keyboxSha = keyboxParts.getOrNull(2)?.takeIf { it.length == 64 }

        val props = body.substringAfter("PROP_START", "").substringBefore("PROP_END", "")
            .lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .toMap()

        val facts = buildList {
            add(tr("Module directory") to moduleDir.ifBlank { tr("Not found") })
            if (props.isNotEmpty()) {
                add(tr("Module info") to buildString {
                    append(props["name"] ?: "Tricky Store")
                    props["version"]?.let { append(" v$it") }
                    props["versionCode"]?.let { append(tr(" (code {0})", it)) }
                })
            }
            val markers = buildList {
                if (disable) add("disable")
                if (remove) add("remove")
                if (updateFlag) add("update")
            }
            add(tr("Marker files") to if (markers.isEmpty()) tr("None") else markers.joinToString(tr(", ")))
            add(tr("Update pending reboot") to if (updateDir.isNotBlank()) tr("Present: {0}", updateDir) else tr("None"))
            add("keybox.xml" to if (keyboxSize == null) tr("Not present") else "${keyboxSize}B · ${KeyboxMeta.formatDate(keyboxMtime ?: 0)}")
            keyboxSha?.let { add(tr("Device SHA-256") to it.take(16) + "…") }
            selinux?.let { add("SELinux" to it) }
            add(tr("Root solution") to (root.manager + root.managerDetail?.let { d -> tr(" (") + d.replace("\n", tr(", ")) + tr(")") }.orEmpty()))
        }

        val reasons = mutableListOf<String>()
        val state: ModuleLoadState
        var advice: String? = null
        var evidenceNote: String? = null
        var needsReboot = false

        when {
            moduleDir.isBlank() && keyboxSize == null -> {
                state = ModuleLoadState.NOT_INSTALLED
                reasons += tr("Neither {0} nor keybox.xml exists.", moduleDirLabel)
                advice = tr("Flash the {0} module, reboot, and check again.", moduleLabel)
            }

            updateDir.isNotBlank() || updateFlag -> {
                state = ModuleLoadState.PENDING_REBOOT
                needsReboot = true
                reasons += tr("A pending module update exists ({0} or an update marker).", updateDirLabel)
                reasons += tr("Magisk / KernelSU only merges the update directory into the module on the next boot; the old version is still running.")
                advice = tr("Reboot the device to apply it, then check again.")
            }

            keyboxSize == null -> {
                state = ModuleLoadState.UNKNOWN
                reasons += tr("The module directory exists, but no readable keybox.xml was found.")
                advice = tr("Confirm {0} has generated its configuration; reflash the module if necessary.", moduleLabel)
            }

            disable || remove -> {
                state = ModuleLoadState.UNKNOWN
                reasons += buildString {
                    append(tr("The module is marked as"))
                    if (disable) append(tr(" disabled (disable)"))
                    if (disable && remove) append(tr(", "))
                    if (remove) append(tr(" pending removal (remove)"))
                    append(tr(", so it will not be loaded."))
                }
                advice = tr("Remove the corresponding marker file and reboot, or re-enable it in the module manager.")
            }

            expectedSha256 != null && keyboxSha != null && !keyboxSha.equals(expectedSha256, ignoreCase = true) -> {
                state = ModuleLoadState.UNKNOWN
                reasons += tr("The SHA-256 of keybox.xml on the device differs from the value just written (expected {0}… / actual {1}…).", expectedSha256.take(16), keyboxSha.take(16))
                reasons += tr("Another module or script may be rewriting this file.")
                advice = tr("Check again; if it keeps differing, look for other keybox-management modules.")
            }

            else -> {
                state = ModuleLoadState.LOADED
                reasons += tr("The module directory exists and no disable / remove / update markers were found; the module is not pending a reboot update.")
                if (expectedSha256 != null && keyboxSha != null) {
                    reasons += tr("The SHA-256 of keybox.xml on the device matches the value just written.")
                } else {
                    reasons += tr("keybox.xml is readable; there was no write hash to compare against, so no consistency check was performed.")
                }
                evidenceNote = tr("The above is static file evidence; this app does not read running process memory, so it cannot prove the module is currently injected.")
            }
        }

        DiagLog.info("module", tr("Load status={0} Reason={1}", state.name, reasons.firstOrNull() ?: "-"))

        return ModuleLoadStatus(
            state = state,
            headline = when (state) {
                ModuleLoadState.LOADED -> tr("Loaded")
                ModuleLoadState.PENDING_REBOOT -> tr("Pending reboot")
                ModuleLoadState.NOT_INSTALLED -> tr("Not installed")
                ModuleLoadState.UNKNOWN -> tr("Status unknown")
            },
            reasons = reasons,
            advice = advice,
            facts = facts,
            evidenceNote = evidenceNote,
            expectedSha256 = expectedSha256,
            actualSha256 = keyboxSha,
            checkedAt = now,
            needsReboot = needsReboot,
        )
    }

    /** Commands the user may run themselves; the app never executes a reboot on its own. */
    val rebootCommands: List<Pair<String, String>>
        get() = listOf(
            tr("Reboot device (recommended)") to "su -c reboot",
            tr("Restart zygote only (may not be enough to reload modules)") to "su -c 'setprop ctl.restart zygote'",
        )

    private fun script(moduleDir: String, updateDir: String, keyboxPath: String): String = """
        M=$moduleDir
        U=$updateDir
        K=$keyboxPath
        [ -d "${'$'}M" ] && echo "MODDIR|${'$'}M" || echo "MODDIR|"
        [ -d "${'$'}U" ] && echo "UPDATEDIR|${'$'}U" || echo "UPDATEDIR|"
        [ -f "${'$'}M/disable" ] && echo "DISABLE|1" || echo "DISABLE|0"
        [ -f "${'$'}M/remove" ] && echo "REMOVE|1" || echo "REMOVE|0"
        [ -f "${'$'}M/update" ] && echo "UPDATEFLAG|1" || echo "UPDATEFLAG|0"
        if [ -f "${'$'}M/module.prop" ]; then echo PROP_START; cat "${'$'}M/module.prop"; echo PROP_END; fi
        if [ -f "${'$'}K" ]; then echo "KEYBOX|${'$'}(stat -c %s "${'$'}K")|${'$'}(stat -c %Y "${'$'}K")|${'$'}(sha256sum "${'$'}K" 2>/dev/null | cut -d' ' -f1)"; else echo "KEYBOX|||"; fi
        echo "SELINUX|${'$'}(getenforce 2>/dev/null)"
        echo LOAD_END
    """.trimIndent()
}
