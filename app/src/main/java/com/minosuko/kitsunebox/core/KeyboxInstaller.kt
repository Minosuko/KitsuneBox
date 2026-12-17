package com.minosuko.kitsunebox.core

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr

data class InstallProgress(val phase: String, val fraction: Float)

/** What "rollback" actually restored the target to after a failed write — never claim success without checking. */
enum class RollbackStatus {
    /** Nothing needed restoring (original file untouched, or the target did not exist). */
    NOT_NEEDED,
    /** Restored from the backup and verified by read-back hash against the pre-replacement content. */
    RESTORED,
    /** The original file did not exist: the newly written file was deleted, returning to "no target file". */
    REMOVED,
    /** Rollback failed: the current state of the target file is unknown. */
    FAILED,
}

data class InstallResult(
    val success: Boolean,
    val title: String,
    val detail: String,
    val target: String,
    val backupPath: String?,
    val sha256: String?,
    /** Rollback outcome on the failure path; always NOT_NEEDED on success. */
    val rollback: RollbackStatus = RollbackStatus.NOT_NEEDED,
)

/** Current real state of the target path; Unknown means the inspection command itself failed and must not be treated as "missing". */
private sealed interface TargetState {
    data object Missing : TargetState
    data object Regular : TargetState
    data class Symlink(val resolved: String) : TargetState
    data class Unknown(val reason: String) : TargetState
}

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
     * - **Tricky Store family** (Tricky Store, Tricky Store OSS, TEESimulator, TEESimulator-RS):
     *   shared `/data/adb/tricky_store` config directory, root:root, dir 700, file 600; all of them
     *   reload config changes immediately.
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
            TargetProfile("Tricky Store / TEESimulator", "0:0", "600", "700", needsRestart = false)
    }

    /**
     * Valid keybox write target; null means it passes, otherwise the reason it fails.
     *
     * Rules (shared by UI and [install]):
     *  - absolute path, no `..` / `.` / empty segments (consecutive `/` or trailing `/`);
     *  - parent directory under `/data/adb/` or `/data/misc/keystore/omk/`;
     *  - file name **exactly** `keybox.xml` (`endsWith` would let `otherkeybox.xml` through).
     *
     * Note: `/data/adb/omk/omkdata` is a directory symlink (to `/data/misc/keystore/omk`),
     * not a file-level symlink, so it is allowed.
     */
    fun targetPathError(path: String): String? {
        if (path.isBlank()) return tr("Path is empty")
        if (!path.startsWith("/")) return tr("Must be an absolute path")
        if (path.any { it == '\n' || it == '\r' || it == '\u0000' }) return tr("Path contains control characters")
        val segments = path.split('/')
        // An absolute path's split starts with an empty string; every other segment must be non-empty.
        if (segments.drop(1).any { it.isEmpty() }) return tr("Path must not contain empty segments (consecutive / or trailing /)")
        if (segments.any { it == ".." || it == "." }) return tr("Path must not contain .. or . segments")
        val inAllowedRoot = path.startsWith("/data/adb/") || path.startsWith("/data/misc/keystore/omk/")
        if (!inAllowedRoot) return tr("Only files under /data/adb/ or /data/misc/keystore/omk/ are allowed")
        if (segments.last() != "keybox.xml") return tr("The file name must be keybox.xml")
        return null
    }

    suspend fun install(
        target: String,
        bytes: ByteArray,
        onProgress: suspend (InstallProgress) -> Unit,
    ): InstallResult {
        // Self-check the write boundary: do not rely on UI's selectTarget — BackupStore.restore also calls here directly.
        targetPathError(target)?.let { error ->
            DiagLog.error("install", tr("Write refused: invalid target path {0} — {1}", target, error))
            return InstallResult(
                success = false,
                title = tr("Invalid target path"),
                detail = tr("{0}. No changes were made to the device.", error),
                target = target,
                backupPath = null,
                sha256 = null,
            )
        }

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

        val requestedTarget = target

        // When the target itself is a symlink, `mv -f temp target` would replace the link node with a
        // regular file, and rollback could not restore the link either. Resolve the link to the real
        // file and operate on that path — the link keeps pointing to it and its content is updated;
        // the real path is subject to the same allow-list.
        var actual = target
        var linkedTo: String? = null
        var exists = false
        var linkGuard = 0
        while (true) {
            when (val state = inspectTarget(actual)) {
                is TargetState.Regular -> {
                    exists = true
                    break
                }
                is TargetState.Missing -> {
                    exists = false
                    break
                }
                is TargetState.Symlink -> {
                    val err = targetPathError(state.resolved)
                    if (err != null) {
                        return InstallResult(
                            success = false,
                            title = tr("Target symlink is not writable"),
                            detail = tr("Symlink {0} points to {1}: {2}. No changes were made to the device.", actual, state.resolved, err),
                            target = requestedTarget,
                            backupPath = null,
                            sha256 = meta.sha256,
                        )
                    }
                    if (++linkGuard > 5) {
                        return InstallResult(
                            success = false,
                            title = tr("Target symlink is too deep"),
                            detail = tr("Resolving symlinks along {0} exceeded 5 levels; aborted. No changes were made to the device.", requestedTarget),
                            target = requestedTarget,
                            backupPath = null,
                            sha256 = meta.sha256,
                        )
                    }
                    if (linkedTo == null) linkedTo = state.resolved
                    DiagLog.info("install", tr("Target {0} is a symlink; resolved to {1}", actual, state.resolved))
                    actual = state.resolved
                }
                is TargetState.Unknown -> {
                    return InstallResult(
                        success = false,
                        title = tr("Cannot determine target state"),
                        detail = tr("Failed to inspect {0}: {1}. No changes were made to the device.", actual, state.reason),
                        target = requestedTarget,
                        backupPath = null,
                        sha256 = meta.sha256,
                    )
                }
            }
        }

        onProgress(InstallProgress(tr("Checking Root permission"), 0.05f))
        val rootCheck = Shell.su("id")
        if (!rootCheck.ok || rootCheck.truncated || !rootCheck.out.contains("uid=0")) {
            return InstallResult(
                success = false,
                title = tr("Root permission unavailable"),
                detail = tr("Cannot write as root: {0}", rootCheck.brief()),
                target = requestedTarget,
                backupPath = null,
                sha256 = meta.sha256,
            )
        }

        val dir = actual.substringBeforeLast('/')
        val profile = profileFor(actual)
        onProgress(InstallProgress(tr("Preparing target directory"), 0.10f))
        // Only create/chmod when missing: an existing OMK keystore directory must keep its
        // ownership, and re-chmodding it could break the daemon's access.
        val prepare = Shell.su(
            "[ -d ${shQuote(dir)} ] || { mkdir -p ${shQuote(dir)} && chmod ${profile.dirMode} ${shQuote(dir)}; } && echo OK",
        )
        if (!prepare.ok || prepare.truncated || !prepare.out.contains("OK")) {
            return InstallResult(
                success = false,
                title = tr("Target directory is not writable"),
                detail = tr("mkdir/chmod failed: {0}", prepare.brief()),
                target = requestedTarget,
                backupPath = null,
                sha256 = meta.sha256,
            )
        }

        var backupPath: String? = null
        var originalHash: String? = null

        if (exists) {
            onProgress(InstallProgress(tr("Backing up original file"), 0.25f))
            val stamp = synchronized(stampFormat) { stampFormat.format(Date()) }
            // Multiple operations in the same second would collide: append -1 / -2 … when the backup name exists.
            val backup = uniqueBackupPath(actual, stamp)
            if (backup == null) {
                DiagLog.error("install", tr("Cannot generate a unique backup name: {0}.bak.{1}", actual, stamp))
                return InstallResult(
                    success = false,
                    title = tr("Failed to prepare backup"),
                    detail = tr("Cannot generate a unique backup file name for {0}. The original file was not modified.", actual),
                    target = requestedTarget,
                    backupPath = null,
                    sha256 = meta.sha256,
                )
            }
            originalHash = contentHash(actual)
            val backupResult = Shell.su("cp -p ${shQuote(actual)} ${shQuote(backup)} && echo OK")
            val backupHash = contentHash(backup)
            // Verify the backup with a content hash: identical size does not guarantee identical
            // bytes (a partial copy or in-place edit keeps the size), and the backup is the only
            // path back if the write fails halfway.
            if (!backupResult.ok || backupResult.truncated || !backupResult.out.contains("OK") ||
                originalHash == null || backupHash == null || !backupHash.equals(originalHash, ignoreCase = true)
            ) {
                // Remove a half-written / mismatched backup so a bad .bak is not left in the backup centre.
                Shell.su("rm -f ${shQuote(backup)}")
                DiagLog.error("install", tr("Backup failed: {0} original={1} backup={2}", backupResult.brief(), originalHash, backupHash))
                return InstallResult(
                    success = false,
                    title = tr("Backup failed; aborted"),
                    detail = tr("Cannot create or verify backup {0} (original {1} / backup {2}). The original file was not modified.\n{3}", backup, originalHash?.take(12) ?: "?", backupHash?.take(12) ?: "?", backupResult.brief()),
                    target = requestedTarget,
                    backupPath = null,
                    sha256 = meta.sha256,
                )
            }
            backupPath = backup
            DiagLog.info("install", tr("Backup complete: {0}", backup))
        } else {
            DiagLog.warn("install", tr("Target does not exist; will create {0}", actual))
        }

        val temp = "$actual.tmp"
        onProgress(InstallProgress(tr("Writing new keybox"), 0.55f))
        val write = Shell.suWrite(temp, bytes)
        if (!write.ok) {
            // Remove the half-written temp file: some keystore / keymint daemons scan the directory
            // and would pick up a partial file with 770-like modes.
            Shell.su("rm -f ${shQuote(temp)}")
            // Only the temp file was touched; the target file was never modified — no rollback needed.
            return InstallResult(
                success = false,
                title = tr("Write failed"),
                detail = tr("Failed to write temporary file: {0}\nThe original file was not modified.", write.brief()),
                target = requestedTarget,
                backupPath = backupPath,
                sha256 = meta.sha256,
            )
        }

        onProgress(InstallProgress(tr("Replacing target file"), 0.80f))
        val move = Shell.su(
            "chmod ${profile.fileMode} ${shQuote(temp)} && chown ${profile.owner} ${shQuote(temp)} && " +
                "mv -f ${shQuote(temp)} ${shQuote(actual)} && " +
                "{ restorecon ${shQuote(actual)} 2>/dev/null || true; } && echo OK",
        )
        if (!move.ok || move.truncated || !move.out.contains("OK")) {
            Shell.su("rm -f ${shQuote(temp)}")
            val rollback = rollback(backupPath, actual, originalHash)
            return InstallResult(
                success = false,
                title = failureTitle(tr("Replacement failed"), rollback),
                detail = tr("mv/chmod failed: {0}\n{1}", move.brief(), rollbackNote(rollback, backupPath)),
                target = requestedTarget,
                backupPath = backupPath,
                sha256 = meta.sha256,
                rollback = rollback,
            )
        }

        onProgress(InstallProgress(tr("Verifying write result"), 0.92f))
        // Verification must reach a conclusion: prefer sha256sum, then md5sum (also a real
        // comparison), and only then fall back to the byte count. If all fail, treat it as a
        // verification failure and roll back — never report success unverified.
        val hashOut = Shell.su(
            "sha256sum ${shQuote(actual)} 2>/dev/null || md5sum ${shQuote(actual)} 2>/dev/null || echo NOHASH",
            sensitive = true,
        )
        val hashUnreliable = !hashOut.ok || hashOut.timedOut || hashOut.truncated
        val remoteHash = if (hashUnreliable) {
            ""
        } else {
            hashOut.out.trim().lineSequence().firstOrNull()
                ?.split(Regex("\\s+"))?.firstOrNull().orEmpty()
        }
        val shaKnown = remoteHash.length == 64
        val shaMatches = shaKnown && remoteHash.equals(meta.sha256, ignoreCase = true)
        val md5Known = remoteHash.length == 32
        val localMd5 = if (md5Known) md5Hex(bytes) else null
        val md5Matches = md5Known && localMd5 != null && remoteHash.equals(localMd5, ignoreCase = true)

        // `wc -c < file` is more portable than stat; either source of a byte count is fine.
        val sizeOut = Shell.su(
            "wc -c < ${shQuote(actual)} 2>/dev/null || stat -c %s ${shQuote(actual)} 2>/dev/null",
            sensitive = true,
        )
        val size = if (!sizeOut.ok || sizeOut.timedOut || sizeOut.truncated) {
            null
        } else {
            sizeOut.out.lineSequence().mapNotNull { it.trim().toLongOrNull() }.firstOrNull()
        }
        val sizeMatches = size == bytes.size.toLong()

        val verified = when {
            hashUnreliable -> false
            shaKnown -> shaMatches
            md5Known -> md5Matches
            else -> size != null && sizeMatches
        }
        if (!verified) {
            val rollback = rollback(backupPath, actual, originalHash)
            val reason = when {
                hashUnreliable -> tr("Failed to read the device checksum: {0}", hashOut.brief())
                shaKnown && !shaMatches -> tr("SHA-256 mismatch (device {0} / local {1})", remoteHash, meta.sha256)
                md5Known && !md5Matches -> tr("MD5 mismatch (device {0} / local {1})", remoteHash, localMd5 ?: "?")
                size != null -> tr("Size mismatch (device {0}B / local {1}B)", size, bytes.size)
                else -> tr("Neither sha256sum nor the file size could be read; refusing to trust the write")
            }
            DiagLog.error("install", tr("Verification failed: {0}", reason))
            return InstallResult(
                success = false,
                title = failureTitle(tr("Verification failed"), rollback),
                detail = tr("{0}.\n{1}", reason, rollbackNote(rollback, backupPath)),
                target = requestedTarget,
                backupPath = backupPath,
                sha256 = meta.sha256,
                rollback = rollback,
            )
        }
        if (!shaKnown) {
            // Only the md5 / byte count matched: the write passed a weak verification; log it for diagnostics.
            DiagLog.warn(
                "install",
                if (md5Known) {
                    tr("No sha256sum on device; verified by MD5 only ({0}B)", bytes.size)
                } else {
                    tr("No sha256sum/md5sum on device; verified by size only ({0}B)", bytes.size)
                },
            )
        }

        onProgress(InstallProgress(tr("Done"), 1f))
        DiagLog.info("install", tr("Replacement succeeded: {0} sha256={1} backup={2}", actual, meta.sha256, backupPath ?: "-") + (linkedTo?.let { " link=$it" } ?: ""))
        return InstallResult(
            success = true,
            title = tr("Replaced {0} keybox", profile.label),
            detail = buildString {
                appendLine(tr("Target: {0}", requestedTarget))
                if (linkedTo != null) {
                    appendLine(tr("Symlink: {0} → {1} (link preserved; wrote to the file it points to)", requestedTarget, linkedTo))
                }
                appendLine(tr("Backend: {0}", profile.label))
                appendLine(tr("Device ID: {0}", meta.deviceId ?: tr("Not declared")))
                appendLine(tr("Certificates: {0} · earliest expiry {1}", meta.certificateCount, meta.expiryText()))
                appendLine("SHA-256: ${meta.sha256.take(16)}…")
                appendLine(if (backupPath != null) tr("Backup: {0}", backupPath) else tr("Backup: original file does not exist; no backup"))
                if (profile.needsRestart) {
                    append(tr("{0}'s daemon only re-reads the keybox after a device restart", profile.label))
                }
            },
            target = requestedTarget,
            backupPath = backupPath,
            sha256 = meta.sha256,
        )
    }

    /**
     * Content hash of a file on the device (SHA-256, falling back to MD5 for very old busybox
     * builds). Returns null when the output was truncated / timed out / failed.
     */
    private suspend fun contentHash(path: String): String? {
        val r = Shell.su(
            "sha256sum ${shQuote(path)} 2>/dev/null || md5sum ${shQuote(path)} 2>/dev/null",
            sensitive = true,
        )
        if (!r.ok || r.truncated) return null
        return r.out.trim().lineSequence()
            .firstOrNull()
            ?.split(Regex("\\s+"))
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private fun md5Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Inspect the path's current state; command failure / timeout / truncation yields [TargetState.Unknown], never "missing". */
    private suspend fun inspectTarget(path: String): TargetState {
        val r = Shell.su(
            "if [ -L ${shQuote(path)} ]; then printf 'LINK:%s\\n' \"\$(readlink -f ${shQuote(path)})\"; " +
                "elif [ -f ${shQuote(path)} ]; then echo FILE; else echo MISSING; fi",
        )
        if (!r.ok || r.truncated) return TargetState.Unknown(r.brief())
        val out = r.out.trim().lineSequence().firstOrNull().orEmpty()
        return when {
            out == "FILE" -> TargetState.Regular
            out == "MISSING" -> TargetState.Missing
            out.startsWith("LINK:") -> {
                val resolved = out.removePrefix("LINK:").trim()
                if (resolved.startsWith("/")) TargetState.Symlink(resolved) else TargetState.Unknown(tr("Cannot resolve symlink target"))
            }
            else -> TargetState.Unknown(tr("Unrecognized result: {0}", out.take(80)))
        }
    }

    /** Whether the path exists; command failure / truncation returns null (unknown), never "does not exist". */
    private suspend fun pathExists(path: String): Boolean? {
        val r = Shell.su("[ -e ${shQuote(path)} ] && echo YES || echo NO")
        if (!r.ok || r.truncated) return null
        return when {
            r.out.contains("YES") -> true
            r.out.contains("NO") -> false
            else -> null
        }
    }

    /** Append `-1` / `-2` … when a same-named backup exists, so two operations in the same second do not overwrite each other. */
    private suspend fun uniqueBackupPath(target: String, stamp: String): String? {
        val base = "$target.bak.$stamp"
        val prefix = "$base-"
        val r = Shell.su(
            "b=${shQuote(base)}; i=1; " +
                "while [ -e \"\$b\" ]; do b=${shQuote(prefix)}\"\$i\"; i=\$((i+1)); done; " +
                "printf '%s\\n' \"\$b\"",
        )
        if (!r.ok || r.truncated) return null
        val out = r.out.trim().lineSequence().firstOrNull().orEmpty()
        return out.takeIf { it.startsWith(base) }
    }

    /**
     * Restore the target to its pre-replacement state after a failure and **honestly** return the outcome.
     *
     * - With a backup: cp -p back + restorecon, then read back the hash and compare with [originalHash]; only a match is RESTORED.
     * - Without a backup (original file did not exist): remove any newly written file and confirm it is gone before REMOVED.
     * - If any confirmation cannot be obtained -> FAILED; callers must tell the user the target state is unknown.
     */
    private suspend fun rollback(backupPath: String?, target: String, originalHash: String?): RollbackStatus {
        if (backupPath == null) {
            val existsNow = pathExists(target)
            if (existsNow == null) {
                DiagLog.error("install", tr("No backup to roll back from, and cannot determine whether {0} exists", target))
                return RollbackStatus.FAILED
            }
            if (!existsNow) return RollbackStatus.NOT_NEEDED
            Shell.su("rm -f ${shQuote(target)}")
            val still = pathExists(target)
            if (still == false) {
                DiagLog.warn("install", tr("No backup to roll back from: removed newly created {0}", target))
                return RollbackStatus.REMOVED
            }
            DiagLog.error("install", tr("No backup to roll back from, and cannot delete or confirm deletion of {0}", target))
            return RollbackStatus.FAILED
        }
        // cp -p preserves modes but the label may be wrong after crossing filesystems; restorecon
        // fixes the SELinux context so keystore / keymint daemons accept the restored file.
        val result = Shell.su(
            "cp -p ${shQuote(backupPath)} ${shQuote(target)} && " +
                "{ restorecon ${shQuote(target)} 2>/dev/null || true; } && echo OK",
        )
        if (!result.ok || result.truncated || !result.out.contains("OK")) {
            DiagLog.error("install", tr("Rollback failed: {0}", result.brief()))
            return RollbackStatus.FAILED
        }
        // Do not trust cp's exit code alone: the read-back hash must match the pre-replacement content.
        val after = contentHash(target)
        if (originalHash == null || after == null || !originalHash.equals(after, ignoreCase = true)) {
            DiagLog.error("install", tr("Rollback verification mismatch expected={0} actual={1}", originalHash, after))
            return RollbackStatus.FAILED
        }
        DiagLog.warn("install", tr("Rolled back from backup {0}", target))
        return RollbackStatus.RESTORED
    }

    /** Failure title: matches the real rollback outcome, never calls a failed rollback "rolled back". */
    private fun failureTitle(base: String, status: RollbackStatus): String = when (status) {
        RollbackStatus.RESTORED -> tr("{0}, rolled back", base)
        RollbackStatus.REMOVED -> tr("{0}, new file cleaned up", base)
        RollbackStatus.FAILED -> tr("{0}, rollback failed, target state unknown", base)
        RollbackStatus.NOT_NEEDED -> base
    }

    private fun rollbackNote(status: RollbackStatus, backupPath: String?): String = when (status) {
        RollbackStatus.RESTORED ->
            tr("Rolled back from {0} and verified by read-back; the file is restored to its pre-replacement content. The original backup was kept.", backupPath)
        RollbackStatus.REMOVED ->
            tr("The original file did not exist; the newly written file was deleted.")
        RollbackStatus.FAILED ->
            tr("Rollback failed: the current state of the target file is unknown. The original backup is still at {0}; please check manually or restore from the backup.", backupPath ?: tr("(no backup)"))
        RollbackStatus.NOT_NEEDED ->
            tr("The original file was not modified.")
    }
}
