package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.i18n.tr

/** Which Play Integrity Fix flavour is installed; it decides where the module reads its config. */
enum class PifVariantKind { FORK, INJECT, CLASSIC, UNKNOWN }

data class PifVariant(
    val moduleId: String,
    val kind: PifVariantKind,
    val installDir: String,
    val name: String?,
    val version: String?,
    val versionCode: String?,
    val description: String?,
)

data class PifConfigFile(
    val path: String,
    val format: PifFormat,
    /** True for a user override (`/data/adb/pif.*`, `custom.pif.*`), false for the module default. */
    val custom: Boolean,
    val size: Long,
    val modifiedAt: Long,
)

data class PifCompanion(val moduleId: String, val name: String?, val version: String?)

data class PifScan(
    val installed: Boolean,
    val variants: List<PifVariant>,
    val companions: List<PifCompanion>,
    val files: List<PifConfigFile>,
    /** The file the module reads first; null when the module ships none and no override exists. */
    val activePath: String?,
    /** True when [activePath] is the user's custom override rather than a module-shipped config. */
    val activeCustom: Boolean = false,
    /** Where a new config should be written so the module actually picks it up. */
    val recommendedPath: String?,
    val warnings: List<String>,
)

/**
 * Locates Play Integrity Fix modules and the configuration file each flavour reads.
 *
 * Read order follows the zygisk code of the popular forks:
 * - **Play Integrity Fork (osm0sis)**: `custom.pif.prop`, `custom.pif.json`, `pif.prop`, `pif.json`
 *   inside the module directory.
 * - **Play Integrity Fix [INJECT] (KOWX712)**: `/data/adb/pif.prop`, then the module's `pif.prop`.
 * - **Classic PIF (chiteroman / JingMatrix)**: `/data/adb/pif.json`, then `custom.pif.json` /
 *   `pif.json` inside the module directory.
 */
object PifScanner {

    private val moduleIds = listOf("playintegrityfix", "playintegrityfork", "pif")
    private val companionIds = listOf("playcurlNEXT")

    const val CUSTOM_PROP = "/data/adb/pif.prop"
    const val CUSTOM_JSON = "/data/adb/pif.json"

    private fun moduleDirs(id: String): List<String> = listOf(
        "/data/adb/modules/$id",
        "/data/adb/modules_update/$id",
    )

    private fun configNames(): List<String> = listOf("custom.pif.prop", "custom.pif.json", "pif.prop", "pif.json")

    fun formatOf(path: String): PifFormat =
        if (path.endsWith(".json", ignoreCase = true)) PifFormat.JSON else PifFormat.PROP

    fun isCustomPath(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return path == CUSTOM_PROP || path == CUSTOM_JSON || name.startsWith("custom.pif.")
    }

    /** Only PIF configuration files under /data/adb are writable; `..` and other files are refused. */
    fun isAllowedPath(path: String): Boolean {
        if (!path.startsWith("/data/adb/") || path.contains("..")) return false
        val name = path.substringAfterLast('/')
        val allowedName = name == "pif.prop" || name == "pif.json" ||
            name == "custom.pif.prop" || name == "custom.pif.json"
        if (!allowedName) return false
        return path == CUSTOM_PROP || path == CUSTOM_JSON ||
            path.startsWith("/data/adb/modules/") || path.startsWith("/data/adb/modules_update/")
    }

    /** The config paths [kind] reads, in priority order. */
    fun readOrder(kind: PifVariantKind, installDir: String): List<String> = when (kind) {
        PifVariantKind.FORK -> listOf(
            "$installDir/custom.pif.prop",
            "$installDir/custom.pif.json",
            "$installDir/pif.prop",
            "$installDir/pif.json",
        )
        PifVariantKind.INJECT -> listOf(
            CUSTOM_PROP,
            "$installDir/pif.prop",
            CUSTOM_JSON,
        )
        PifVariantKind.CLASSIC -> listOf(
            CUSTOM_JSON,
            "$installDir/custom.pif.json",
            "$installDir/pif.json",
            "$installDir/custom.pif.prop",
        )
        PifVariantKind.UNKNOWN -> listOf(
            CUSTOM_PROP,
            CUSTOM_JSON,
            "$installDir/custom.pif.prop",
            "$installDir/custom.pif.json",
            "$installDir/pif.prop",
            "$installDir/pif.json",
        )
    }

    /** The file a missing configuration is created at for this flavour. */
    fun createPath(kind: PifVariantKind, installDir: String): String = when (kind) {
        PifVariantKind.FORK -> "$installDir/custom.pif.prop"
        PifVariantKind.INJECT -> CUSTOM_PROP
        PifVariantKind.CLASSIC -> CUSTOM_JSON
        PifVariantKind.UNKNOWN -> CUSTOM_PROP
    }

    suspend fun scan(): PifScan {
        val warnings = mutableListOf<String>()

        val dirs = moduleIds.flatMap(::moduleDirs)
        val companionDirs = companionIds.flatMap(::moduleDirs)
        val files = buildList {
            add(CUSTOM_PROP)
            add(CUSTOM_JSON)
            moduleIds.forEach { id ->
                moduleDirs(id).forEach { dir -> configNames().forEach { add("$dir/$it") } }
            }
        }.distinct()

        val script = buildString {
            appendLine("for d in ${dirs.joinToString(" ")}; do")
            appendLine("  if [ -d \"\$d\" ]; then echo \"DIR|\$d\"; fi")
            appendLine("done")
            appendLine("for f in ${files.joinToString(" ")}; do")
            appendLine("  if [ -f \"\$f\" ]; then")
            appendLine("    echo \"FILE|\$f|\$(stat -c %s \"\$f\" 2>/dev/null)|\$(stat -c %Y \"\$f\" 2>/dev/null)\"")
            appendLine("  fi")
            appendLine("done")
            (moduleIds + companionIds).forEach { id ->
                appendLine("echo \"PROP:$id:START\"")
                appendLine("cat ${"/data/adb/modules/$id/module.prop"} 2>/dev/null")
                appendLine("echo \"PROP:$id:END\"")
            }
        }

        val result = Shell.su(script)
        if (!result.ok) {
            warnings += tr("Failed to read the module directory: {0}", result.brief())
            DiagLog.warn("pif", tr("Scan failed: {0}", result.brief()))
        }
        val body = result.out
        val foundDirs = body.lineSequence()
            .filter { it.startsWith("DIR|") }
            .map { it.removePrefix("DIR|") }
            .toSet()

        val configFiles = body.lineSequence()
            .filter { it.startsWith("FILE|") }
            .mapNotNull { line ->
                val parts = line.split("|")
                if (parts.size < 4) return@mapNotNull null
                val path = parts[1]
                PifConfigFile(
                    path = path,
                    format = formatOf(path),
                    custom = isCustomPath(path),
                    size = parts[2].toLongOrNull() ?: 0L,
                    modifiedAt = (parts[3].toLongOrNull() ?: 0L) * 1000L,
                )
            }
            .toList()

        fun propOf(id: String): Map<String, String> =
            parseProps(body.substringAfter("PROP:$id:START", "").substringBefore("PROP:$id:END", ""))

        val variants = moduleIds.mapNotNull { id ->
            val dir = moduleDirs(id).firstOrNull { it in foundDirs } ?: return@mapNotNull null
            val props = propOf(id)
            val name = props["name"]
            val kind = when {
                id == "playintegrityfork" -> PifVariantKind.FORK
                (name ?: "").contains("inject", ignoreCase = true) ||
                    (props["description"] ?: "").contains("inject", ignoreCase = true) -> PifVariantKind.INJECT
                id == "playintegrityfix" -> PifVariantKind.CLASSIC
                else -> PifVariantKind.UNKNOWN
            }
            PifVariant(
                moduleId = id,
                kind = kind,
                installDir = dir,
                name = name,
                version = props["version"],
                versionCode = props["versionCode"],
                description = props["description"],
            )
        }

        val companions = companionIds.mapNotNull { id ->
            val props = propOf(id)
            if (props.isEmpty() && companionDirs.none { it in foundDirs }) return@mapNotNull null
            PifCompanion(id, props["name"], props["version"])
        }

        if (variants.isEmpty() && configFiles.isEmpty()) {
            warnings += tr("No Play Integrity Fix module or configuration found")
        }

        val primary = variants.firstOrNull()
        val activePath = variants.asSequence()
            .flatMap { readOrder(it.kind, it.installDir).asSequence() }
            .firstOrNull { path -> configFiles.any { it.path == path } }
            ?: configFiles.firstOrNull { it.custom }?.path

        val recommendedPath = activePath ?: primary?.let { createPath(it.kind, it.installDir) }

        DiagLog.info(
            "pif",
            tr(
                "PIF variants={0} configs={1} active={2}",
                variants.size,
                configFiles.size,
                activePath ?: "-",
            ),
        )

        return PifScan(
            installed = variants.isNotEmpty(),
            variants = variants,
            companions = companions,
            files = configFiles.sortedWith(compareBy({ !it.custom }, { it.path })),
            activePath = activePath,
            activeCustom = activePath != null && isCustomPath(activePath),
            recommendedPath = recommendedPath,
            warnings = warnings,
        )
    }

    private fun parseProps(text: String): Map<String, String> = text.lineSequence()
        .mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
        }
        .toMap()
}
