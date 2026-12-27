package com.minosuko.kitsunebox.core

import android.os.Build
import com.minosuko.kitsunebox.i18n.tr

data class RootInfo(
    val granted: Boolean,
    val uid: String?,
    val suPath: String?,
    val manager: String,
    val managerDetail: String?,
    val selinux: String?,
    val androidVersion: String,
    val deviceModel: String,
    val message: String?,
)

object RootChecker {

    suspend fun detect(): RootInfo {
        val android = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

        val suPath = Shell.exec(arrayOf("sh", "-c", "command -v su"), 3_000)
            .let { if (it.ok) it.out.trim().lineSequence().firstOrNull().orEmpty() else "" }
            .ifBlank { null }

        val idResult = try {
            // Without a su binary the call fails instantly; when it exists the user may need time to
            // tap "allow" in the root manager, so keep the longer timeout only for that case.
            // Combine id, root-manager directories, scanning daemons and SELinux into one su call:
            // refreshing Home previously ran a second su session serially for the same data.
            Shell.su(
                """
                id
                for d in /data/adb/magisk /data/adb/ksu /data/adb/ap /data/adb/apd /data/adb/ksud; do
                  [ -e "${'$'}d" ] && echo "DIR:${'$'}d"
                done
                [ -n "${'$'}(pidof apd 2>/dev/null)" ] && echo "PROC:apd"
                [ -n "${'$'}(pidof ksud 2>/dev/null)" ] && echo "PROC:ksud"
                [ -n "${'$'}(pidof magiskd 2>/dev/null)" ] && echo "PROC:magiskd"
                echo "SELINUX:${'$'}(getenforce 2>/dev/null)"
                """.trimIndent(),
                timeoutMs = if (suPath == null) 6_000 else 25_000,
            )
        } catch (t: Throwable) {
            ShellResult(-2, "", t.message ?: tr("Failed to invoke su"))
        }

        val granted = idResult.ok && idResult.out.contains("uid=0")
        val uid = Regex("uid=(\\d+)\\(([^)]*)\\)").find(idResult.out)?.value

        if (!granted) {
            DiagLog.warn("root", tr("Root not authorized: {0}", idResult.brief()))
            val missingSu = suPath == null && (
                idResult.err.contains("No such file", ignoreCase = true) ||
                    idResult.err.contains("error=2") ||
                    idResult.code == -2
                )
            val reason = when {
                idResult.timedOut -> tr("Authorization timed out. Allow it in your Root manager and check again")
                missingSu -> tr("su not found; the device may not be rooted or not yet authorized")
                suPath == null -> tr("su command not found; the device may not be rooted.")
                else -> tr("su denied (exit code {0}); allow it in your Root manager", idResult.code)
            }
            return RootInfo(
                granted = false,
                uid = uid,
                suPath = suPath,
                manager = tr("Unknown"),
                managerDetail = null,
                selinux = null,
                androidVersion = android,
                deviceModel = model,
                message = reason,
            )
        }

        val dirs = idResult.out.lineSequence().filter { it.startsWith("DIR:") }.map { it.removePrefix("DIR:") }.toList()
        val procs = idResult.out.lineSequence().filter { it.startsWith("PROC:") }.map { it.removePrefix("PROC:") }.toList()
        val selinux = idResult.out.lineSequence().firstOrNull { it.startsWith("SELINUX:") }
            ?.removePrefix("SELINUX:")?.trim()?.ifBlank { null }

        // Detect the manager by the *running daemon* first (apd / ksud / magiskd): that is the definitive
        // evidence of the active manager. This avoids misreading leftover or compatibility directories —
        // notably APatch leaves a /data/adb/ksu directory for KernelSU modules, which used to make an
        // APatch device report as KernelSU. Only fall back to exact daemon paths / data dirs afterwards.
        val manager = when {
            "apd" in procs -> "APatch"
            "ksud" in procs -> "KernelSU"
            "magiskd" in procs -> "Magisk"
            dirs.any { it == "/data/adb/apd" } -> "APatch"
            dirs.any { it == "/data/adb/ksud" } -> "KernelSU"
            dirs.any { it == "/data/adb/magisk" } -> "Magisk"
            dirs.any { it == "/data/adb/ap" } -> "APatch"
            dirs.any { it == "/data/adb/ksu" } -> "KernelSU"
            else -> tr("Other / Unknown")
        }
        val detail = dirs.joinToString("\n").ifBlank { null }

        DiagLog.info("root", tr("Root authorized: uid={0} manager={1} selinux={2}", uid, manager, selinux))
        return RootInfo(
            granted = true,
            uid = uid,
            suPath = suPath ?: "/system/bin/su",
            manager = manager,
            managerDetail = detail,
            selinux = selinux,
            androidVersion = android,
            deviceModel = model,
            message = null,
        )
    }
}
