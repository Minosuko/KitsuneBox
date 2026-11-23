package com.minosuko.kitsunebox.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr

data class InstallProgress(val phase: String, val fraction: Float)

data class InstallResult(
    val success: Boolean,
    val title: String,
    val detail: String,
    val target: String,
    val backupPath: String?,
    val sha256: String?,
)

/**
 * Replaces keybox.xml with a backup-first, verify-after write.
 *
 * Order of operations: validate locally -> create the temp file as root -> verify the backup ->
 * atomically move the temp file into place -> verify the on-device SHA-256. Any failure after the
 * backup keeps the backup and (when possible) restores the original file.
 */
object KeyboxInstaller {

    private val stampFormat = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    suspend fun install(
        target: String,
        bytes: ByteArray,
        onProgress: suspend (InstallProgress) -> Unit,
    ): InstallResult {
        val meta = KeyboxParser.parse(bytes)
        if (!meta.valid) {
            DiagLog.error("install", tr("Write refused: {0}", meta.error))
            return InstallResult(
                success = false,
                title = tr("Invalid keybox file"),
                detail = tr("{0}. No changes were made to the device.", meta.error),
                target = target,
                backupPath = null,
                sha256 = meta.sha256,
            )
        }

        onProgress(InstallProgress(tr("Checking Root permission"), 0.05f))
        val rootCheck = Shell.su("id")
        if (!rootCheck.ok || !rootCheck.out.contains("uid=0")) {
            return InstallResult(
                success = false,
                title = tr("Root permission unavailable"),
                detail = tr("Cannot write as root: {0}", rootCheck.brief()),
                target = target,
                backupPath = null,
                sha256 = meta.sha256,
            )
        }

        val dir = target.substringBeforeLast('/')
        onProgress(InstallProgress(tr("Preparing target directory"), 0.10f))
        val prepare = Shell.su("mkdir -p ${shQuote(dir)} && chmod 700 ${shQuote(dir)} && echo OK")
        if (!prepare.ok || !prepare.out.contains("OK")) {
            return InstallResult(
                success = false,
                title = tr("Target directory is not writable"),
                detail = tr("mkdir/chmod failed: {0}", prepare.brief()),
                target = target,
                backupPath = null,
                sha256 = meta.sha256,
            )
        }

        val exists = Shell.su("[ -f ${shQuote(target)} ] && echo YES || echo NO").out.contains("YES")
        var backupPath: String? = null

        if (exists) {
            onProgress(InstallProgress(tr("Backing up original file"), 0.25f))
            val stamp = synchronized(stampFormat) { stampFormat.format(Date()) }
            val backup = "$target.bak.$stamp"
            val originalSize = existsSize(target)
            val backupResult = Shell.su("cp -p ${shQuote(target)} ${shQuote(backup)} && echo OK")
            val backupSize = Shell.su("[ -f ${shQuote(backup)} ] && stat -c %s ${shQuote(backup)}").out.trim().toLongOrNull()
            if (!backupResult.ok || !backupResult.out.contains("OK") || originalSize == null || backupSize == null || backupSize != originalSize) {
                DiagLog.error("install", tr("Backup failed: {0} original={1} backup={2}", backupResult.brief(), originalSize, backupSize))
                return InstallResult(
                    success = false,
                    title = tr("Backup failed; aborted"),
                    detail = tr("Cannot create or verify backup {0} (original {1}B / backup {2}B). The original file was not modified.\n{3}", backup, originalSize ?: -1, backupSize ?: -1, backupResult.brief()),
                    target = target,
                    backupPath = null,
                    sha256 = meta.sha256,
                )
            }
            backupPath = backup
            DiagLog.info("install", tr("Backup complete: {0} ({1}B)", backup, backupSize))
        } else {
            DiagLog.warn("install", tr("Target does not exist; will create {0}", target))
        }

        val temp = "$target.tmp"
        onProgress(InstallProgress(tr("Writing new keybox"), 0.55f))
        val write = Shell.suWrite(temp, bytes)
        if (!write.ok) {
            restore(backupPath, target)
            return InstallResult(
                success = false,
                title = tr("Write failed"),
                detail = tr("Failed to write temporary file: {0}\n{1}", write.brief(), restoreNote(backupPath)),
                target = target,
                backupPath = backupPath,
                sha256 = meta.sha256,
            )
        }

        onProgress(InstallProgress(tr("Replacing target file"), 0.80f))
        val move = Shell.su(
            "chmod 600 ${shQuote(temp)} && chown 0:0 ${shQuote(temp)} && " +
                "mv -f ${shQuote(temp)} ${shQuote(target)} && " +
                "{ restorecon ${shQuote(target)} 2>/dev/null || true; } && echo OK",
        )
        if (!move.ok || !move.out.contains("OK")) {
            Shell.su("rm -f ${shQuote(temp)}")
            restore(backupPath, target)
            return InstallResult(
                success = false,
                title = tr("Replacement failed"),
                detail = tr("mv/chmod failed: {0}\n{1}", move.brief(), restoreNote(backupPath)),
                target = target,
                backupPath = backupPath,
                sha256 = meta.sha256,
            )
        }

        onProgress(InstallProgress(tr("Verifying write result"), 0.92f))
        val remote = Shell.su("sha256sum ${shQuote(target)} 2>/dev/null || md5sum ${shQuote(target)}")
        val remoteHash = remote.out.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        val hashKnown = remoteHash.length == 64
        val hashMatches = remoteHash.equals(meta.sha256, ignoreCase = true)
        val size = Shell.su("stat -c %s ${shQuote(target)}").out.trim().toLongOrNull()
        val sizeOk = size == null || size == bytes.size.toLong()

        if ((hashKnown && !hashMatches) || !sizeOk) {
            restore(backupPath, target)
            DiagLog.error("install", tr("Verification failed: remote={0} local={1} size={2}", remoteHash, meta.sha256, size))
            return InstallResult(
                success = false,
                title = tr("Verification failed; rolled back"),
                detail = tr("The written file does not match the downloaded content (device {0} / local {1}).\n{2}", remoteHash.ifBlank { tr("No hash") }, meta.sha256, restoreNote(backupPath)),
                target = target,
                backupPath = backupPath,
                sha256 = meta.sha256,
            )
        }

        onProgress(InstallProgress(tr("Done"), 1f))
        DiagLog.info("install", tr("Replacement succeeded: {0} sha256={1} backup={2}", target, meta.sha256, backupPath ?: "-"))
        return InstallResult(
            success = true,
            title = tr("Replaced keybox.xml"),
            detail = buildString {
                appendLine(tr("Target: {0}", target))
                appendLine(tr("Device ID: {0}", meta.deviceId ?: tr("Not declared")))
                appendLine(tr("Certificates: {0} · earliest expiry {1}", meta.certificateCount, meta.expiryText()))
                appendLine("SHA-256: ${meta.sha256.take(16)}…")
                if (backupPath != null) append(tr("Backup: {0}", backupPath)) else append(tr("Backup: original file does not exist; no backup"))
            },
            target = target,
            backupPath = backupPath,
            sha256 = meta.sha256,
        )
    }

    private suspend fun existsSize(target: String): Long? =
        Shell.su("stat -c %s ${shQuote(target)}").out.trim().toLongOrNull()

    private suspend fun restore(backupPath: String?, target: String) {
        if (backupPath == null) return
        val result = Shell.su("cp -p ${shQuote(backupPath)} ${shQuote(target)} && echo OK")
        if (result.out.contains("OK")) {
            DiagLog.warn("install", tr("Rolled back from backup {0}", target))
        } else {
            DiagLog.error("install", tr("Rollback failed: {0}", result.brief()))
        }
    }

    private fun restoreNote(backupPath: String?): String =
        if (backupPath == null) tr("The original file does not exist; no rollback needed.") else tr("Attempted rollback from {0}; the original backup was kept.", backupPath)
}
