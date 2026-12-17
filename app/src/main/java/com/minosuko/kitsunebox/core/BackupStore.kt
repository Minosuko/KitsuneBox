package com.minosuko.kitsunebox.core

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr

/** Where the displayed timestamp came from. */
enum class BackupTimeSource { FILENAME, STAT }

/**
 * One `*.bak*` file sitting next to a keybox.xml.
 *
 * [meta] is produced by [KeyboxParser] on the backup's own bytes, so the list can show whether the
 * backup itself is still usable instead of only its name and size.
 */
data class BackupEntry(
    val path: String,
    val fileName: String,
    val timestamp: Long,
    val timeSource: BackupTimeSource,
    val size: Long,
    val sha256: String,
    val meta: KeyboxMeta?,
) {
    val valid: Boolean get() = meta?.valid == true

    /** The keybox.xml this file was created from (`…/keybox.xml.bak.<stamp>` -> `…/keybox.xml`). */
    val targetPath: String get() = path.substringBefore(".bak")
}

data class BackupScan(
    val entries: List<BackupEntry> = emptyList(),
    val directories: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val rootAvailable: Boolean = false,
)

/**
 * Reads and manages the `.bak` files that [KeyboxInstaller] leaves behind.
 *
 * Everything is done in a single `su` round trip: the script walks both candidate directories and
 * prints one `F|path|size|mtime` header plus a base64 body per file, which keeps the listing fast
 * even with dozens of backups (one process spawn instead of one per file).
 */
object BackupStore {

    private val stampSeconds = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    private val stampMinutes = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
    // Allow `-1` / `-2` suffixes: [KeyboxInstaller.uniqueBackupPath] appends a sequence number for same-second installs.
    private val nameStamp = Regex("""\.bak\.(\d{8}-\d{4,6})(?:-\d+)?$""")

    /**
     * Directory aliases: `/data/adb/omk/omkdata` is a **directory symlink** created by OMK's
     * installer (`ln -s /data/misc/keystore/omk`); both are the same physical directory.
     * String-based dedup cannot catch this and would list the same backups twice — fold it into one here.
     */
    private val dirAliases = mapOf("/data/adb/omk/omkdata" to "/data/misc/keystore/omk")

    /** Directories worth scanning: the active target's folder and the user's saved target's folder. */
    fun directories(targetPath: String?, savedTarget: String?): List<String> = buildList {
        // Cover both the Tricky Store and Oh My Keymint directories: whichever backend wrote the
        // backups, its folder must be listed or the backups would appear to vanish.
        listOfNotNull(
            targetPath,
            savedTarget,
            TrickyStoreScanner.TS_TARGET,
            TrickyStoreScanner.OMK_TARGET,
        )
            // Only accept keybox.xml paths that pass the write boundary, not any path starting with "/".
            .filter { KeyboxInstaller.targetPathError(it) == null }
            .map { it.substringBeforeLast('/', "") }
            .map { dirAliases[it] ?: it }
            .distinct()
            .forEach { add(it) }
    }.distinct()

    suspend fun scan(targetPath: String?, savedTarget: String?, rootAvailable: Boolean): BackupScan {
        val dirs = directories(targetPath, savedTarget)
        if (!rootAvailable) {
            return BackupScan(directories = dirs, warnings = listOf(tr("Root permission not granted; cannot read the backup directory")), rootAvailable = false)
        }
        // Parsing each backup runs a private-key/certificate signature probe; dozens of backups
        // must not accumulate on the main thread.
        return withContext(Dispatchers.IO) { scanBlocking(dirs) }
    }

    private suspend fun scanBlocking(dirs: List<String>): BackupScan {

        val script = buildString {
            dirs.forEach { dir ->
                appendLine("for f in ${shQuote(dir)}/*.bak ${shQuote(dir)}/*.bak.*; do")
                appendLine("  [ -f \"\$f\" ] || continue")
                appendLine("  printf 'F|%s|%s|%s\\n' \"\$f\" \"\$(stat -c %s \"\$f\" 2>/dev/null)\" \"\$(stat -c %Y \"\$f\" 2>/dev/null)\"")
                appendLine("  base64 \"\$f\" 2>/dev/null | tr -d '\\n'")
                appendLine("  echo")
                appendLine("done")
            }
            appendLine("echo BACKUP_SCAN_END")
        }

        // sensitive: every backup file is output as base64 (contains the private key); the log records only the length.
        val result = Shell.su(script, sensitive = true)
        val warnings = mutableListOf<String>()
        // Backups over the capture limit cannot be base64-verified — refuse to restore a truncated
        // keybox: a partial restore is worse than no restore.
        if (result.truncated) {
            DiagLog.error("backup", tr("Backup listing truncated (over 8MB); refusing to restore"))
            return BackupScan(
                entries = emptyList(),
                directories = dirs,
                warnings = listOf(tr("Backup list too large; refusing to restore a truncated keybox")),
                rootAvailable = true,
            )
        }
        if (!result.ok) {
            warnings += tr("Failed to read the backup directory: {0}", result.brief())
            DiagLog.warn("backup", tr("Scan failed: {0}", result.brief()))
        }

        val lines = result.out.lineSequence().iterator()
        val entries = mutableListOf<BackupEntry>()
        while (lines.hasNext()) {
            val line = lines.next()
            if (!line.startsWith("F|")) continue
            // Paths may contain '|' (a hand-entered custom target directory): size / mtime are fixed
            // as the last two fields, so parse from the right and rejoin the middle as the path.
            val parts = line.split("|")
            if (parts.size < 4) continue
            val size = parts[parts.size - 2].toLongOrNull() ?: 0L
            val statMillis = (parts[parts.size - 1].toLongOrNull() ?: 0L) * 1000L
            val path = parts.subList(1, parts.size - 2).joinToString("|")
            val body = if (lines.hasNext()) lines.next() else ""
            val bytes = runCatching { Base64.decode(body, Base64.DEFAULT) }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                warnings += tr("Cannot read {0}", path)
                continue
            }
            val fileName = path.substringAfterLast('/')
            val fromName = timestampFromName(fileName)
            // The timestamp in the file name has higher precision, but it is unreliable if the file was copied/renamed; when the deviation exceeds a day, trust the stat time instead.
            val useName = fromName != null && statMillis > 0 && kotlin.math.abs(fromName - statMillis) <= 24 * 60 * 60 * 1000
            entries += BackupEntry(
                path = path,
                fileName = fileName,
                timestamp = when {
                    useName -> fromName!!
                    statMillis > 0 -> statMillis
                    fromName != null -> fromName
                    else -> 0L
                },
                timeSource = if (useName) BackupTimeSource.FILENAME else BackupTimeSource.STAT,
                size = if (size > 0) size else bytes.size.toLong(),
                sha256 = KeyboxMeta.sha256Hex(bytes),
                meta = KeyboxParser.parse(bytes),
            )
        }

        val sorted = entries.sortedByDescending { it.timestamp }
        DiagLog.info("backup", tr("Scanned {0} directories, found {1} backups", dirs.size, sorted.size))
        return BackupScan(sorted, dirs, warnings, rootAvailable = true)
    }

    /**
     * Restores [entry] onto [target].
     *
     * Deliberately routed through [KeyboxInstaller.install] instead of `cp`: the current file is
     * backed up first, the write is verified by read-back and rolled back on failure. Restoring an
     * older backup must not be the one operation that skips those guarantees.
     */
    suspend fun restore(target: String, entry: BackupEntry, onProgress: suspend (InstallProgress) -> Unit): InstallResult {
        onProgress(InstallProgress(tr("Read backup file"), 0.02f))
        // sensitive: the backup is a full keybox (with private key) and must not enter the log.
        // Must use a base64 binary channel: `cat` through String(UTF-8) replaces invalid UTF-8 bytes
        // with U+FFFD, changing the hash when re-encoded — a valid non-UTF-8 backup would be rejected
        // as "content has changed". Matches scanBlocking's reading method.
        val read = Shell.su("base64 ${shQuote(entry.path)} 2>/dev/null | tr -d '\\n'", sensitive = true)
        val decoded = if (read.ok && !read.truncated && read.out.isNotBlank()) {
            runCatching { Base64.decode(read.out.trim(), Base64.DEFAULT) }.getOrNull()
        } else {
            null
        }
        if (decoded == null || decoded.isEmpty()) {
            return InstallResult(
                success = false,
                title = tr("Cannot read backup"),
                detail = if (read.truncated) {
                    tr("The backup file is too large; the read output exceeded the limit.")
                } else {
                    tr("Failed to read {0}: {1}", entry.path, read.brief())
                },
                target = target,
                backupPath = null,
                sha256 = null,
            )
        }
        val bytes = decoded
        val actual = KeyboxMeta.sha256Hex(bytes)
        if (!actual.equals(entry.sha256, ignoreCase = true)) {
            return InstallResult(
                success = false,
                title = tr("Backup content has changed"),
                detail = tr("The SHA-256 recorded at scan time does not match the current file (expected {0}… / actual {1}…); aborted.", entry.sha256.take(16), actual.take(16)),
                target = target,
                backupPath = null,
                sha256 = actual,
            )
        }
        DiagLog.info("backup", tr("Restore {0} -> {1}", entry.path, target))
        return KeyboxInstaller.install(target, bytes, onProgress)
    }

    suspend fun delete(entries: List<BackupEntry>): Pair<Int, List<String>> {
        if (entries.isEmpty()) return 0 to emptyList()
        val script = buildString {
            entries.forEach { appendLine("rm -f ${shQuote(it.path)}") }
            appendLine("echo BACKUP_DELETE_END")
        }
        val result = Shell.su(script)
        if (!result.ok) {
            DiagLog.error("backup", tr("Deletion failed: {0}", result.brief()))
            return 0 to listOf(result.brief())
        }
        val failures = mutableListOf<String>()
        // Paths may contain quotes / $ / backticks: shell double-quote interpolation would interpret
        // them; use printf's %s argument slot with the path passed through shQuote.
        val check = Shell.su(
            entries.joinToString("\n") { "[ -f ${shQuote(it.path)} ] && printf 'LEFT|%s\\n' ${shQuote(it.path)}" },
        )
        check.out.lineSequence().filter { it.startsWith("LEFT|") }.forEach {
            failures += tr("Still exists: {0}", it.removePrefix("LEFT|"))
        }
        val removed = entries.size - failures.size
        DiagLog.info("backup", tr("Deleted {0}/{1} backups", removed, entries.size))
        return removed to failures
    }

    /**
     * Keeps the newest [keep] backups **per directory** and removes the rest. Returns (removed, kept, failures).
     *
     * Counting must be per directory: mixing Tricky Store and OMK backups and taking the top N by
     * time could delete every backup in the other module's directory even with keep=5.
     */
    suspend fun prune(entries: List<BackupEntry>, keep: Int): Triple<Int, Int, List<String>> {
        val safeKeep = keep.coerceAtLeast(1)
        val doomed = mutableListOf<BackupEntry>()
        var kept = 0
        for ((_, list) in entries.groupBy { it.path.substringBeforeLast('/', "") }) {
            val sorted = list.sortedByDescending { it.timestamp }
            kept += minOf(safeKeep, sorted.size)
            doomed += sorted.drop(safeKeep)
        }
        if (doomed.isEmpty()) return Triple(0, kept, emptyList())
        val (removed, failures) = delete(doomed)
        return Triple(removed, kept, failures)
    }

    fun timestampFromName(fileName: String): Long? {
        val match = nameStamp.find(fileName) ?: return null
        val value = match.groupValues[1]
        // yyyyMMdd-HHmmss is 8+1+6=15 chars; yyyyMMdd-HHmm is 8+1+4=13 chars.
        val format = if (value.length >= 15) stampSeconds else stampMinutes
        return runCatching { synchronized(format) { format.parse(value)?.time } }.getOrNull()
    }

    /**
     * Which module a keybox path belongs to: `"TS"` / `"OMK"` / null (other custom directory under /data/adb).
     * A backup path (…keybox.xml.bak…) is mapped back to keybox.xml via [BackupEntry.targetPath] first.
     */
    fun moduleOf(path: String?): String? = when {
        path == null -> null
        path.startsWith("/data/adb/omk/") || path.startsWith("/data/misc/keystore/omk/") -> "OMK"
        path.startsWith("/data/adb/tricky_store/") ||
            path.startsWith("/data/adb/modules/tricky_store/") ||
            path.startsWith("/data/adb/modules_update/tricky_store/") ||
            path.startsWith("/data/adb/modules/teesimulator/") ||
            path.startsWith("/data/adb/modules_update/teesimulator/") ||
            path.startsWith("/data/adb/modules/teesim/") ||
            path.startsWith("/data/adb/modules_update/teesim/") -> "TS"
        else -> null
    }

    /** Module display name; null when it cannot be classified. */
    fun moduleLabel(path: String?): String? = when (moduleOf(path)) {
        "TS" -> "Tricky Store / TEESimulator"
        "OMK" -> "Oh My Keymint"
        else -> null
    }

    fun formatTimestamp(entry: BackupEntry): String =
        synchronized(stampSeconds) { stampSeconds.format(Date(entry.timestamp)) }
}
