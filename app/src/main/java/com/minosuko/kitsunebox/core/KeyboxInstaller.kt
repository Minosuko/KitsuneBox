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

    /**
     * Per-backend ownership / permission profile for the keybox target directory and file:
     * - **Tricky Store**: root:root, dir 700, file 600.
     * - **Oh My Keymint**: `/data/adb/omk/omkdata` or `/data/misc/keystore/omk`, owned by the
     *   **keystore user**, dir 770, file 600. The keymint daemon runs as keystore, so a root-owned
     *   file would be unreadable by the daemon and the keybox would silently not load.
     */
    private data class TargetProfile(
        val label: String,
        val owner: String,
        val fileMode: String,
        val dirMode: String,
        /** Whether the backend's daemon only re-reads the keybox after a restart. */
        val needsRestart: Boolean,
    )

    private fun profileFor(target: String): TargetProfile = when {
        target.startsWith("/data/adb/omk/") || target.startsWith("/data/misc/keystore/omk/") ->
            TargetProfile("Oh My Keymint", "keystore:keystore", "600", "770", needsRestart = true)
        else ->
            TargetProfile("Tricky Store", "0:0", "600", "700", needsRestart = false)
    }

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
        val profile = profileFor(target)
        onProgress(InstallProgress(tr("Preparing target directory"), 0.10f))
        // Only create/chmod when missing: an existing OMK keystore directory must keep its
        // ownership, and re-chmodding it could break the daemon's access.
        val prepare = Shell.su(
            "[ -d ${shQuote(dir)} ] || { mkdir -p ${shQuote(dir)} && chmod ${profile.dirMode} ${shQuote(dir)}; } && echo OK",
        )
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
            val originalHash = contentHash(target)
            val backupResult = Shell.su("cp -p ${shQuote(target)} ${shQuote(backup)} && echo OK")
            val backupHash = contentHash(backup)
            // Verify the backup with a content hash: identical size does not guarantee identical
            // bytes (a partial copy or in-place edit keeps the size), and the backup is the only
            // path back if the write fails halfway.
            if (!backupResult.ok || !backupResult.out.contains("OK") || originalHash == null || backupHash == null || backupHash != originalHash) {
                DiagLog.error("install", tr("Backup failed: {0} original={1} backup={2}", backupResult.brief(), originalHash, backupHash))
                return InstallResult(
                    success = false,
                    title = tr("Backup failed; aborted"),
                    detail = tr("Cannot create or verify backup {0} (original {1} / backup {2}). The original file was not modified.\n{3}", backup, originalHash?.take(12) ?: "?", backupHash?.take(12) ?: "?", backupResult.brief()),
                    target = target,
                    backupPath = null,
                    sha256 = meta.sha256,
                )
            }
            backupPath = backup
            DiagLog.info("install", tr("Backup complete: {0}", backup))
        } else {
            DiagLog.warn("install", tr("Target does not exist; will create {0}", target))
        }

        val temp = "$target.tmp"
        onProgress(InstallProgress(tr("Writing new keybox"), 0.55f))
        val write = Shell.suWrite(temp, bytes)
        if (!write.ok) {
            // Remove the half-written temp file before rolling back: some keystore / keymint
            // daemons scan the directory and would pick up a partial file with 770-like modes.
            Shell.su("rm -f ${shQuote(temp)}")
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
            "chmod ${profile.fileMode} ${shQuote(temp)} && chown ${profile.owner} ${shQuote(temp)} && " +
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
        // Strict verification: sha256sum with an md5sum fallback (ancient busybox); a NOHASH
        // sentinel makes "no tool available" explicit instead of silently skipping the check.
        val hashOut = Shell.su(
            "sha256sum ${shQuote(target)} 2>/dev/null || md5sum ${shQuote(target)} 2>/dev/null || echo NOHASH",
            sensitive = true,
        ).out.trim()
        val remoteHash = hashOut.lineSequence().firstOrNull()
            ?.split(Regex("\\s+"))?.firstOrNull().orEmpty()
        val shaKnown = remoteHash.length == 64
        val shaMatches = shaKnown && remoteHash.equals(meta.sha256, ignoreCase = true)

        // `wc -c < file` is more portable than stat; try stat only as a fallback.
        val sizeOut = Shell.su(
            "wc -c < ${shQuote(target)} 2>/dev/null || stat -c %s ${shQuote(target)} 2>/dev/null",
            sensitive = true,
        ).out
        val size = sizeOut.lineSequence().mapNotNull { it.trim().toLongOrNull() }.firstOrNull()
        val sizeMatches = size == bytes.size.toLong()

        val verified = if (shaKnown) shaMatches else sizeMatches
        if (!verified) {
            restore(backupPath, target)
            val reason = when {
                shaKnown -> tr("SHA-256 mismatch (device {0} / local {1})", remoteHash, meta.sha256)
                size != null -> tr("Size mismatch (device {0}B / local {1}B)", size, bytes.size)
                else -> tr("Neither sha256sum nor stat worked; refusing to trust the write")
            }
            DiagLog.error("install", tr("Verification failed: {0}", reason))
            return InstallResult(
                success = false,
                title = tr("Verification failed; rolled back"),
                detail = "$reason\n${restoreNote(backupPath)}",
                target = target,
                backupPath = backupPath,
                sha256 = meta.sha256,
            )
        }
        if (!shaKnown) {
            // Degraded verification: only the byte size matched, so say so in the log.
            DiagLog.warn("install", tr("No sha256sum/md5sum available; verified by size only ({0}B)", bytes.size))
        }

        onProgress(InstallProgress(tr("Done"), 1f))
        DiagLog.info("install", tr("Replacement succeeded: {0} sha256={1} backup={2}", target, meta.sha256, backupPath ?: "-"))
        return InstallResult(
            success = true,
            title = tr("Replaced {0} keybox", profile.label),
            detail = buildString {
                appendLine(tr("Target: {0}", target))
                appendLine(tr("Backend: {0}", profile.label))
                appendLine(tr("Device ID: {0}", meta.deviceId ?: tr("Not declared")))
                appendLine(tr("Certificates: {0} · earliest expiry {1}", meta.certificateCount, meta.expiryText()))
                appendLine("SHA-256: ${meta.sha256.take(16)}…")
                appendLine(if (backupPath != null) tr("Backup: {0}", backupPath) else tr("Backup: original file does not exist; no backup"))
                if (profile.needsRestart) {
                    append(tr("{0}'s daemon only re-reads the keybox after a device restart", profile.label))
                }
            },
            target = target,
            backupPath = backupPath,
            sha256 = meta.sha256,
        )
    }

    /**
     * Content hash of a file on the device (SHA-256, falling back to MD5 for very old busybox
     * builds). Used to verify backups byte-for-byte — identical size does not guarantee identical
     * content, and the backup is the only way back if an install fails halfway.
     */
    private suspend fun contentHash(path: String): String? =
        Shell.su("sha256sum ${shQuote(path)} 2>/dev/null || md5sum ${shQuote(path)} 2>/dev/null", sensitive = true)
            .out.trim().lineSequence().firstOrNull()
            ?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotBlank() }

    private suspend fun restore(backupPath: String?, target: String) {
        if (backupPath == null) return
        // cp -p preserves modes but the label may be wrong after crossing filesystems; restorecon
        // fixes the SELinux context so keystore / keymint daemons accept the restored file.
        val result = Shell.su(
            "cp -p ${shQuote(backupPath)} ${shQuote(target)} && " +
                "{ restorecon ${shQuote(target)} 2>/dev/null || true; } && echo OK",
        )
        if (result.out.contains("OK")) {
            DiagLog.warn("install", tr("Rolled back from backup {0}", target))
        } else {
            DiagLog.error("install", tr("Rollback failed: {0}", result.brief()))
        }
    }

    private fun restoreNote(backupPath: String?): String =
        if (backupPath == null) tr("The original file does not exist; no rollback needed.") else tr("Attempted rollback from {0}; the original backup was kept.", backupPath)
}
