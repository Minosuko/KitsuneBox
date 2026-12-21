package com.minosuko.kitsunebox.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.minosuko.kitsunebox.i18n.tr

enum class LogLevel { INFO, WARN, ERROR }

data class LogEntry(
    val time: Long,
    val level: LogLevel,
    val scope: String,
    val message: String,
) {
    fun format(): String = "${DiagLog.clock(time)} ${level.name.padEnd(5)} [$scope] $message"
}

/**
 * In-memory diagnostic ring buffer. Every root, network and file operation reports here so the
 * diagnostics page can export a single copyable report.
 */
object DiagLog {

    private const val MAX_ENTRIES = 600

    /**
     * Sensitive-content redaction.
     *
     * Root commands echo file contents (a keybox XML contains private key blocks), and downloads
     * may embed tokens in URLs or bodies. Anything that looks like a private key block or a long
     * base64 blob is masked before the line enters the ring buffer, so an exported report can be
     * shared without leaking the keybox material.
     */
    private val privateKeyBlock =
        Regex("""(<PrivateKey[^>]*>)[\s\S]*?(</PrivateKey>)""", RegexOption.IGNORE_CASE)

    /** 80+ chars of base64: real tokens / keys are far longer than any id we care to show. */
    private val longBase64 = Regex("""[A-Za-z0-9+/]{80,}={0,2}""")

    fun redact(text: String): String = text
        .replace(privateKeyBlock) { m ->
            "${m.groupValues[1]}[REDACTED]${m.groupValues[2]}"
        }
        .replace(longBase64, "[REDACTED]")

    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val clockFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun clock(time: Long): String = synchronized(clockFormat) { clockFormat.format(Date(time)) }

    fun info(scope: String, message: String) = append(LogLevel.INFO, scope, message)

    fun warn(scope: String, message: String) = append(LogLevel.WARN, scope, message)

    fun error(scope: String, message: String, throwable: Throwable? = null) {
        val detail = if (throwable == null) {
            message
        } else {
            "$message | ${throwable.javaClass.simpleName}: ${throwable.message}"
        }
        append(LogLevel.ERROR, scope, detail)
    }

    private fun append(level: LogLevel, scope: String, message: String) {
        // Redact at the single choke point: no matter which caller logs file content or URLs,
        // private key blocks and long base64 blobs never reach the exportable report.
        val entry = LogEntry(System.currentTimeMillis(), level, scope, redact(message))
        // Ring buffer + one snapshot per append: appending used to rebuild the whole 600-entry
        // list via subList/plus on every log line, which is the hottest path in the app (every
        // root command and every WebUI asset lands here).
        val snapshot: List<LogEntry>
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) buffer.removeFirst()
            buffer.addLast(entry)
            snapshot = buffer.toList()
        }
        _entries.value = snapshot
    }

    fun clear() {
        synchronized(lock) { buffer.clear(); _entries.value = emptyList() }
    }

    fun dump(header: String, snapshot: List<LogEntry> = _entries.value): String = buildString {
        appendLine(header)
        appendLine("=".repeat(48))
        if (snapshot.isEmpty()) {
            appendLine(tr("(No logs)"))
        } else {
            snapshot.forEach { appendLine(it.format()) }
        }
    }
}
