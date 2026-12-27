package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.i18n.tr
import java.util.Locale

/** The two families that can take over the KeyMint / Keystore service. */
enum class ModuleFamily { TRICKY_STORE, OH_MY_KEYMINT }

/**
 * Concrete module variants. Brand names are project names and are not localized; unknown or absent
 * modules use [displayName] to return a localized generic label.
 */
enum class ModuleVariant(val moduleId: String, val family: ModuleFamily, val brand: String) {
    TRICKY_STORE("tricky_store", ModuleFamily.TRICKY_STORE, "Tricky Store"),
    ALWAYS_STRONG("tricky_store", ModuleFamily.TRICKY_STORE, "AlwaysStrong"),
    TRICKY_STORE_OSS("tricky_store", ModuleFamily.TRICKY_STORE, "TrickyStoreOSS"),
    TEESIMULATOR_RS("tricky_store", ModuleFamily.TRICKY_STORE, "TEESimulator-RS"),
    TEESIMULATOR("teesimulator", ModuleFamily.TRICKY_STORE, "TEESimulator"),
    OH_MY_KEYMINT("oh_my_keymint", ModuleFamily.OH_MY_KEYMINT, "Oh My Keymint"),
    CUSTOM_MY_KEYMINT("oh_my_keymint", ModuleFamily.OH_MY_KEYMINT, "CustomMyKeymint"),
    UNKNOWN("", ModuleFamily.TRICKY_STORE, "");

    fun displayName(): String = if (this == UNKNOWN) tr("Key module") else brand
}

/** One module directory actually found (`tricky_store`, `teesimulator`, `teesim`, `oh_my_keymint`). */
data class KeyModuleRecord(
    val id: String,
    val variant: ModuleVariant,
    val name: String? = null,
    val version: String? = null,
    val versionCode: String? = null,
    val description: String? = null,
    val activeDirExists: Boolean = false,
    val activePropFound: Boolean = false,
    val updateDirExists: Boolean = false,
    val updatePropFound: Boolean = false,
    val disabled: Boolean = false,
    val pendingRemove: Boolean = false,
    val updateFlag: Boolean = false,
) {
    /** The active directory exists (even without module.prop), or the update directory has a usable module.prop. */
    val installed: Boolean get() = activeDirExists || activePropFound || updatePropFound
    val hasProp: Boolean get() = activePropFound || updatePropFound
    /** Only a directory / marker without a usable module.prop: usually an interrupted install or removal leftover. */
    val incomplete: Boolean get() = installed && !hasProp
    /** A module KernelSU really treats as enabled and not marked for removal / overwritten by an update. */
    val enabled: Boolean get() = installed && hasProp && !disabled && !pendingRemove
    val pendingUpdate: Boolean get() = updatePropFound || updateFlag
    val displayName: String get() = name?.trim()?.takeIf { it.isNotEmpty() } ?: variant.displayName()
}

/**
 * Result of one module runtime check.
 *
 * The verdict answers "which module is serving keystore requests right now":
 * - Tricky Store family: official `TrickyStore`; TrickyStoreOSS `./daemon`; AlwaysStrong /
 *   TEESimulator-RS `TEESimulator`; JingMatrix TEESimulator `app_process --nice-name=teesim`
 *   and the `teesimulator` / `teesim` module directories. Process names are not a reliable brand
 *   map, so running state is grouped by family only.
 * - Oh My Keymint family: official and CustomMyKeymint share the `oh_my_keymint` module id;
 *   liveness is proven by `/data/adb/omk/keymint-daemon.pid` or a live `keymint` process whose
 *   executable lives under `oh_my_keymint` / `/data/adb/omk`; `daemon-injector` does not count.
 *
 * Both families running is a [conflict]; both enabled, multiple TS modules enabled or an incomplete
 * directory are exposed as evidence ([tsModules] / [omkModules]) and explained in [detail].
 */
data class ModuleLoadStatus(
    val tsInstalled: Boolean = false,
    val tsEnabled: Boolean = true,
    val tsRunning: Boolean = false,
    val tsVersion: String? = null,
    /** Module not installed, but a leftover /data/adb/tricky_store config directory remains. */
    val tsResidualConfig: Boolean = false,
    val omkInstalled: Boolean = false,
    val omkEnabled: Boolean = true,
    val omkRunning: Boolean = false,
    val omkVersion: String? = null,
    /** Whether there is a genuinely pending module update (module.prop in the update directory, or update marker in the module directory). */
    val pendingReboot: Boolean = false,
    val pendingModules: List<String> = emptyList(),
    val conflict: Boolean = false,
    /** Short verdict: Running / Running conflict / Not running / Disabled / Not installed / Incomplete install / Status unknown. */
    val headline: String,
    /** One-sentence human explanation with problem and fix advice. */
    val detail: String,
    val checkedAt: Long,
    /** Scanned TS-family modules (including incomplete directories), in tricky_store / teesimulator / teesim order. */
    val tsModules: List<KeyModuleRecord> = emptyList(),
    val omkModules: List<KeyModuleRecord> = emptyList(),
    val tsVariant: ModuleVariant = ModuleVariant.UNKNOWN,
    val omkVariant: ModuleVariant = ModuleVariant.UNKNOWN,
    val tsPrimary: KeyModuleRecord? = null,
    val omkPrimary: KeyModuleRecord? = null,
    val tsDirPresent: Boolean = false,
    val omkDirPresent: Boolean = false,
    val tsIncomplete: Boolean = false,
    val omkIncomplete: Boolean = false,
    val tsRunningProcesses: List<String> = emptyList(),
    val omkRunningProcesses: List<String> = emptyList(),
) {
    /** Display / primary process module name; falls back to the recognized variant brand when no module.prop exists. */
    val tsLabel: String get() = tsPrimary?.displayName ?: tsVariant.displayName()
    val omkLabel: String get() = omkPrimary?.displayName ?: omkVariant.displayName()
    /** Short labels for two-column cards: official OMK, CustomMyKeymint CMK, avoiding wrap in narrow columns. */
    val omkShortLabel: String
        get() = when (omkVariant) {
            ModuleVariant.CUSTOM_MY_KEYMINT -> "CMK"
            ModuleVariant.OH_MY_KEYMINT, ModuleVariant.UNKNOWN -> "OMK"
            else -> omkLabel
        }
    val bothEnabled: Boolean get() = tsInstalled && omkInstalled && tsEnabled && omkEnabled
    val tsMultipleInstalled: Boolean get() = tsModules.count { it.installed } > 1
    val tsMultipleEnabled: Boolean get() = tsModules.count { it.enabled } > 1
    val tsRunningWhileDisabled: Boolean get() = tsRunning && !tsEnabled
    val omkRunningWhileDisabled: Boolean get() = omkRunning && !omkEnabled
}

/** Splits module.prop `version` (e.g. `1.4.6 (299-8154d0f-release)`) into a short display version and build number. */
internal fun splitModuleVersion(raw: String?): Pair<String?, String?> {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null to null
    val idx = text.indexOf(' ')
    val core = if (idx > 0) text.substring(0, idx) else text
    val rest = if (idx > 0) text.substring(idx + 1).trim() else ""
    val short = if (core.startsWith("v", ignoreCase = true)) core else "v$core"
    val build = rest.removeSurrounding("(", ")").trim().ifEmpty { null }
    return short to build
}

private fun normalizeModuleText(raw: String?): String =
    raw.orEmpty().lowercase(Locale.ROOT).replace("-", "").replace("_", "").replace(" ", "")

private fun classifyTsVariant(name: String?, description: String?, moduleId: String): ModuleVariant {
    val n = normalizeModuleText(name)
    val d = normalizeModuleText(description)
    return when {
        n.contains("alwaysstrong") || d.contains("alwaysstrong") -> ModuleVariant.ALWAYS_STRONG
        n.contains("trickystoreoss") -> ModuleVariant.TRICKY_STORE_OSS
        n.contains("teesimulatorrs") -> ModuleVariant.TEESIMULATOR_RS
        n.contains("teesimulator") || n == "teesim" ->
            if (moduleId == "teesimulator" || moduleId == "teesim") ModuleVariant.TEESIMULATOR else ModuleVariant.TEESIMULATOR_RS
        n.contains("trickystore") ->
            if (n.contains("oss")) ModuleVariant.TRICKY_STORE_OSS else ModuleVariant.TRICKY_STORE
        d.contains("teesimulatorrs") -> ModuleVariant.TEESIMULATOR_RS
        d.contains("trickystoreoss") -> ModuleVariant.TRICKY_STORE_OSS
        d.contains("trickystore") -> ModuleVariant.TRICKY_STORE
        moduleId == "teesimulator" || moduleId == "teesim" -> ModuleVariant.TEESIMULATOR
        else -> ModuleVariant.TRICKY_STORE
    }
}

private fun classifyOmkVariant(name: String?, description: String?, moduleId: String): ModuleVariant {
    val n = normalizeModuleText(name)
    val d = normalizeModuleText(description)
    return when {
        n.contains("custommykeymint") || n == "cmk" || d.contains("custommykeymint") -> ModuleVariant.CUSTOM_MY_KEYMINT
        n.contains("ohmykeymint") || n == "omk" || d.contains("ohmykeymint") -> ModuleVariant.OH_MY_KEYMINT
        moduleId == "oh_my_keymint" -> ModuleVariant.OH_MY_KEYMINT
        else -> ModuleVariant.UNKNOWN
    }
}

private fun pickTsPrimary(modules: List<KeyModuleRecord>, processes: List<String>): KeyModuleRecord? {
    val installed = modules.filter { it.installed }
    if (installed.isEmpty()) return null
    val pool = installed.filter { it.enabled }.ifEmpty { installed }
    val hasTrickyProcess = processes.any { it.startsWith("TrickyStore") }
    val hasTeeProcess = processes.any { it.startsWith("TEESimulator") || it.startsWith("teesim") }
    return when {
        hasTrickyProcess -> pool.firstOrNull {
            it.variant == ModuleVariant.TRICKY_STORE || it.variant == ModuleVariant.TRICKY_STORE_OSS
        } ?: pool.first()
        hasTeeProcess -> pool.firstOrNull {
            it.variant == ModuleVariant.ALWAYS_STRONG ||
                it.variant == ModuleVariant.TEESIMULATOR_RS ||
                it.variant == ModuleVariant.TEESIMULATOR
        } ?: pool.first()
        else -> pool.first()
    }
}

/**
 * Read-only detection of which module family is running, whether installs are complete, and
 * whether multiple modules are enabled at once.
 *
 * The shell script only collects facts: directory / module.prop / flags / properties for the
 * possible module ids, plus process evidence from /proc. Brand classification, install / enable /
 * running verdicts and fix advice all happen in [parseStatus], so they are unit-testable.
 *
 * Process detection avoids hardcoding a single name:
 * - comm prefixes `TrickyStore*`, `TEESimulator*`, `teesim*` belong to the TS family;
 * - `./daemon` variants are confirmed by exe / cwd under the tricky_store / teesimulator / teesim
 *   module directories;
 * - a fallback cmdline grep accepts `--nice-name=TrickyStore` and `org.matrix.teesim.App`
 *   (while skipping this script itself);
 * - OMK first checks comm=keymint* with exe under the module directory / `/data/adb/omk`, then the
 *   keymint-daemon.pid file, then cmdline; `daemon-injector` is not treated as keymint running.
 */
object ModuleLoadChecker {

    suspend fun check(root: RootInfo?): ModuleLoadStatus {
        val now = System.currentTimeMillis()
        if (root?.granted != true) {
            return ModuleLoadStatus(
                headline = tr("Status unknown"),
                detail = tr("Root permission not granted; cannot check whether the module is running."),
                checkedAt = now,
            )
        }
        return checkGranted(now)
    }

    /** Entry for callers that already confirmed Root, avoiding a duplicate Root check. */
    internal suspend fun checkGranted(now: Long = System.currentTimeMillis()): ModuleLoadStatus {
        // On some old devices / environments without pgrep the script runs extra /proc scans; allow 30s.
        val result = Shell.su(script(), timeoutMs = 30_000)
        if (!result.ok || result.truncated) {
            DiagLog.warn("module", tr("Failed to read module runtime state: {0} truncated={1}", result.brief(), result.truncated))
            return ModuleLoadStatus(
                headline = tr("Status unknown"),
                detail = if (result.truncated) {
                    tr("The output of the module state check was truncated; cannot determine the state.")
                } else {
                    tr("Failed to read module state: {0}", result.brief())
                },
                checkedAt = now,
            )
        }
        return parseStatus(result.out, now)
    }

    /** Pure parser: converts the script's `KEY|value` lines into a status (unit-testable without Root / Shell). */
    internal fun parseStatus(body: String, now: Long = System.currentTimeMillis()): ModuleLoadStatus {
        val lines = body.lineSequence()
            .map { it.trimEnd('\r') }
            .filter { it.contains('|') }
            .associate { line ->
                val name = line.substringBefore('|')
                name to line.substringAfter('|').trim()
            }

        fun flag(name: String): Boolean = lines[name] == "1"
        fun text(name: String): String? = lines[name]?.takeIf { it.isNotEmpty() }
        fun processList(name: String): List<String> = text(name)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            .orEmpty()

        val hasModuleBlocks = lines.keys.any {
            it.startsWith("MOD_TS_") || it.startsWith("MOD_TEE_") ||
                it.startsWith("MOD_TES_") || it.startsWith("MOD_OMK_")
        }

        fun record(prefix: String, id: String, family: ModuleFamily): KeyModuleRecord {
            val name = text("MOD_${prefix}_NAME")?.trim()?.takeIf { it.isNotEmpty() }
            val description = text("MOD_${prefix}_DESC")?.trim()?.takeIf { it.isNotEmpty() }
            val variant = when (family) {
                ModuleFamily.TRICKY_STORE -> classifyTsVariant(name, description, id)
                ModuleFamily.OH_MY_KEYMINT -> classifyOmkVariant(name, description, id)
            }
            return KeyModuleRecord(
                id = id,
                variant = variant,
                name = name,
                version = text("MOD_${prefix}_VERSION")?.trim()?.takeIf { it.isNotEmpty() },
                versionCode = text("MOD_${prefix}_VERSIONCODE")?.trim()?.takeIf { it.isNotEmpty() },
                description = description,
                activeDirExists = flag("MOD_${prefix}_DIR"),
                activePropFound = flag("MOD_${prefix}_PROP"),
                updateDirExists = flag("MOD_${prefix}_UPDATEDIR"),
                updatePropFound = flag("MOD_${prefix}_UPDATEPROP"),
                disabled = flag("MOD_${prefix}_DISABLED"),
                pendingRemove = flag("MOD_${prefix}_REMOVE"),
                updateFlag = flag("MOD_${prefix}_UPDATE"),
            )
        }

        val rawTsModules = if (hasModuleBlocks) {
            listOf(
                record("TS", "tricky_store", ModuleFamily.TRICKY_STORE),
                record("TEE", "teesimulator", ModuleFamily.TRICKY_STORE),
                record("TES", "teesim", ModuleFamily.TRICKY_STORE),
            )
        } else {
            emptyList()
        }
        val rawOmkModules = if (hasModuleBlocks) {
            listOf(record("OMK", "oh_my_keymint", ModuleFamily.OH_MY_KEYMINT))
        } else {
            emptyList()
        }
        val tsModules = rawTsModules.filter { it.installed }
        val omkModules = rawOmkModules.filter { it.installed }

        val tsProcesses = processList("TS_PROCESSES")
        val omkProcesses = processList("OMK_PROCESSES")
        val tsRunning = flag("TS_RUNNING")
        val omkRunning = flag("OMK_RUNNING")

        val tsInstalled: Boolean
        val tsEnabled: Boolean
        val tsResidualConfig: Boolean
        val omkInstalled: Boolean
        val omkEnabled: Boolean
        val tsIncomplete: Boolean
        val omkIncomplete: Boolean
        val tsDirPresent: Boolean
        val omkDirPresent: Boolean
        if (hasModuleBlocks) {
            tsInstalled = tsModules.isNotEmpty()
            tsEnabled = tsModules.any { it.enabled }
            tsResidualConfig = !tsInstalled && flag("TS_CONFIG")
            omkInstalled = omkModules.isNotEmpty()
            omkEnabled = omkModules.any { it.enabled }
            tsIncomplete = tsModules.any { it.incomplete }
            omkIncomplete = omkModules.any { it.incomplete }
            tsDirPresent = rawTsModules.any { it.activeDirExists || it.updateDirExists }
            omkDirPresent = rawOmkModules.any { it.activeDirExists || it.updateDirExists }
        } else {
            tsInstalled = flag("TS_INSTALLED")
            tsResidualConfig = !tsInstalled && flag("TS_CONFIG")
            tsEnabled = tsInstalled && !flag("TS_DISABLED") && !flag("TS_REMOVE")
            omkInstalled = flag("OMK_INSTALLED")
            omkEnabled = omkInstalled && !flag("OMK_DISABLED") && !flag("OMK_REMOVE")
            tsIncomplete = false
            omkIncomplete = false
            tsDirPresent = tsInstalled
            omkDirPresent = omkInstalled
        }

        val tsPrimary = if (hasModuleBlocks) pickTsPrimary(tsModules, tsProcesses) else null
        val omkPrimary = omkModules.firstOrNull()
        val tsVariant = if (hasModuleBlocks) {
            tsPrimary?.variant ?: when {
                tsProcesses.any { it.startsWith("TrickyStore") } -> ModuleVariant.TRICKY_STORE
                tsProcesses.any { it.startsWith("TEESimulator") || it.startsWith("teesim") } -> ModuleVariant.TEESIMULATOR
                tsInstalled || tsRunning -> ModuleVariant.TRICKY_STORE
                else -> ModuleVariant.UNKNOWN
            }
        } else {
            if (tsInstalled || tsRunning) ModuleVariant.TRICKY_STORE else ModuleVariant.UNKNOWN
        }
        val omkVariant = omkPrimary?.variant ?: when {
            omkInstalled || omkRunning -> ModuleVariant.OH_MY_KEYMINT
            else -> ModuleVariant.UNKNOWN
        }
        val tsLabel = tsVariant.displayName()
        val omkLabel = omkVariant.displayName()

        val pendingModules = buildList {
            if (hasModuleBlocks) {
                tsModules.filter { it.pendingUpdate }.forEach { add(it.displayName) }
                omkModules.filter { it.pendingUpdate }.forEach { add(it.displayName) }
            } else {
                if (flag("TS_UPDATE") || flag("TS_FLAG_UPDATE")) add("Tricky Store")
                if (flag("OMK_UPDATE") || flag("OMK_FLAG_UPDATE")) add("Oh My Keymint")
            }
        }.distinct()
        val pendingReboot = pendingModules.isNotEmpty()
        val conflict = tsRunning && omkRunning
        val tsMultipleEnabled = tsModules.count { it.enabled } > 1
        val tsMultipleInstalled = tsModules.count { it.installed } > 1

        val headline: String
        val detail: String
        when {
            conflict -> {
                headline = tr("Running conflict")
                detail = tr("{0} and {1} are running at the same time; keep only one and reboot.", tsLabel, omkLabel)
            }
            tsRunning -> {
                headline = tr("Running")
                val process = tsProcesses.firstOrNull() ?: tsLabel
                detail = when {
                    !tsEnabled -> tr("Detected a {0} process, but no enabled {1} module. Reboot to clear any leftover process.", process, tsLabel)
                    tsMultipleEnabled -> tr("Detected {0} enabled TS-family modules. Keep only one and reboot.", tsModules.count { it.enabled })
                    omkEnabled -> tr("{0} is taking over the keystore service; {1} is also enabled. Keep only one and reboot.", tsLabel, omkLabel)
                    tsMultipleInstalled -> tr("Multiple TS-family modules detected (such as {0}). Keep only one and reboot.", tsLabel)
                    else -> tr("{0} is taking over the keystore service.", tsLabel)
                }
            }
            omkRunning -> {
                headline = tr("Running")
                val process = omkProcesses.firstOrNull() ?: omkLabel
                detail = when {
                    !omkEnabled -> tr("Detected a {0} process, but no enabled {1} module. Reboot to clear any leftover process.", process, omkLabel)
                    tsEnabled -> tr("{0} is taking over the keystore service; {1} is also enabled. Keep only one and reboot.", omkLabel, tsLabel)
                    else -> tr("{0} is taking over the keystore service.", omkLabel)
                }
            }
            !tsInstalled && !omkInstalled -> {
                headline = tr("Not installed")
                detail = tr("No Tricky Store / TEESimulator or Oh My Keymint module found.")
            }
            (tsIncomplete || omkIncomplete) && !tsEnabled && !omkEnabled -> {
                headline = tr("Incomplete install")
                detail = tr("A module directory exists but has no valid module.prop, so installation cannot be confirmed. Reinstall it or remove the leftover directory.")
            }
            !tsEnabled && (!omkInstalled || !omkEnabled) -> {
                headline = tr("Disabled")
                detail = tr("The installed module is marked disabled or pending removal and will not take effect.")
            }
            else -> {
                headline = tr("Not running")
                detail = when {
                    tsEnabled && omkEnabled ->
                        tr("Both {0} and {1} are enabled, but no running keystore service was detected. Keep only one and reboot.", tsLabel, omkLabel)
                    tsMultipleEnabled -> tr("Detected {0} enabled TS-family modules. Keep only one and reboot.", tsModules.count { it.enabled })
                    tsEnabled -> tr("{0} is enabled, but no running keystore service was detected. Try rebooting.", tsLabel)
                    omkEnabled -> tr("{0} is enabled, but no running keymint daemon was detected. Try rebooting and confirm the module is enabled.", omkLabel)
                    tsIncomplete || omkIncomplete ->
                        tr("A module directory exists but has no valid module.prop, and no running keystore service was detected. Reinstall it or remove the leftover directory.")
                    else -> tr("The module is installed, but no running keystore service was detected; try rebooting the device.")
                }
            }
        }

        DiagLog.info(
            "module",
            tr(
                "TS(installed={0} enabled={1} running={2}) OMK(installed={3} enabled={4} running={5}) conflict={6} pendingReboot={7}",
                tsInstalled, tsEnabled, tsRunning, omkInstalled, omkEnabled, omkRunning, conflict, pendingReboot,
            ),
        )

        return ModuleLoadStatus(
            tsInstalled = tsInstalled,
            tsEnabled = tsEnabled,
            tsRunning = tsRunning,
            tsVersion = if (hasModuleBlocks) tsPrimary?.version else text("TS_VERSION"),
            tsResidualConfig = tsResidualConfig,
            omkInstalled = omkInstalled,
            omkEnabled = omkEnabled,
            omkRunning = omkRunning,
            omkVersion = if (hasModuleBlocks) omkPrimary?.version else text("OMK_VERSION"),
            pendingReboot = pendingReboot,
            pendingModules = pendingModules,
            conflict = conflict,
            headline = headline,
            detail = detail,
            checkedAt = now,
            tsModules = tsModules,
            omkModules = omkModules,
            tsVariant = tsVariant,
            omkVariant = omkVariant,
            tsPrimary = tsPrimary,
            omkPrimary = omkPrimary,
            tsDirPresent = tsDirPresent,
            omkDirPresent = omkDirPresent,
            tsIncomplete = tsIncomplete,
            omkIncomplete = omkIncomplete,
            tsRunningProcesses = tsProcesses,
            omkRunningProcesses = omkProcesses,
        )
    }

    internal fun script(): String = """
        TS1=/data/adb/modules/tricky_store
        TS2=/data/adb/modules/teesimulator
        TS3=/data/adb/modules/teesim
        OMK1=/data/adb/modules/oh_my_keymint
        if [ -d /data/adb/tricky_store ]; then echo "TS_CONFIG|1"; else echo "TS_CONFIG|0"; fi
        for spec in "TS:tricky_store" "TEE:teesimulator" "TES:teesim" "OMK:oh_my_keymint"; do
          P=§{spec%%:*}
          ID=§{spec#*:}
          D=/data/adb/modules/§ID
          U=/data/adb/modules_update/§ID
          A=""
          B=""
          if [ -d "§D" ]; then echo "MOD_§{P}_DIR|1"; else echo "MOD_§{P}_DIR|0"; fi
          if [ -d "§U" ]; then echo "MOD_§{P}_UPDATEDIR|1"; else echo "MOD_§{P}_UPDATEDIR|0"; fi
          if [ -f "§D/module.prop" ]; then A="§D/module.prop"; echo "MOD_§{P}_PROP|1"; else echo "MOD_§{P}_PROP|0"; fi
          if [ -f "§U/module.prop" ]; then B="§U/module.prop"; echo "MOD_§{P}_UPDATEPROP|1"; else echo "MOD_§{P}_UPDATEPROP|0"; fi
          if [ -f "§D/disable" ]; then echo "MOD_§{P}_DISABLED|1"; else echo "MOD_§{P}_DISABLED|0"; fi
          if [ -f "§D/remove" ]; then echo "MOD_§{P}_REMOVE|1"; else echo "MOD_§{P}_REMOVE|0"; fi
          if [ -f "§D/update" ]; then echo "MOD_§{P}_UPDATE|1"; else echo "MOD_§{P}_UPDATE|0"; fi
          V="§A"
          if [ -z "§V" ]; then V="§B"; fi
          for key in name version versionCode description; do
            VAL=""
            if [ -n "§V" ]; then
              while IFS='=' read -r k v; do
                if [ "§k" = "§key" ]; then VAL="§v"; break; fi
              done < "§V"
            fi
            case "§key" in
              name) echo "MOD_§{P}_NAME|§VAL";;
              version) echo "MOD_§{P}_VERSION|§VAL";;
              versionCode) echo "MOD_§{P}_VERSIONCODE|§VAL";;
              description) echo "MOD_§{P}_DESC|§VAL";;
            esac
          done
        done
        TS_R=0
        TS_NAMES=""
        add_ts() {
          TS_R=1
          case ",§TS_NAMES," in
            *",§1,"*) ;;
            *) if [ -z "§TS_NAMES" ]; then TS_NAMES="§1"; else TS_NAMES="§TS_NAMES,§1"; fi;;
          esac
        }
        for f in /proc/[0-9]*/comm; do
          IFS= read -r c 2>/dev/null < "§f" || continue
          case "§c" in
            TrickyStore*|TEESimulator*|teesim*) add_ts "§c";;
            daemon)
              p=§{f#/proc/}; p=§{p%/comm}
              exe=§(readlink "/proc/§p/exe" 2>/dev/null)
              case "§exe" in "§TS1/"*|"§TS2/"*|"§TS3/"*) add_ts "§c";; esac
              cwd=§(readlink "/proc/§p/cwd" 2>/dev/null)
              if [ "§cwd" = "§TS1" ] || [ "§cwd" = "§TS2" ] || [ "§cwd" = "§TS3" ]; then add_ts "§c"; fi;;
          esac
        done
        if [ "§TS_R" = 0 ]; then
          for f in §(printf '%s\n' 'nice-name=TrickyStore' 'org\.matrix\.teesim\.App' | grep -a -l -f - /proc/[0-9]*/cmdline 2>/dev/null); do
            c=§(tr '\0' ' ' < "§f" 2>/dev/null)
            case "§c" in
              *CHECK_END*) continue;;
              *nice-name=TrickyStore*) add_ts "TrickyStore"; break;;
              *org.matrix.teesim.App*) add_ts "teesim"; break;;
            esac
          done
        fi
        echo "TS_RUNNING|§TS_R"
        echo "TS_PROCESSES|§TS_NAMES"
        OMK_R=0
        OMK_NAMES=""
        add_omk() {
          OMK_R=1
          case ",§OMK_NAMES," in
            *",§1,"*) ;;
            *) if [ -z "§OMK_NAMES" ]; then OMK_NAMES="§1"; else OMK_NAMES="§OMK_NAMES,§1"; fi;;
          esac
        }
        for f in /proc/[0-9]*/comm; do
          IFS= read -r c 2>/dev/null < "§f" || continue
          case "§c" in
            keymint*) ;;
            *) continue;;
          esac
          p=§{f#/proc/}; p=§{p%/comm}
          exe=§(readlink "/proc/§p/exe" 2>/dev/null)
          case "§exe" in
            "§OMK1/"*|/data/adb/omk/*) add_omk "§c";;
          esac
        done
        if [ "§OMK_R" = 0 ] && [ -f /data/adb/omk/keymint-daemon.pid ]; then
          p=§(cat /data/adb/omk/keymint-daemon.pid 2>/dev/null)
          case "§p" in ''|*[!0-9]*) p="";; esac
          if [ -n "§p" ] && kill -0 "§p" 2>/dev/null; then
            cmd=§(tr '\0' ' ' 2>/dev/null < "/proc/§p/cmdline")
            exe=§(readlink "/proc/§p/exe" 2>/dev/null)
            case "§cmd" in
              *CHECK_END*) ;;
              *"§OMK1/daemon "*|*"§OMK1/keymint "*|*"/omk/keymint "*) add_omk "keymint";;
            esac
            case "§exe" in
              "§OMK1/"*|/data/adb/omk/*) add_omk "keymint";;
            esac
          fi
        fi
        if [ "§OMK_R" = 0 ]; then
          for f in §(printf '%s\n' 'keymint' 'oh_my_keymint' '/data/adb/omk/' | grep -a -l -f - /proc/[0-9]*/cmdline 2>/dev/null); do
            c=§(tr '\0' ' ' < "§f" 2>/dev/null)
            case "§c" in
              *CHECK_END*) continue;;
              *"§OMK1/daemon "*|*"§OMK1/"*"/keymint "*|*"/omk/keymint "*) add_omk "keymint"; break;;
            esac
          done
        fi
        echo "OMK_RUNNING|§OMK_R"
        echo "OMK_PROCESSES|§OMK_NAMES"
        echo "CHECK_END|1"
    """.trimIndent().replace('§', '\u0024')
}
