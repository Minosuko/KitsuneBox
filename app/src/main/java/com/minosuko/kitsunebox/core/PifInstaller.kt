package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PifWriteResult(
    val success: Boolean,
    val title: String,
    val detail: String,
    val path: String,
    val backupPath: String?,
    val sha256: String?,
)

/**
 * Writes a `pif.prop` / `pif.json` with the same backup-first, verify-after discipline as
 * [KeyboxInstaller]. PIF configuration files are root:root 644 inside a module directory, so a
 * failed write never leaves a half-written file behind for the zygisk module to read at boot.
 */
object PifInstaller {

    private val stampFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    suspend fun write(
        path: String,
        text: String,
        onProgress: suspend (InstallProgress) -> Unit,
    ): PifWriteResult {
        if (!PifScanner.isAllowedPath(path)) {
            return failure(path, tr("Refusing to write {0}: choose a pif.prop / pif.json under /data/adb", path))
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        val sha = KeyboxMeta.sha256Hex(bytes)

        onProgress(InstallProgress(tr("Checking Root permission"), 0.05f))
        val rootCheck = Shell.su("id")
        if (!rootCheck.ok || !rootCheck.out.contains("uid=0")) {
            return failure(path, tr("Cannot write as root: {0}", rootCheck.brief()), sha)
        }

        val dir = path.substringBeforeLast('/')
        onProgress(InstallProgress(tr("Preparing target directory"), 0.12f))
        val prepare = Shell.su(
            "[ -d ${shQuote(dir)} ] || { mkdir -p ${shQuote(dir)} && chmod 755 ${shQuote(dir)}; } && echo OK",
        )
        if (!prepare.ok || !prepare.out.contains("OK")) {
            return failure(path, tr("mkdir failed: {0}", prepare.brief()), sha)
        }

        val exists = Shell.su("[ -f ${shQuote(path)} ] && echo YES || echo NO").out.contains("YES")
        var backupPath: String? = null

        if (exists) {
            onProgress(InstallProgress(tr("Backing up original file"), 0.3f))
            val stamp = synchronized(stampFormat) { stampFormat.format(Date()) }
            val backup = "$path.bak.$stamp"
            val originalHash = contentHash(path)
            val backupResult = Shell.su("cp -p ${shQuote(path)} ${shQuote(backup)} && echo OK")
            val backupHash = contentHash(backup)
            if (!backupResult.ok || !backupResult.out.contains("OK") ||
                originalHash == null || backupHash == null || backupHash != originalHash
            ) {
                return failure(
                    path,
                    tr(
                        "Cannot create or verify backup {0} (original {1} / backup {2}). The original file was not modified.",
                        backup,
                        originalHash?.take(12) ?: "?",
                        backupHash?.take(12) ?: "?",
                    ),
                    sha,
                )
            }
            backupPath = backup
        }

        val temp = "$path.tmp"
        onProgress(InstallProgress(tr("Writing new configuration"), 0.58f))
        val write = Shell.suWrite(temp, bytes)
        if (!write.ok) {
            Shell.su("rm -f ${shQuote(temp)}")
            restore(backupPath, path)
            return failure(path, tr("Failed to write temporary file: {0}\n{1}", write.brief(), restoreNote(backupPath)), sha, backupPath)
        }

        onProgress(InstallProgress(tr("Replacing target file"), 0.82f))
        // PIF reads the file as root (zygisk companion runs as root), so root:root 644 is enough.
        val move = Shell.su(
            "chmod 644 ${shQuote(temp)} && chown 0:0 ${shQuote(temp)} && " +
                "mv -f ${shQuote(temp)} ${shQuote(path)} && " +
                "{ restorecon ${shQuote(path)} 2>/dev/null || true; } && echo OK",
        )
        if (!move.ok || !move.out.contains("OK")) {
            Shell.su("rm -f ${shQuote(temp)}")
            restore(backupPath, path)
            return failure(path, tr("mv/chmod failed: {0}\n{1}", move.brief(), restoreNote(backupPath)), sha, backupPath)
        }

        onProgress(InstallProgress(tr("Verifying write result"), 0.94f))
        val remoteHash = contentHash(path)
        val sizeOut = Shell.su(
            "wc -c < ${shQuote(path)} 2>/dev/null || stat -c %s ${shQuote(path)} 2>/dev/null",
        ).out
        val size = sizeOut.lineSequence().mapNotNull { it.trim().toLongOrNull() }.firstOrNull()
        val shaKnown = remoteHash != null && remoteHash.length == 64
        val verified = if (shaKnown) remoteHash.equals(sha, ignoreCase = true) else size == bytes.size.toLong()
        if (!verified) {
            restore(backupPath, path)
            val reason = when {
                shaKnown -> tr("SHA-256 mismatch (device {0} / local {1})", remoteHash, sha)
                size != null -> tr("Size mismatch (device {0}B / local {1}B)", size, bytes.size)
                else -> tr("Neither sha256sum nor stat worked; refusing to trust the write")
            }
            return failure(path, "$reason\n${restoreNote(backupPath)}", sha, backupPath)
        }

        onProgress(InstallProgress(tr("Done"), 1f))
        DiagLog.info("pif", tr("Configuration written: {0} sha256={1} backup={2}", path, sha, backupPath ?: "-"))
        return PifWriteResult(
            success = true,
            title = tr("Saved {0}", path.substringAfterLast('/')),
            detail = buildString {
                appendLine(tr("Target: {0}", path))
                appendLine(if (backupPath != null) tr("Backup: {0}", backupPath) else tr("Backup: original file does not exist; no backup"))
                append(tr("PIF reads this file when Google Play services starts; KitsuneBox restarts it automatically after saving."))
            },
            path = path,
            backupPath = backupPath,
            sha256 = sha,
        )
    }

    private fun failure(path: String, detail: String, sha: String? = null, backupPath: String? = null) =
        PifWriteResult(
            success = false,
            title = tr("Could not save the configuration"),
            detail = detail,
            path = path,
            backupPath = backupPath,
            sha256 = sha,
        )

    private suspend fun contentHash(path: String): String? =
        Shell.su("sha256sum ${shQuote(path)} 2>/dev/null || md5sum ${shQuote(path)} 2>/dev/null", sensitive = true)
            .out.trim().lineSequence().firstOrNull()
            ?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotBlank() }

    private suspend fun restore(backupPath: String?, target: String) {
        if (backupPath == null) return
        val result = Shell.su(
            "cp -p ${shQuote(backupPath)} ${shQuote(target)} && " +
                "{ restorecon ${shQuote(target)} 2>/dev/null || true; } && echo OK",
        )
        if (result.out.contains("OK")) {
            DiagLog.warn("pif", tr("Rolled back from backup {0}", target))
        } else {
            DiagLog.error("pif", tr("Rollback failed: {0}", result.brief()))
        }
    }

    private fun restoreNote(backupPath: String?): String =
        if (backupPath == null) tr("The original file does not exist; no rollback needed.")
        else tr("Attempted rollback from {0}; the original backup was kept.", backupPath)
}
