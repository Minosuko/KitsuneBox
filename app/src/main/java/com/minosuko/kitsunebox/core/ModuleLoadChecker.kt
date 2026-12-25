package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.i18n.tr

/**
 * Result of one module runtime check.
 *
 * The goal is "which module is currently taking over the keystore service":
 * - Tricky Store family: the daemon process is named `TrickyStore` (classic), `TrickyStoreOSS`
 *   (Tricky Store OSS) or `TEESimulator` (TEESimulator / TEESimulator-RS), all started through
 *   `app_process --nice-name=<name>`; OSS variants may instead start `./daemon "$MODDIR"`
 *   (process name `daemon`, exe/cwd inside the module directory)
 * - Oh My Keymint: the keymint daemon referenced by `/data/adb/omk/keymint-daemon.pid` is alive and its cmdline matches
 *   (the wrapper script `oh_my_keymint/daemon` or the keymint binary itself, whose paths vary by version)
 *
 * Only one backend should run; if both the Tricky Store family and OMK are detected it is a [conflict].
 */
data class ModuleLoadStatus(
    val tsInstalled: Boolean = false,
    val tsEnabled: Boolean = true,
    val tsRunning: Boolean = false,
    /** Module display name from module.prop, e.g. `Tricky Store OSS` or `TEESimulator-RS`. */
    val tsName: String? = null,
    val tsVersion: String? = null,
    /** Module not installed, but a leftover /data/adb/tricky_store config directory remains. */
    val tsResidualConfig: Boolean = false,
    val omkInstalled: Boolean = false,
    val omkEnabled: Boolean = true,
    val omkRunning: Boolean = false,
    val omkVersion: String? = null,
    /** Whether there is a genuinely pending module update (module.prop in the update directory, or an update marker in the module directory). */
    val pendingReboot: Boolean = false,
    val pendingModules: List<String> = emptyList(),
    val conflict: Boolean = false,
    /** Short verdict: running / conflict / not running / disabled / not installed / unknown. */
    val headline: String,
    /** One-sentence human explanation. */
    val detail: String,
    val checkedAt: Long,
)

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

/**
 * Read-only check of who is running: Tricky Store or Oh My Keymint.
 *
 * The old implementation treated "the /data/adb/modules_update/<id> directory exists" as a pending
 * reboot; empty leftover directories from the module manager could leave the state stuck on
 * "pending reboot", and writing an OMK keybox always reported pending reboot. This version looks at
 * the actual running processes, with pending reboot kept only as an extra note (and only when a
 * module.prop / update marker really exists).
 *
 * Process detection avoids hardcoding a single name:
 * - official Tricky Store is considered running when comm starts with `TrickyStore`;
 * - variants started as `./daemon` (e.g. TrickyStoreOSS / TEESimulator) are confirmed by exe/cwd
 *   falling inside the tricky_store module directory;
 * - Oh My Keymint first checks the pid file, then also accepts daemon wrapper scripts and the
 *   keymint binary across several paths;
 * - when pgrep is missing or fails, fall back to scanning every /proc cmdline (the built-in comm
 *   scan already covers common cases, the heavy path is only a fallback).
 */
object ModuleLoadChecker {

    private const val OMK_DIR = "/data/adb/modules/oh_my_keymint"
    private const val OMK_UPDATE_DIR = "/data/adb/modules_update/oh_my_keymint"

    suspend fun check(root: RootInfo?): ModuleLoadStatus {
        val now = System.currentTimeMillis()
        if (root?.granted != true) {
            return ModuleLoadStatus(
                headline = tr("Status unknown"),
                detail = tr("Root permission not granted; cannot check whether the module is running."),
                checkedAt = now,
            )
        }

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

        val tsInstalled = flag("TS_INSTALLED")
        val tsResidualConfig = !tsInstalled && flag("TS_CONFIG")
        val tsEnabled = tsInstalled && !flag("TS_DISABLED") && !flag("TS_REMOVE")
        val tsRunning = flag("TS_RUNNING")
        val tsName = text("TS_NAME")
        val tsLabel = tsName ?: "Tricky Store"
        val omkInstalled = flag("OMK_INSTALLED")
        val omkEnabled = omkInstalled && !flag("OMK_DISABLED") && !flag("OMK_REMOVE")
        val omkRunning = flag("OMK_RUNNING")

        val pendingModules = buildList {
            if (flag("TS_UPDATE") || flag("TS_FLAG_UPDATE")) add(tsLabel)
            if (flag("OMK_UPDATE") || flag("OMK_FLAG_UPDATE")) add("Oh My Keymint")
        }
        val pendingReboot = pendingModules.isNotEmpty()
        val conflict = tsRunning && omkRunning

        val headline: String
        val detail: String
        when {
            conflict -> {
                headline = tr("Running conflict")
                detail = if (tsName != null) {
                    tr("{0} and Oh My Keymint are running at the same time; keep only one and reboot.", tsLabel)
                } else {
                    tr("Tricky Store and Oh My Keymint are running at the same time; keep only one and reboot.")
                }
            }
            tsRunning -> {
                headline = tr("Running")
                detail = if (tsName != null) {
                    tr("{0} is taking over the keystore service.", tsLabel)
                } else {
                    tr("Tricky Store is taking over the keystore service.")
                }
            }
            omkRunning -> {
                headline = tr("Running")
                detail = tr("Oh My Keymint is taking over the keystore service.")
            }
            !tsInstalled && !omkInstalled -> {
                headline = tr("Not installed")
                detail = tr("No Tricky Store / TEESimulator or Oh My Keymint module found.")
            }
            !tsEnabled && (!omkInstalled || !omkEnabled) -> {
                headline = tr("Disabled")
                detail = tr("The installed module is marked disabled or pending removal and will not take effect.")
            }
            else -> {
                headline = tr("Not running")
                detail = tr("The module is installed, but no running keystore service was detected; try rebooting the device.")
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
            tsName = tsName,
            tsVersion = text("TS_VERSION"),
            tsResidualConfig = tsResidualConfig,
            omkInstalled = omkInstalled,
            omkEnabled = omkEnabled,
            omkRunning = omkRunning,
            omkVersion = text("OMK_VERSION"),
            pendingReboot = pendingReboot,
            pendingModules = pendingModules,
            conflict = conflict,
            headline = headline,
            detail = detail,
            checkedAt = now,
        )
    }

    private fun script(): String = """
        S=
        for d in /data/adb/modules/tricky_store /data/adb/modules/teesimulator /data/adb/modules/teesim; do
          if [ -d "${'$'}d" ]; then S="${'$'}d"; break; fi
        done
        U=
        for d in /data/adb/modules_update/tricky_store /data/adb/modules_update/teesimulator /data/adb/modules_update/teesim; do
          if [ -d "${'$'}d" ]; then U="${'$'}d"; break; fi
        done
        if [ -n "${'$'}S" ] || { [ -n "${'$'}U" ] && [ -f "${'$'}U/module.prop" ]; }; then echo "TS_INSTALLED|1"; else echo "TS_INSTALLED|0"; fi
        if [ -d /data/adb/tricky_store ]; then echo "TS_CONFIG|1"; else echo "TS_CONFIG|0"; fi
        if [ -n "${'$'}S" ] && [ -f "${'$'}S/disable" ]; then echo "TS_DISABLED|1"; else echo "TS_DISABLED|0"; fi
        if [ -n "${'$'}S" ] && [ -f "${'$'}S/remove" ]; then echo "TS_REMOVE|1"; else echo "TS_REMOVE|0"; fi
        if [ -n "${'$'}U" ] && [ -f "${'$'}U/module.prop" ]; then echo "TS_UPDATE|1"; else echo "TS_UPDATE|0"; fi
        if [ -n "${'$'}S" ] && [ -f "${'$'}S/update" ]; then echo "TS_FLAG_UPDATE|1"; else echo "TS_FLAG_UPDATE|0"; fi
        me=${'$'}${'$'}
        TS_R=0
        for f in /proc/[0-9]*/comm; do
          IFS= read -r c < "${'$'}f" 2>/dev/null
          case "${'$'}c" in TrickyStore*|TEESimulator*) TS_R=1; break;; esac
        done
        if [ "${'$'}TS_R" = 0 ] && [ -n "${'$'}S" ]; then
          for f in /proc/[0-9]*/comm; do
            IFS= read -r c < "${'$'}f" 2>/dev/null
            [ "${'$'}c" = "daemon" ] || continue
            p=${'$'}{f#/proc/}; p=${'$'}{p%/comm}
            exe=${'$'}(readlink "/proc/${'$'}p/exe" 2>/dev/null)
            case "${'$'}exe" in "${'$'}S/"*) TS_R=1; break;; esac
            cwd=${'$'}(readlink "/proc/${'$'}p/cwd" 2>/dev/null)
            if [ "${'$'}cwd" = "${'$'}S" ]; then TS_R=1; break; fi
          done
        fi
        if [ "${'$'}TS_R" = 0 ]; then
          if command -v pgrep >/dev/null 2>&1; then
            for p in ${'$'}(pgrep -f 'nice-name=TrickyStore' 2>/dev/null) ${'$'}(pgrep -f 'nice-name=TEESimulator' 2>/dev/null); do
              [ "${'$'}p" = "${'$'}${'$'}" ] && continue
              c=${'$'}(tr '\0' ' ' < "/proc/${'$'}p/cmdline" 2>/dev/null)
              case "${'$'}c" in *CHECK_END*) continue;; *nice-name=TrickyStore*|*nice-name=TEESimulator*) TS_R=1; break;; esac
            done
            if [ "${'$'}TS_R" = 0 ]; then
              for p in ${'$'}(pgrep -f 'daemon .*tricky_store' 2>/dev/null) ${'$'}(pgrep -f 'daemon .*teesimulator' 2>/dev/null); do
                [ "${'$'}p" = "${'$'}${'$'}" ] && continue
                c=${'$'}(tr '\0' ' ' < "/proc/${'$'}p/cmdline" 2>/dev/null)
                case "${'$'}c" in *CHECK_END*) continue;; *daemon*tricky_store*|*daemon*teesimulator*) TS_R=1; break;; esac
              done
            fi
          else
            for f in /proc/[0-9]*/cmdline; do
              pid=${'$'}{f#/proc/}; pid=${'$'}{pid%/cmdline}
              [ "${'$'}pid" = "${'$'}me" ] && continue
              c=${'$'}(tr '\0' ' ' < "${'$'}f" 2>/dev/null)
              case "${'$'}c" in *CHECK_END*) continue;; *nice-name=TrickyStore*|*nice-name=TrickyStoreOSS*|*nice-name=TEESimulator*|*tricky_store/daemon*|*teesimulator/daemon*) TS_R=1; break;; esac
            done
          fi
        fi
        echo "TS_RUNNING|${'$'}TS_R"
        V=""
        if [ -n "${'$'}S" ] && [ -f "${'$'}S/module.prop" ]; then V="${'$'}S/module.prop"; fi
        if [ -z "${'$'}V" ] && [ -n "${'$'}U" ] && [ -f "${'$'}U/module.prop" ]; then V="${'$'}U/module.prop"; fi
        if [ -n "${'$'}V" ]; then
          sed -n 's/^name=//p' "${'$'}V" | head -n 1 | sed 's/^/TS_NAME|/'
          sed -n 's/^version=//p' "${'$'}V" | head -n 1 | sed 's/^/TS_VERSION|/'
        else
          echo "TS_NAME|"
          echo "TS_VERSION|"
        fi
        O=${OMK_DIR}
        W=${OMK_UPDATE_DIR}
        if [ -d "${'$'}O" ] || [ -f "${'$'}W/module.prop" ]; then echo "OMK_INSTALLED|1"; else echo "OMK_INSTALLED|0"; fi
        [ -f "${'$'}O/disable" ] && echo "OMK_DISABLED|1" || echo "OMK_DISABLED|0"
        [ -f "${'$'}O/remove" ] && echo "OMK_REMOVE|1" || echo "OMK_REMOVE|0"
        [ -f "${'$'}W/module.prop" ] && echo "OMK_UPDATE|1" || echo "OMK_UPDATE|0"
        [ -f "${'$'}O/update" ] && echo "OMK_FLAG_UPDATE|1" || echo "OMK_FLAG_UPDATE|0"
        OMK_R=0
        if [ -f /data/adb/omk/keymint-daemon.pid ]; then
          p=${'$'}(cat /data/adb/omk/keymint-daemon.pid 2>/dev/null)
          case "${'$'}p" in ''|*[!0-9]*) p="";; esac
          if [ -n "${'$'}p" ] && kill -0 "${'$'}p" 2>/dev/null; then
            c=${'$'}(tr '\0' ' ' < "/proc/${'$'}p/cmdline" 2>/dev/null)
            case "${'$'}c" in
              *CHECK_END*) ;;
              *oh_my_keymint/daemon*|*oh_my_keymint/keymint*|*omk/keymint*) OMK_R=1;;
            esac
          fi
        fi
        if [ "${'$'}OMK_R" = 0 ]; then
          for f in /proc/[0-9]*/comm; do
            IFS= read -r c < "${'$'}f" 2>/dev/null
            [ "${'$'}c" = "keymint" ] || continue
            p=${'$'}{f#/proc/}; p=${'$'}{p%/comm}
            exe=${'$'}(readlink "/proc/${'$'}p/exe" 2>/dev/null)
            case "${'$'}exe" in *oh_my_keymint/*|*/omk/*) OMK_R=1; break;; esac
          done
        fi
        if [ "${'$'}OMK_R" = 0 ]; then
          if command -v pgrep >/dev/null 2>&1; then
            for p in ${'$'}(pgrep -f 'oh_my_keymint/daemon' 2>/dev/null); do
              [ "${'$'}p" = "${'$'}${'$'}" ] && continue
              c=${'$'}(tr '\0' ' ' < "/proc/${'$'}p/cmdline" 2>/dev/null)
              case "${'$'}c" in *CHECK_END*) continue;; *oh_my_keymint/daemon*) OMK_R=1; break;; esac
            done
            if [ "${'$'}OMK_R" = 0 ]; then
              for p in ${'$'}(pgrep -f 'omk/keymint' 2>/dev/null); do
                [ "${'$'}p" = "${'$'}${'$'}" ] && continue
                c=${'$'}(tr '\0' ' ' < "/proc/${'$'}p/cmdline" 2>/dev/null)
                case "${'$'}c" in *CHECK_END*) continue;; *omk/keymint*) OMK_R=1; break;; esac
              done
            fi
          else
            for f in /proc/[0-9]*/cmdline; do
              pid=${'$'}{f#/proc/}; pid=${'$'}{pid%/cmdline}
              [ "${'$'}pid" = "${'$'}me" ] && continue
              c=${'$'}(tr '\0' ' ' < "${'$'}f" 2>/dev/null)
              case "${'$'}c" in *CHECK_END*) continue;; *oh_my_keymint/daemon*|*oh_my_keymint/keymint*|*omk/keymint*) OMK_R=1; break;; esac
            done
          fi
        fi
        echo "OMK_RUNNING|${'$'}OMK_R"
        V=""
        if [ -f "${'$'}O/module.prop" ]; then V="${'$'}O/module.prop"; fi
        if [ -z "${'$'}V" ] && [ -f "${'$'}W/module.prop" ]; then V="${'$'}W/module.prop"; fi
        if [ -n "${'$'}V" ]; then
          sed -n 's/^version=//p' "${'$'}V" | head -n 1 | sed 's/^/OMK_VERSION|/'
        else
          echo "OMK_VERSION|"
        fi
        echo "CHECK_END|1"
    """.trimIndent()
}
