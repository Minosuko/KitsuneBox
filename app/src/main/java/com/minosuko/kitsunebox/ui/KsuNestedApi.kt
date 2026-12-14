package com.minosuko.kitsunebox.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Base64
import android.webkit.JavascriptInterface
import com.minosuko.kitsunebox.core.Shell
import com.minosuko.kitsunebox.core.shQuote
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Opens the KernelSU `ksu.io()` surface to module WebUIs. The `kernelsu` / `kernelsu-alt` JavaScript
 * libraries guard every call with `typeof ksu.io === "function"`, but modules that use the API expect
 * the exact KernelSU signatures: stream ids are **strings** and byte payloads are **base64**.
 *
 * All file access happens as root through [Shell]; the module directories live under `/data/adb`,
 * which the app itself cannot read.
 */
class KsuIoInterface {

    private val fileInputStream = KsuFileInputStreamApi()
    private val fileOutputStream = KsuFileOutputStreamApi()
    private val randomAccessFile = KsuRandomAccessApi()

    @JavascriptInterface
    fun version(): Int = KSU_IO_VERSION

    private companion object {
        const val KSU_IO_VERSION = 1
    }

    @JavascriptInterface
    fun File(path: String): KsuFileApi = KsuFileApi(path)

    @JavascriptInterface
    fun FileInputStream(): KsuFileInputStreamApi = fileInputStream

    @JavascriptInterface
    fun FileOutputStream(): KsuFileOutputStreamApi = fileOutputStream

    @JavascriptInterface
    fun RandomAccessFile(): KsuRandomAccessApi = randomAccessFile

    /** Closes every stream the page left open. */
    fun dispose() {
        KsuIoStore.closeAll()
    }
}

/** Maximum number of simultaneously open streams, matching KernelSU. */
private const val MAX_OPEN_STREAMS = 50

internal object KsuIoStore {
    val inputs = ConcurrentHashMap<String, ByteArrayInputStream>()
    val outputs = ConcurrentHashMap<String, KsuOutputStream>()
    val randomAccess = ConcurrentHashMap<String, KsuRandomAccess>()

    fun canOpen(): Boolean = inputs.size + outputs.size + randomAccess.size < MAX_OPEN_STREAMS

    fun newId(): String = UUID.randomUUID().toString()

    fun closeAll() {
        inputs.values.forEach { runCatching { it.close() } }
        inputs.clear()
        outputs.values.forEach { runCatching { it.commit() } }
        outputs.clear()
        randomAccess.values.forEach { runCatching { it.commit() } }
        randomAccess.clear()
    }
}

/**
 * `java.io.File` for a rooted path. Each predicate is a `test` in the root shell, which keeps the
 * implementation honest for files the app cannot stat itself (symlinks, special files, `/data/adb`).
 */
class KsuFileApi(private val path: String) {

    private val quoted: String get() = shQuote(path)

    private fun shell(command: String) = runBlocking { Shell.su(command) }

    private fun test(flag: String): Boolean = shell("test $flag $quoted").ok

    @JavascriptInterface fun exists(): Boolean = test("-e")

    @JavascriptInterface fun isFile(): Boolean = test("-f")

    @JavascriptInterface fun isDirectory(): Boolean = test("-d")

    @JavascriptInterface fun canRead(): Boolean = test("-r")

    @JavascriptInterface fun canWrite(): Boolean = test("-w")

    @JavascriptInterface fun canExecute(): Boolean = test("-x")

    @JavascriptInterface fun isBlock(): Boolean = test("-b")

    @JavascriptInterface fun isCharacter(): Boolean = test("-c")

    @JavascriptInterface fun isSymlink(): Boolean = test("-L")

    /** True only when the file did not exist before. */
    @JavascriptInterface
    fun createNewFile(): Boolean = shell("[ -e $quoted ] && exit 1; : > $quoted").ok

    @JavascriptInterface fun delete(): Boolean = shell("rm -f $quoted").ok

    @JavascriptInterface fun deleteRecursive(): Boolean = shell("rm -rf $quoted").ok

    @JavascriptInterface fun mkdir(): Boolean = shell("mkdir $quoted").ok

    @JavascriptInterface fun mkdirs(): Boolean = shell("mkdir -p $quoted").ok

    @JavascriptInterface fun renameTo(destPath: String): Boolean =
        shell("mv -f $quoted ${shQuote(destPath)}").ok

    @JavascriptInterface fun createNewSymlink(target: String): Boolean =
        shell("ln -s ${shQuote(target)} $quoted").ok

    @JavascriptInterface fun createNewLink(existing: String): Boolean =
        shell("ln ${shQuote(existing)} $quoted").ok

    /** File names in this directory (`java.io.File.list()`). */
    @JavascriptInterface
    fun list(): String {
        val array = JSONArray()
        shell("ls -A $quoted 2>/dev/null").out.lineSequence()
            .filter { it.isNotEmpty() }
            .forEach { array.put(it) }
        return array.toString()
    }

    /** Absolute paths of the entries in this directory, like KernelSU returns. */
    @JavascriptInterface
    fun listFiles(): String {
        val base = path.trimEnd('/')
        val array = JSONArray()
        shell("ls -A $quoted 2>/dev/null").out.lineSequence()
            .filter { it.isNotEmpty() }
            .forEach { array.put(if (base.isEmpty()) "/$it" else "$base/$it") }
        return array.toString()
    }

    @JavascriptInterface
    fun length(): Long =
        shell("stat -c %s $quoted 2>/dev/null").out.trim().toLongOrNull() ?: -1L

    @JavascriptInterface
    fun lastModified(): Long {
        val seconds = shell("stat -c %Y $quoted 2>/dev/null").out.trim().toLongOrNull() ?: return -1L
        return seconds * 1000L
    }

    @JavascriptInterface
    fun setLastModified(time: Long): Boolean =
        shell("touch -d @${time / 1000L} $quoted 2>/dev/null").ok

    @JavascriptInterface fun getAbsolutePath(): String = path

    @JavascriptInterface
    fun getCanonicalPath(): String =
        shell("readlink -f $quoted 2>/dev/null").out.trim().takeIf { it.isNotEmpty() } ?: path

    @JavascriptInterface
    fun getParent(): String? = path.substringBeforeLast('/', "").ifEmpty { null }

    @JavascriptInterface fun getPath(): String = path

    @JavascriptInterface
    fun getName(): String = path.trimEnd('/').substringAfterLast('/')

    @JavascriptInterface
    fun isHidden(): Boolean = getName().startsWith(".") && getName() != "." && getName() != ".."

    @JavascriptInterface fun clear(): Boolean = shell(": > $quoted").ok

    @JavascriptInterface fun setReadOnly(): Boolean = shell("chmod a-w $quoted").ok

    @JavascriptInterface
    fun setReadable(readable: Boolean, ownerOnly: Boolean): Boolean =
        shell("chmod ${modeFlag("r", readable, ownerOnly)} $quoted").ok

    @JavascriptInterface
    fun setWritable(writable: Boolean, ownerOnly: Boolean): Boolean =
        shell("chmod ${modeFlag("w", writable, ownerOnly)} $quoted").ok

    @JavascriptInterface
    fun setExecutable(executable: Boolean, ownerOnly: Boolean): Boolean =
        shell("chmod ${modeFlag("x", executable, ownerOnly)} $quoted").ok

    @JavascriptInterface
    fun getFreeSpace(): Long = diskSpace(available = true)

    @JavascriptInterface
    fun getTotalSpace(): Long = diskSpace(available = false)

    @JavascriptInterface
    fun getUsableSpace(): Long = diskSpace(available = true)

    /** Registers a read stream for this file and returns its id. */
    @JavascriptInterface
    fun newInputStream(): String = registerInputStream(path)

    /** Registers a write stream for this file and returns its id. */
    @JavascriptInterface
    fun newOutputStream(append: Boolean): String = registerOutputStream(path, append)

    @JavascriptInterface
    fun newOutputStream(): String = registerOutputStream(path, false)

    override fun toString(): String = path

    private fun modeFlag(permission: String, enabled: Boolean, ownerOnly: Boolean): String {
        val who = if (ownerOnly) "u" else "a"
        val operator = if (enabled) "+" else "-"
        return "$who$operator$permission"
    }

    /**
     * `df -k` reports 1K blocks; the second field is the size and the fourth the space available.
     * Returns -1 when the device cannot answer, matching the `java.io.File` contract for failures.
     */
    private fun diskSpace(available: Boolean): Long {
        val line = shell("df -k $quoted 2>/dev/null").out.lineSequence()
            .lastOrNull { it.isNotBlank() }
            ?: return -1L
        val fields = line.trim().split(Regex("\\s+"))
        val index = if (available) 3 else 1
        val blocks = fields.getOrNull(index)?.toLongOrNull() ?: return -1L
        return blocks * 1024L
    }
}

/** `ksu.io().FileInputStream()`: base64 chunks, string ids. */
class KsuFileInputStreamApi {

    @JavascriptInterface
    fun open(path: String): String = registerInputStream(path)

    @JavascriptInterface
    fun read(id: String): String = read(id, DEFAULT_CHUNK)

    @JavascriptInterface
    fun read(id: String, maxBytes: Int): String {
        val stream = KsuIoStore.inputs[id] ?: return ""
        val size = maxBytes.coerceIn(1, MAX_CHUNK)
        val buffer = ByteArray(size)
        val read = runCatching { synchronized(stream) { stream.read(buffer) } }.getOrDefault(-1)
        if (read <= 0) return ""
        return Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
    }

    @JavascriptInterface
    fun available(id: String): Int {
        val stream = KsuIoStore.inputs[id] ?: return 0
        return runCatching { synchronized(stream) { stream.available() } }.getOrDefault(0)
    }

    @JavascriptInterface
    fun close(id: String): Boolean {
        val stream = KsuIoStore.inputs.remove(id) ?: return false
        runCatching { stream.close() }
        return true
    }

    internal companion object {
        const val DEFAULT_CHUNK = 8 * 1024
        const val MAX_CHUNK = 64 * 1024
    }
}

/** `ksu.io().FileOutputStream()`: base64 chunks, string ids, flushed to disk on close. */
class KsuFileOutputStreamApi {

    @JavascriptInterface
    fun open(path: String): String = registerOutputStream(path, false)

    @JavascriptInterface
    fun open(path: String, append: Boolean): String = registerOutputStream(path, append)

    @JavascriptInterface
    fun writeByte(id: String, b: Int): Boolean {
        val stream = KsuIoStore.outputs[id] ?: return false
        stream.writeByte(b)
        return true
    }

    @JavascriptInterface
    fun write(id: String, base64: String): Boolean {
        val stream = KsuIoStore.outputs[id] ?: return false
        val bytes = runCatching { Base64.decode(base64, Base64.NO_WRAP) }.getOrNull() ?: return false
        stream.write(bytes)
        return true
    }

    /** Data is buffered in memory, so nothing to flush; kept for API parity. */
    @JavascriptInterface
    fun flush(id: String): Boolean = KsuIoStore.outputs.containsKey(id)

    @JavascriptInterface
    fun close(id: String): Boolean {
        val stream = KsuIoStore.outputs.remove(id) ?: return false
        return stream.commit()
    }
}

/** `ksu.io().RandomAccessFile()` backed by an in-memory copy of the file. */
class KsuRandomAccessApi {

    @JavascriptInterface
    fun open(path: String, mode: String): String {
        if (!KsuIoStore.canOpen()) return ""
        val handle = KsuRandomAccess(path, mode)
        handle.load()
        val id = KsuIoStore.newId()
        KsuIoStore.randomAccess[id] = handle
        return id
    }

    @JavascriptInterface
    fun read(id: String): Int = handle(id)?.readOne() ?: -1

    @JavascriptInterface
    fun readBytes(id: String, len: Int): String {
        val handle = handle(id) ?: return ""
        val bytes = handle.readBytes(len.coerceAtLeast(0))
        if (bytes.isEmpty()) return ""
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    @JavascriptInterface
    fun readBoolean(id: String): Boolean = handle(id)?.readTyped { it.readBoolean() } ?: false

    @JavascriptInterface
    fun readByte(id: String): Byte = handle(id)?.readTyped { it.readByte() } ?: 0.toByte()

    @JavascriptInterface
    fun readInt(id: String): Int = handle(id)?.readTyped { it.readInt() } ?: 0

    @JavascriptInterface
    fun readLong(id: String): Long = handle(id)?.readTyped { it.readLong() } ?: 0L

    @JavascriptInterface
    fun readShort(id: String): Short = handle(id)?.readTyped { it.readShort() } ?: 0.toShort()

    @JavascriptInterface
    fun readFloat(id: String): Float = handle(id)?.readTyped { it.readFloat() } ?: 0f

    @JavascriptInterface
    fun readDouble(id: String): Double = handle(id)?.readTyped { it.readDouble() } ?: 0.0

    @JavascriptInterface
    fun readUTF(id: String): String = handle(id)?.readTyped { it.readUTF() } ?: ""

    @JavascriptInterface
    fun readLine(id: String): String? = handle(id)?.readLine()

    @JavascriptInterface
    fun write(id: String, b: Int) {
        handle(id)?.write(byteArrayOf(b.toByte()))
    }

    @JavascriptInterface
    fun writeBase64(id: String, data: String) {
        val bytes = runCatching { Base64.decode(data, Base64.NO_WRAP) }.getOrNull() ?: return
        handle(id)?.write(bytes)
    }

    @JavascriptInterface
    fun writeBoolean(id: String, v: Boolean) = handle(id)?.writeTyped { it.writeBoolean(v) }

    @JavascriptInterface
    fun writeByte(id: String, v: Int) = handle(id)?.writeTyped { it.writeByte(v) }

    @JavascriptInterface
    fun writeInt(id: String, v: Int) = handle(id)?.writeTyped { it.writeInt(v) }

    @JavascriptInterface
    fun writeLong(id: String, v: Long) = handle(id)?.writeTyped { it.writeLong(v) }

    @JavascriptInterface
    fun writeShort(id: String, v: Int) = handle(id)?.writeTyped { it.writeShort(v) }

    @JavascriptInterface
    fun writeFloat(id: String, v: Float) = handle(id)?.writeTyped { it.writeFloat(v) }

    @JavascriptInterface
    fun writeDouble(id: String, v: Double) = handle(id)?.writeTyped { it.writeDouble(v) }

    @JavascriptInterface
    fun writeUTF(id: String, str: String) = handle(id)?.writeTyped { it.writeUTF(str) }

    @JavascriptInterface
    fun seek(id: String, pos: Long): Boolean {
        val handle = handle(id) ?: return false
        handle.seek(pos)
        return true
    }

    @JavascriptInterface
    fun getFilePointer(id: String): Long = handle(id)?.pointer?.toLong() ?: -1L

    @JavascriptInterface
    fun length(id: String): Long = handle(id)?.length?.toLong() ?: -1L

    @JavascriptInterface
    fun setLength(id: String, newLength: Long): Boolean {
        val handle = handle(id) ?: return false
        handle.setLength(newLength)
        return true
    }

    @JavascriptInterface
    fun close(id: String): Boolean {
        val handle = KsuIoStore.randomAccess.remove(id) ?: return false
        return handle.commit()
    }

    private fun handle(id: String): KsuRandomAccess? = KsuIoStore.randomAccess[id]
}

/** Buffered write stream; the whole payload is written as root (base64) when it is closed. */
internal class KsuOutputStream(private val path: String, private val append: Boolean) {
    private val buffer = ByteArrayOutputStream()

    @Synchronized
    fun write(bytes: ByteArray) {
        buffer.write(bytes)
    }

    @Synchronized
    fun writeByte(value: Int) {
        buffer.write(value)
    }

    @Synchronized
    fun commit(): Boolean {
        val payload = buffer.toByteArray()
        return if (append) {
            val existing = runBlocking { Shell.suReadBytes(path) } ?: ByteArray(0)
            runBlocking { Shell.suWriteBase64(path, existing + payload) }.ok
        } else {
            runBlocking { Shell.suWriteBase64(path, payload) }.ok
        }
    }
}

/** In-memory random-access file; changes are written back to disk when the handle is closed. */
internal class KsuRandomAccess(private val path: String, private val mode: String) {
    private var data: ByteArray = ByteArray(0)
    var pointer: Int = 0
        private set

    private val writable: Boolean = mode.contains("w") || mode.contains("+")

    val length: Int get() = data.size

    fun load() {
        data = runBlocking { Shell.suReadBytes(path) } ?: ByteArray(0)
        pointer = 0
    }

    fun commit(): Boolean = if (writable) runBlocking { Shell.suWriteBase64(path, data) }.ok else true

    @Synchronized
    fun readOne(): Int {
        if (pointer < 0 || pointer >= data.size) return -1
        return data[pointer++].toInt() and 0xFF
    }

    @Synchronized
    fun readBytes(count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        val start = pointer.coerceIn(0, data.size)
        val end = (start + count).coerceAtMost(data.size)
        pointer = end
        return data.copyOfRange(start, end)
    }

    @Synchronized
    fun readLine(): String? {
        if (pointer >= data.size) return null
        val line = StringBuilder()
        while (pointer < data.size) {
            val byte = data[pointer++].toInt() and 0xFF
            if (byte == '\n'.code) break
            if (byte != '\r'.code) line.append(byte.toChar())
        }
        return line.toString()
    }

    @Synchronized
    fun <T> readTyped(block: (DataInputStream) -> T): T? = runCatching {
        val start = pointer.coerceIn(0, data.size)
        val source = ByteArrayInputStream(data, start, data.size - start)
        val input = DataInputStream(source)
        block(input).also { pointer = data.size - source.available() }
    }.getOrNull()

    @Synchronized
    fun write(bytes: ByteArray) {
        val end = pointer + bytes.size
        if (end > data.size) data = data.copyOf(maxOf(end, data.size * 2))
        System.arraycopy(bytes, 0, data, pointer, bytes.size)
        pointer = end
    }

    @Synchronized
    fun <T> writeTyped(block: (DataOutputStream) -> T) {
        val sink = ByteArrayOutputStream()
        val output = DataOutputStream(sink)
        block(output)
        output.flush()
        write(sink.toByteArray())
    }

    @Synchronized
    fun seek(position: Long) {
        pointer = position.coerceIn(0L, data.size.toLong()).toInt()
    }

    @Synchronized
    fun setLength(newLength: Long) {
        val size = newLength.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        data = data.copyOf(size)
        pointer = pointer.coerceAtMost(size)
    }
}

/** Registers a buffered read stream over [path] and returns its id, or "" when it cannot be opened. */
internal fun registerInputStream(path: String): String {
    if (!KsuIoStore.canOpen()) return ""
    val bytes = runBlocking { Shell.suReadBytes(path) } ?: return ""
    val id = KsuIoStore.newId()
    KsuIoStore.inputs[id] = ByteArrayInputStream(bytes)
    return id
}

/** Registers a buffered write stream for [path] and returns its id, or "" when too many are open. */
internal fun registerOutputStream(path: String, append: Boolean): String {
    if (!KsuIoStore.canOpen()) return ""
    val id = KsuIoStore.newId()
    KsuIoStore.outputs[id] = KsuOutputStream(path, append)
    return id
}

/** Nested `ksu.pm()` API (package manager). */
class KsuPmInterface(private val context: Context) {

    @JavascriptInterface
    fun version(): Int = 1

    @JavascriptInterface
    fun listPackages(type: String): String {
        val packages = JSONArray()
        runCatching {
            context.packageManager.getInstalledApplications(0).forEach { app ->
                val system = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val include = when (type.lowercase()) {
                    "system" -> system
                    "user" -> !system
                    else -> true
                }
                if (include) packages.put(app.packageName)
            }
        }
        return packages.toString()
    }

    @JavascriptInterface
    fun getPackagesInfo(packageNamesJson: String): String {
        val result = JSONArray()
        val names = runCatching { JSONArray(packageNamesJson) }.getOrNull() ?: return "[]"
        for (i in 0 until names.length()) {
            val packageName = names.optString(i)
            val info = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
            val obj = JSONObject()
            obj.put("packageName", packageName)
            if (info == null) {
                obj.put("error", "Package not found or inaccessible")
                result.put(obj)
                continue
            }
            obj.put("appLabel", runCatching { context.packageManager.getApplicationLabel(info).toString() }.getOrDefault(packageName))
            val packageInfo = runCatching { context.packageManager.getPackageInfo(packageName, 0) }.getOrNull()
            obj.put("versionName", packageInfo?.versionName ?: "")
            obj.put(
                "versionCode",
                packageInfo?.let {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        it.longVersionCode
                    } else {
                        @Suppress("DEPRECATION")
                        it.versionCode.toLong()
                    }
                } ?: 0L,
            )
            obj.put("isSystem", (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
            obj.put("uid", info.uid)
            result.put(obj)
        }
        return result.toString()
    }
}
