package com.minosuko.kitsunebox.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class ShellResult(
    val code: Int,
    val out: String,
    val err: String,
    val timedOut: Boolean = false,
    /** True when the captured output exceeded the drain buffer — the response was cut short. */
    val truncated: Boolean = false,
) {
    val ok: Boolean get() = code == 0 && !timedOut

    fun brief(): String = buildString {
        append("exit=").append(code)
        if (timedOut) append(" (timeout)")
        if (truncated) append(" (truncated)")
        if (out.isNotBlank()) append(" | out=").append(out.trim().take(400))
        if (err.isNotBlank()) append(" | err=").append(err.trim().take(400))
    }
}

/**
 * Thin wrapper around `su -c`. Every privileged read/write in the app goes through here so the
 * diagnostics page sees exactly what the device answered.
 */
object Shell {

    const val DEFAULT_TIMEOUT_MS = 20_000L

    /**
     * @param sensitive set to true when the script reads or writes secret content (keybox XML,
     *   backups): the command echo in the diagnostics log then contains only the exit code and
     *   output **sizes**, never the content itself.
     */
    suspend fun su(
        script: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        sensitive: Boolean = false,
    ): ShellResult = exec(arrayOf("su", "-c", script), timeoutMs, sensitive)

    /**
     * Runs [script] as root and feeds [input] to its stdin. Used for profile JSON that contains
     * secret key material without ever placing that material in a command-line argument.
     */
    suspend fun suStdin(
        script: String,
        input: ByteArray,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        sensitive: Boolean = false,
    ): ShellResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val result = try {
            val process = ProcessBuilder("su", "-c", script).start()
            val outStream = Drainer(process.inputStream)
            val errStream = Drainer(process.errorStream)
            outStream.start()
            errStream.start()
            runCatching {
                process.outputStream.use { stream ->
                    stream.write(input)
                    stream.flush()
                }
            }
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            }
            outStream.join(2_000)
            errStream.join(2_000)
            ShellResult(
                code = if (finished) process.exitValue() else -1,
                out = outStream.text(),
                err = errStream.text(),
                timedOut = !finished,
                truncated = outStream.truncated || errStream.truncated,
            )
        } catch (t: Throwable) {
            ShellResult(code = -2, out = "", err = "${t.javaClass.simpleName}: ${t.message}")
        }
        val summary = if (sensitive) {
            "su (stdin, sensitive) -> exit=${result.code}" +
                (if (result.timedOut) " (timeout)" else "") +
                " | in=${input.size}B out=${result.out.length}B err=${result.err.length}B" +
                " (${System.currentTimeMillis() - started}ms)"
        } else {
            "su (stdin) -> ${result.brief()} (${System.currentTimeMillis() - started}ms)"
        }
        if (result.ok) DiagLog.info("shell", summary) else DiagLog.error("shell", summary)
        result
    }

    /**
     * Runs [script] as root and streams each line of combined stdout to [onLine] as it is produced,
     * so install logs can be shown live (Magisk / KernelSU / APatch style). Returns the final result.
     */
    suspend fun suLive(
        script: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        onLine: (String) -> Unit,
    ): ShellResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val result = try {
            val process = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()
            process.outputStream.close()
            val reader = process.inputStream.bufferedReader(Charsets.UTF_8)
            val captured = StringBuilder()
            reader.forEachLine { line ->
                captured.append(line).append('\n')
                onLine(line)
            }
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            }
            ShellResult(
                code = if (finished) process.exitValue() else -1,
                out = captured.toString(),
                err = "",
                timedOut = !finished,
            )
        } catch (t: Throwable) {
            ShellResult(code = -2, out = "", err = "${t.javaClass.simpleName}: ${t.message}")
        }
        val summary =
            "su-live -> ${result.brief()} (${System.currentTimeMillis() - started}ms)"
        if (result.ok) DiagLog.info("shell", summary) else DiagLog.error("shell", summary)
        result
    }

    suspend fun exec(
        command: Array<String>,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        sensitive: Boolean = false,
    ): ShellResult =
        withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            val result = try {
                val process = ProcessBuilder(*command)
                    .redirectErrorStream(false)
                    .start()
                process.outputStream.close()

                val outStream = Drainer(process.inputStream)
                val errStream = Drainer(process.errorStream)
                outStream.start()
                errStream.start()

                val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                if (!finished) {
                    process.destroy()
                    if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
                }
                outStream.join(2_000)
                errStream.join(2_000)
                ShellResult(
                    code = if (finished) process.exitValue() else -1,
                    out = outStream.text(),
                    err = errStream.text(),
                    timedOut = !finished,
                    truncated = outStream.truncated || errStream.truncated,
                )
            } catch (t: Throwable) {
                ShellResult(code = -2, out = "", err = "${t.javaClass.simpleName}: ${t.message}")
            }
            val summary = if (sensitive) {
                // Sensitive scripts read or write keybox material: log only the shape (exit code,
                // output sizes) so the exportable report never carries the secret content.
                "${command.firstOrNull() ?: "?"} (sensitive) -> exit=${result.code}" +
                    (if (result.timedOut) " (timeout)" else "") +
                    " | out=${result.out.length}B err=${result.err.length}B" +
                    " (${System.currentTimeMillis() - started}ms)"
            } else {
                "${command.firstOrNull() ?: "?"} -> ${result.brief()} (${System.currentTimeMillis() - started}ms)"
            }
            // Command failure (non-zero exit code / timeout / failed to start) must be logged as error; otherwise the diagnostics page would be full of info and hide the problem.
            if (result.ok) DiagLog.info("shell", summary) else DiagLog.error("shell", summary)
            result
        }

    /**
     * Streams [bytes] into [path] as root. Writing through stdin keeps the XML out of any shell
     * quoting rules, which matters because keybox.xml contains `$`, quotes and newlines.
     */
    suspend fun suWrite(path: String, bytes: ByteArray): ShellResult = withContext(Dispatchers.IO) {
        val quoted = shQuote(path)
        val result = try {
            val process = ProcessBuilder("su", "-c", "cat > $quoted").start()
            val errStream = Drainer(process.errorStream)
            val outStream = Drainer(process.inputStream)
            errStream.start()
            outStream.start()
            process.outputStream.use { it.write(bytes); it.flush() }
            val finished = process.waitFor(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                process.destroyForcibly()
            }
            outStream.join(2_000)
            errStream.join(2_000)
            ShellResult(
                code = if (finished) process.exitValue() else -1,
                out = outStream.text(),
                err = errStream.text(),
                timedOut = !finished,
            )
        } catch (t: Throwable) {
            ShellResult(code = -2, out = "", err = "${t.javaClass.simpleName}: ${t.message}")
        }
        DiagLog.info("shell", "write ${bytes.size}B -> $path ${result.brief()}")
        result
    }

    /**
     * Writes [bytes] to [path] as root using a base64 stream. Unlike `cat` over a raw pipe, `base64 -d`
     * tolerates any newline translation a root shell's PTY might apply, so binary files (module zips)
     * cannot be corrupted in transit. After writing it reports the on-device byte count via stdout;
     * callers should check it matches [bytes].size. This is what caused APatch's
     * "Could not find EOCD": a zip whose central directory was truncated by the transfer.
     */
    suspend fun suWriteBase64(
        path: String,
        bytes: ByteArray,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        append: Boolean = false,
    ): ShellResult = withContext(Dispatchers.IO) {
        val quoted = shQuote(path)
        var written = -1L
        val result = try {
            val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            val script = if (append) "base64 -d >> $quoted" else "base64 -d > $quoted && stat -c %s $quoted"
            val process = ProcessBuilder(
                "su", "-c",
                script,
            ).start()
            val errStream = Drainer(process.errorStream)
            errStream.start()
            // Read the size marker directly; base64 -d writes nothing to stdout except stat's output.
            val outStream = Drainer(process.inputStream)
            outStream.start()
            process.outputStream.use { out ->
                // Chunked so a very large zip does not allocate an extra full copy.
                val ascii = encoded.toByteArray(Charsets.US_ASCII)
                var off = 0
                while (off < ascii.size) {
                    val end = minOf(off + 64 * 1024, ascii.size)
                    out.write(ascii, off, end - off)
                    off = end
                }
                out.flush()
            }
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                process.destroyForcibly()
            }
            outStream.join(2_000)
            errStream.join(2_000)
            written = if (append && finished && process.exitValue() == 0) bytes.size.toLong()
            else outStream.text().trim().toLongOrNull() ?: -1L
            ShellResult(
                code = if (finished) process.exitValue() else -1,
                out = written.toString(),
                err = errStream.text(),
                timedOut = !finished,
            )
        } catch (t: Throwable) {
            ShellResult(code = -2, out = "", err = "${t.javaClass.simpleName}: ${t.message}")
        }
        DiagLog.info(
            "shell",
            "write64 ${bytes.size}B -> $path (device=$written) ${result.brief()}",
        )
        // A mismatch means the zip on the device is truncated/corrupt: report failure so we never hand
        // a bad archive to apd / ksud / magisk (which fails with the cryptic "Could not find EOCD").
        if (result.ok && written != bytes.size.toLong()) {
            result.copy(code = -3, err = "size mismatch: device=$written expected=${bytes.size}")
        } else {
            result
        }
    }

    private class Drainer(private val input: InputStream) : Thread() {
        private val buffer = ByteArrayOutputStream()
        /** Set when the captured stream produced more than the buffer holds — the output was cut. */
        @Volatile var truncated = false

        init {
            isDaemon = true
        }

        override fun run() {
            try {
                input.use { stream ->
                    val chunk = ByteArray(8 * 1024)
                    while (true) {
                        val read = stream.read(chunk)
                        if (read < 0) break
                        synchronized(buffer) {
                            // Capture up to the cap, then drop the rest: keybox / module output
                            // never approaches this, and a runaway command must not balloon memory.
                            val room = MAX_CAPTURE_BYTES - buffer.size()
                            if (room <= 0) {
                                truncated = true
                            } else {
                                buffer.write(chunk, 0, minOf(read, room))
                                if (read > room) truncated = true
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // A failed read only costs log detail.
            }
        }

        fun text(): String = synchronized(buffer) { buffer.toString("UTF-8") }
    }

    private const val MAX_CAPTURE_BYTES = 8 * 1024 * 1024

    /**
     * Streams [source] to [path] as root using a **chunked** base64 stream. The whole-payload
     * variant ([suWriteBase64]) encodes the entire byte array into a single String, which for a
     * large module zip allocates ~2.7x its size and crashes with OutOfMemoryError. Here each chunk
     * is encoded and written as it is read from the file, so memory stays flat regardless of size.
     *
     * Chunks are a multiple of 3 raw bytes, so their base64 has no `=` padding and the device-side
     * `base64 -d` accepts the concatenation as one continuous stream. Reports the on-device size
     * afterwards so callers can verify the transfer.
     */
    suspend fun suWriteFileBase64(
        source: File,
        path: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): ShellResult = withContext(Dispatchers.IO) {
        val quoted = shQuote(path)
        var written = -1L
        val result = try {
            val process = ProcessBuilder(
                "su", "-c",
                "base64 -d > $quoted && stat -c %s $quoted",
            ).start()
            val errStream = Drainer(process.errorStream)
            errStream.start()
            val outStream = Drainer(process.inputStream)
            outStream.start()
            // 3 x 349,525 = 1,048,575 raw bytes per chunk: the encoded form has no padding, so
            // concatenated chunks decode as one continuous base64 stream.
            val chunk = ByteArray(3 * 349_525)
            source.inputStream().buffered().use { input ->
                process.outputStream.use { out ->
                    while (true) {
                        var read = 0
                        while (read < chunk.size) {
                            val n = input.read(chunk, read, chunk.size - read)
                            if (n < 0) break
                            read += n
                        }
                        if (read <= 0) break
                        val encoded = android.util.Base64.encodeToString(chunk, 0, read, android.util.Base64.NO_WRAP)
                        out.write(encoded.toByteArray(Charsets.US_ASCII))
                        out.flush()
                    }
                }
            }
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                process.destroyForcibly()
            }
            outStream.join(2_000)
            errStream.join(2_000)
            written = outStream.text().trim().toLongOrNull() ?: -1L
            ShellResult(
                code = if (finished) process.exitValue() else -1,
                out = written.toString(),
                err = errStream.text(),
                timedOut = !finished,
            )
        } catch (t: Throwable) {
            ShellResult(code = -2, out = "", err = "${t.javaClass.simpleName}: ${t.message}")
        }
        DiagLog.info(
            "shell",
            "write64 ${source.length()}B -> $path (device=$written) ${result.brief()}",
        )
        // A mismatch means the zip on the device is truncated/corrupt: report failure so we never
        // hand a bad archive to apd / ksud / magisk.
        if (result.ok && written != source.length()) {
            result.copy(code = -3, err = "size mismatch: device=$written expected=${source.length()}")
        } else {
            result
        }
    }

    /**
     * Reads a file's raw bytes as root (used to serve a module's webroot files to its WebUI).
     * The file is base64-encoded in the shell so binary content survives stdout safely, then decoded.
     * Returns null when the file cannot be read (missing / permission / error).
     */
    suspend fun suReadBytes(path: String): ByteArray? = withContext(Dispatchers.IO) {
        // Prefer the persistent root shell (APatch / KernelSU style): one long-lived `su` session that
        // answers every WebUI file read without respawning a su process, which is far faster for the
        // many CSS/JS/image requests a page fires. Fall back to a one-shot `su -c` read when the
        // persistent session is unavailable (unsupported `su`, cooldown after a failure, ...).
        PersistentRootShell.readBytes(path) ?: run {
            val quoted = shQuote(path)
            val result = exec(arrayOf("su", "-c", "base64 < $quoted 2>/dev/null"), DEFAULT_TIMEOUT_MS)
            if (!result.ok) {
                null
            } else {
                // Decode the base64 payload read from the shell; base64 is pure ASCII, so any
                // newline translation a root PTY applies is harmless (DEFAULT skips whitespace).
                runCatching { android.util.Base64.decode(result.out.trim(), android.util.Base64.DEFAULT) }
                    .getOrNull()
            }
        }
    }
}

/**
 * A long-lived root shell, mirroring how the APatch / KernelSU managers keep one `su` session open to
 * serve a module WebUI. Opening `su` is expensive (on APatch every spawn goes through `apd`), and a
 * page loads dozens of files, so reusing one session is much faster and far less likely to hit a slow
 * or flaky su prompt.
 *
 * Commands are line-delimited: each request writes `base64 < file` followed by `echo <marker>`, then
 * reads stdout until the marker. A fresh, unguessable marker is used for every request and the marker
 * is split across quotes inside the shell command, so a shell that echoes its input can never make us
 * mistake the echoed command line for real output.
 *
 * On a wrong answer or a dead session the shell is destroyed and the next call spawns a new one. If
 * the shell does not answer at all (a `su` implementation that ignores stdin) we back off for a few
 * minutes instead of paying a timeout on every single asset request, and callers fall back to
 * one-shot `su -c` reads.
 */
object PersistentRootShell {

    /** A bare `su` must answer this quickly, otherwise it is not usable as a command channel. */
    private const val PROBE_TIMEOUT_MS = 8_000L

    /** Generous limit: a 500 KB JS bundle arrives as ~680 KB of base64 on a slow device. */
    private const val READ_TIMEOUT_MS = 25_000L

    /** How long to stop trying after the shell proved unusable. */
    private const val COOLDOWN_MS = 5 * 60_000L

    private const val MAX_PAYLOAD_BYTES = 32 * 1024 * 1024

    private val lock = Any()
    private var session: Session? = null
    private var cooldownUntil = 0L
    private var counter = 0
    private var probed = false
    private var probeFailures = 0

    private class Session {
        val process: Process = ProcessBuilder("su")
            .redirectErrorStream(true)
            .start()

        /** One writer for the whole session; flushing is explicit, closing it would kill the shell. */
        val writer = process.outputStream.bufferedWriter(Charsets.UTF_8)

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "root-shell-read").apply { isDaemon = true }
        }
    }

    /**
     * Returns the bytes of [path], or null when they could not be read through the persistent shell.
     * Callers are expected to fall back to a one-shot `su -c` read; a null here never means "the file
     * is empty" (an empty file decodes to an empty array, which is not null).
     */
    fun readBytes(path: String): ByteArray? {
        synchronized(lock) {
            if (System.currentTimeMillis() < cooldownUntil) return null

            val current = runCatching { sessionLocked() }.getOrNull() ?: run {
                cooldownLocked("cannot start a root shell")
                return null
            }

            if (!probed) {
                val probeMarker = nextMarkerLocked()
                // `stty -echo` matters: some `su` implementations (APatch's apd) hand the shell a
                // PTY. With echo on, our own command line comes back on stdout and would pollute the
                // base64 payload of every following read. Harmless when stdin is a plain pipe.
                val probe = runCatching {
                    exchange(
                        current,
                        "stty -echo 2>/dev/null\n${echoCommand(probeMarker)}\n",
                        probeMarker,
                        PROBE_TIMEOUT_MS,
                    )
                }.getOrNull()
                if (probe == null) {
                    shutdownLocked(current)
                    // The very first bare `su` can be slow while the root manager draws its grant
                    // prompt. Cooling down on that one failure would force every asset of the page
                    // through a fresh `su -c` spawn (seconds each) and look like a hung WebUI, so
                    // only back off after a second consecutive failure.
                    probeFailures++
                    if (probeFailures >= 2) cooldownLocked("root shell does not answer on stdin")
                    return null
                }
                probeFailures = 0
                probed = true
            }

            val marker = nextMarkerLocked()
            val command = "base64 2>/dev/null < ${shQuote(path)}\nprintf '\\n%s\\n' \"\$?\"\n${echoCommand(marker)}\n"

            val raw = runCatching { exchange(current, command, marker, READ_TIMEOUT_MS) }.getOrNull()
            if (raw == null) {
                // Transient problem (process died, timeout): drop it and let the caller fall back.
                shutdownLocked(current)
                return null
            }
            // If the shell still echoes its input, what precedes the marker contains our command
            // line; decoding that would silently corrupt the file. Refuse it and use the one-shot
            // `su -c` path instead, which sends no input and therefore cannot be echoed.
            if (raw.contains("base64 <")) {
                shutdownLocked(current)
                DiagLog.warn("shell", "persistent root shell echoes stdin; falling back for $path")
                return null
            }
            probeFailures = 0

            val result = raw.trimEnd()
            // Empty files are valid; failed reads must not become successful empty responses.
            if (result.substringAfterLast('\n').trim() != "0") return null
            val text = result.substringBeforeLast('\n', "").trim()
            if (text.length > MAX_PAYLOAD_BYTES) {
                shutdownLocked(current)
                DiagLog.warn("shell", "persistent root shell returned an oversized payload for $path")
                return null
            }
            // Validate here: serving a corrupted asset is much worse than a slow fallback read.
            return runCatching { android.util.Base64.decode(text, android.util.Base64.DEFAULT) }.getOrNull()
        }
    }

    /**
     * Releases the root shell. Called when a module WebUI closes, mirroring APatch's
     * `SuFilePathHandler.close()`, so no `su` process is kept alive for a page that is gone.
     */
    fun close() {
        synchronized(lock) {
            shutdownLocked(session)
            session = null
            probed = false
            probeFailures = 0
        }
    }

    /** Visible for diagnostics: true while the fast path is temporarily disabled. */
    fun isCoolingDown(): Boolean = synchronized(lock) { System.currentTimeMillis() < cooldownUntil }

    private fun exchange(session: Session, command: String, marker: String, timeoutMs: Long): String? {
        val future = session.executor.submit<String?> {
            session.writer.write(command)
            session.writer.flush()
            readUntilMarker(session.process.inputStream, marker)
        }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            future.cancel(true)
            throw t
        }
    }

    /**
     * Builds `echo "<first half>""<second half>"`, which the shell prints as [marker] but which never
     * contains [marker] itself on the command line. That matters because a `su` that echoes its input
     * would otherwise make us treat the echoed command as the answer.
     */
    private fun echoCommand(marker: String): String {
        val middle = marker.length / 2
        return "echo \"" + marker.substring(0, middle) + "\"\"" + marker.substring(middle) + "\""
    }

    private fun sessionLocked(): Session {
        val existing = session
        if (existing != null && existing.process.isAlive) return existing
        shutdownLocked(existing)
        probed = false
        val fresh = Session()
        session = fresh
        return fresh
    }

    private fun shutdownLocked(target: Session?) {
        if (target == null) return
        runCatching { target.process.destroy() }
        runCatching { target.process.destroyForcibly() }
        runCatching { target.executor.shutdownNow() }
        if (session === target) session = null
        probed = false
    }

    private fun cooldownLocked(reason: String) {
        cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS
        DiagLog.warn("shell", "persistent root shell disabled for 5 min: $reason")
    }

    /** A marker that is unique per request, so a stale or echoed answer cannot be mistaken for ours. */
    private fun nextMarkerLocked(): String {
        counter++
        return "__KSU_READ_${counter}_${System.nanoTime()}__"
    }

    /**
     * Reads [input] until [marker] appears, returning the text before it. The buffer grows
     * geometrically and the marker scan resumes just before the previous end, so a marker split
     * across two reads is still found and the whole scan stays linear.
     */
    private fun readUntilMarker(input: InputStream, marker: String): String? {
        val markerBytes = marker.toByteArray(Charsets.ISO_8859_1)
        val readBuf = ByteArray(8192)
        var data = ByteArray(8192)
        var size = 0
        var searchFrom = 0
        while (true) {
            val n = input.read(readBuf)
            if (n < 0) return null
            if (size + n > data.size) {
                data = data.copyOf(maxOf(data.size * 2, size + n))
            }
            System.arraycopy(readBuf, 0, data, size, n)
            size += n
            var i = searchFrom
            val limit = size - markerBytes.size
            while (i <= limit) {
                var k = 0
                while (k < markerBytes.size && data[i + k] == markerBytes[k]) k++
                if (k == markerBytes.size) {
                    return String(data, 0, i, Charsets.ISO_8859_1)
                }
                i++
            }
            searchFrom = (size - markerBytes.size + 1).coerceAtLeast(0)
        }
    }
}

/** Quotes a path or value for a `sh -c` command line. */
internal fun shQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
