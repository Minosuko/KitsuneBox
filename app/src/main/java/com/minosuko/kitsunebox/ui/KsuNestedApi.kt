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
    private val store = KsuIoStore()

    private val fileInputStream = KsuFileInputStreamApi(store)
    private val fileOutputStream = KsuFileOutputStreamApi(store)
    private val randomAccessFile = KsuRandomAccessApi(store)

    @JavascriptInterface
    fun version(): Int = KSU_IO_VERSION

    private companion object {
        const val KSU_IO_VERSION = 1
    }

    @JavascriptInterface
    fun File(path: String): KsuFileApi = KsuFileApi(path, store)

    @JavascriptInterface
    fun FileInputStream(): KsuFileInputStreamApi = fileInputStream

    @JavascriptInterface
    fun FileOutputStream(): KsuFileOutputStreamApi = fileOutputStream

    @JavascriptInterface
    fun RandomAccessFile(): KsuRandomAccessApi = randomAccessFile

    /** Closes every stream the page left open. */
    fun dispose() {
        store.closeAll()
    }
}

/** Maximum number of simultaneously open streams, matching KernelSU. */
private const val MAX_OPEN_STREAMS = 50
private const val MAX_BUFFERED_FILE = 16 * 1024 * 1024

internal class KsuIoStore {
    val inputs = ConcurrentHashMap<String, ByteArrayInputStream>()
    val outputs = ConcurrentHashMap<String, KsuOutputStream>()
    val randomAccess = ConcurrentHashMap<String, KsuRandomAccess>()

    private var closed = false

    @Synchronized
    fun <T : Any> open(handles: MutableMap<String, T>, create: () -> T?): String {
        if (closed || inputs.size + outputs.size + randomAccess.size >= MAX_OPEN_STREAMS) return ""
        val handle = create() ?: return ""
        val id = UUID.randomUUID().toString()
        handles[id] = handle
        return id
    }

    @Synchronized
    fun closeAll() {
        closed = true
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
class KsuFileApi internal constructor(private val path: String, private val store: KsuIoStore) {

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
    fun newInputStream(): String = store.registerInputStream(path)

    /** Registers a write stream for this file and returns its id. */
    @JavascriptInterface
    fun newOutputStream(append: Boolean): String = store.registerOutputStream(path, append)

    @JavascriptInterface
    fun newOutputStream(): String = store.registerOutputStream(path, false)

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
class KsuFileInputStreamApi internal constructor(private val store: KsuIoStore) {

    @JavascriptInterface
    fun open(path: String): String = store.registerInputStream(path)

    @JavascriptInterface
    fun read(id: String): String = read(id, DEFAULT_CHUNK)

    @JavascriptInterface
    fun read(id: String, maxBytes: Int): String {
        val stream = store.inputs[id] ?: return ""
        if (maxBytes <= 0) return ""
        val size = maxBytes.coerceAtMost(MAX_CHUNK)
        val buffer = ByteArray(size)
        val read = runCatching { synchronized(stream) { stream.read(buffer) } }.getOrDefault(-1)
        if (read <= 0) return ""
        return Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
    }

    @JavascriptInterface
    fun available(id: String): Int {
        val stream = store.inputs[id] ?: return 0
        return runCatching { synchronized(stream) { stream.available() } }.getOrDefault(0)
    }

    @JavascriptInterface
    fun close(id: String): Boolean {
        val stream = store.inputs.remove(id) ?: return false
        runCatching { stream.close() }
        return true
    }

    internal companion object {
        const val DEFAULT_CHUNK = 8 * 1024
        const val MAX_CHUNK = 64 * 1024
    }
}

/** `ksu.io().FileOutputStream()`: base64 chunks, string ids, flushed to disk on close. */
class KsuFileOutputStreamApi internal constructor(private val store: KsuIoStore) {

    @JavascriptInterface
    fun open(path: String): String = store.registerOutputStream(path, false)

    @JavascriptInterface
    fun open(path: String, append: Boolean): String = store.registerOutputStream(path, append)

    @JavascriptInterface
    fun writeByte(id: String, b: Int): Boolean {
        return store.outputs[id]?.write(byteArrayOf(b.toByte())) ?: false
    }

    @JavascriptInterface
    fun write(id: String, base64: String): Boolean {
        val stream = store.outputs[id] ?: return false
        if (base64.length > MAX_BUFFERED_FILE * 2) return false
        val bytes = runCatching { Base64.decode(base64, Base64.NO_WRAP) }.getOrNull() ?: return false
        return stream.write(bytes)
    }

    @JavascriptInterface
    fun flush(id: String): Boolean = store.outputs[id]?.commit() ?: false

    @JavascriptInterface
    fun close(id: String): Boolean {
        val stream = store.outputs.remove(id) ?: return false
        return stream.commit()
    }
}

/** `ksu.io().RandomAccessFile()` backed by an in-memory copy of the file. */
class KsuRandomAccessApi internal constructor(private val store: KsuIoStore) {

    @JavascriptInterface
    fun open(path: String, mode: String): String = store.open(store.randomAccess) {
        if (mode !in setOf("r", "rw", "rws", "rwd")) null
        else KsuRandomAccess(path, mode).takeIf { it.load() }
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
        return handle.seek(pos)
    }

    @JavascriptInterface
    fun getFilePointer(id: String): Long = handle(id)?.pointer?.toLong() ?: -1L

    @JavascriptInterface
    fun length(id: String): Long = handle(id)?.length?.toLong() ?: -1L

    @JavascriptInterface
    fun setLength(id: String, newLength: Long): Boolean {
        val handle = handle(id) ?: return false
        return handle.setLength(newLength)
    }

    @JavascriptInterface
    fun close(id: String): Boolean {
        val handle = store.randomAccess.remove(id) ?: return false
        return handle.commit()
    }

    private fun handle(id: String): KsuRandomAccess? = store.randomAccess[id]
}

/** Buffered write stream; the whole payload is written as root (base64) when it is closed. */
internal class KsuOutputStream(private val path: String) {
    private val buffer = ByteArrayOutputStream()
    private var failed = false

    @Synchronized
    fun write(bytes: ByteArray): Boolean {
        if (failed || bytes.size > MAX_BUFFERED_FILE) return false
        if (bytes.size > MAX_BUFFERED_FILE - buffer.size() && !commit()) return false
        buffer.write(bytes)
        return true
    }

    @Synchronized
    fun commit(): Boolean {
        if (failed) return false
        if (buffer.size() == 0) return true
        val written = runBlocking { Shell.suWriteBase64(path, buffer.toByteArray(), append = true) }.ok
        buffer.reset()
        failed = !written
        return written
    }
}

/** In-memory random-access file; changes are written back to disk when the handle is closed. */
internal class KsuRandomAccess(private val path: String, private val mode: String) {
    private var data: ByteArray = ByteArray(0)
    var pointer: Int = 0
        private set

    private val writable: Boolean = mode != "r"
    private var dirty = false

    var length: Int = 0
        private set

    fun load(): Boolean {
        val bytes = runBlocking { Shell.suReadBytes(path) }
        if (bytes != null) {
            if (bytes.size > MAX_BUFFERED_FILE) return false
            data = bytes
            length = bytes.size
            return true
        }
        val quoted = shQuote(path)
        return writable && runBlocking { Shell.su("test ! -e $quoted && : > $quoted", sensitive = true) }.ok
    }

    @Synchronized
    fun commit(): Boolean = !dirty || runBlocking {
        Shell.suWriteBase64(path, if (data.size == length) data else data.copyOf(length))
    }.ok

    @Synchronized
    fun readOne(): Int {
        if (pointer >= length) return -1
        return data[pointer++].toInt() and 0xFF
    }

    @Synchronized
    fun readBytes(count: Int): ByteArray {
        if (count <= 0 || pointer >= length) return ByteArray(0)
        val start = pointer
        val end = start + minOf(count, length - start)
        pointer = end
        return data.copyOfRange(start, end)
    }

    @Synchronized
    fun readLine(): String? {
        if (pointer >= length) return null
        val line = StringBuilder()
        while (pointer < length) {
            val byte = data[pointer++].toInt() and 0xFF
            if (byte == '\n'.code) break
            if (byte == '\r'.code) {
                if (pointer < length && data[pointer] == '\n'.code.toByte()) pointer++
                break
            }
            line.append(byte.toChar())
        }
        return line.toString()
    }

    @Synchronized
    fun <T> readTyped(block: (DataInputStream) -> T): T? = runCatching {
        check(pointer < length)
        val start = pointer
        val source = ByteArrayInputStream(data, start, length - start)
        val input = DataInputStream(source)
        block(input).also { pointer = length - source.available() }
    }.getOrNull()

    @Synchronized
    fun write(bytes: ByteArray) {
        if (!writable || bytes.isEmpty() || bytes.size > MAX_BUFFERED_FILE - pointer) return
        val end = pointer + bytes.size
        ensureCapacity(end)
        if (pointer > length) data.fill(0, length, pointer)
        System.arraycopy(bytes, 0, data, pointer, bytes.size)
        length = maxOf(length, end)
        pointer = end
        dirty = true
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
    fun seek(position: Long): Boolean {
        if (position !in 0L..MAX_BUFFERED_FILE.toLong()) return false
        pointer = position.toInt()
        return true
    }

    @Synchronized
    fun setLength(newLength: Long): Boolean {
        if (!writable || newLength !in 0L..MAX_BUFFERED_FILE.toLong()) return false
        val size = newLength.toInt()
        if (size < length) pointer = pointer.coerceAtMost(size)
        if (size > length) {
            ensureCapacity(size)
            data.fill(0, length, size)
        }
        if (size != length) {
            length = size
            dirty = true
        }
        return true
    }

    private fun ensureCapacity(size: Int) {
        if (size > data.size) {
            data = data.copyOf(maxOf(size, data.size * 2).coerceAtMost(MAX_BUFFERED_FILE))
        }
    }
}

/** Registers a buffered read stream over [path] and returns its id, or "" when it cannot be opened. */
private fun KsuIoStore.registerInputStream(path: String): String = open(inputs) {
    runBlocking { Shell.suReadBytes(path) }?.takeIf { it.size <= MAX_BUFFERED_FILE }?.let(::ByteArrayInputStream)
}

/** Registers a buffered write stream for [path] and returns its id, or "" when too many are open. */
private fun KsuIoStore.registerOutputStream(path: String, append: Boolean): String = open(outputs) {
    val redirect = if (append) ">>" else ">"
    val result = runBlocking { Shell.su(": $redirect ${shQuote(path)}", sensitive = true) }
    if (result.ok) KsuOutputStream(path) else null
}

/** Nested `ksu.pm()` API (package manager). */
class KsuPmInterface internal constructor(private val context: Context, private val shell: WebUiShell) {
    private data class InstalledApp(val name: String, val uid: Int, val version: Long, val system: Boolean)

    private val packageManager = context.packageManager
    private val currentUser = android.os.Process.myUid() / 100_000
    private val userIdPattern = Regex("""UserInfo\{(\d+):""")
    private val packagePattern = Regex("""^package:(\S+)\s+versionCode:(\d+)\s+uid:(\d+)$""")
    private var cachedApps = emptyList<InstalledApp>()
    private var scannedAt = -30_000L

    private fun installedApps(): List<InstalledApp> {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - scannedAt < 30_000L) return cachedApps
        val local = packageManager.getInstalledPackages(0).mapNotNull { pkg ->
            val info = pkg.applicationInfo ?: return@mapNotNull null
            InstalledApp(pkg.packageName, info.uid, pkg.longVersionCode, info.flags and ApplicationInfo.FLAG_SYSTEM != 0)
        }
        val users = runBlocking { shell.exec("cmd user list") }.out
        val otherUsers = userIdPattern.findAll(users).mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it != currentUser }.distinct()
        val other = otherUsers.flatMap { user ->
            val result = runBlocking {
                shell.exec("cmd package list packages -s --user $user; echo ---; " +
                    "cmd package list packages -U --show-versioncode --user $user")
            }.out
            val system = result.substringBefore("---").lineSequence().mapNotNull {
                it.trim().takeIf { line -> line.startsWith("package:") }?.substringAfter(':')
            }.toSet()
            result.substringAfter("---", "").lineSequence().mapNotNull { line ->
                val match = packagePattern.matchEntire(line.trim()) ?: return@mapNotNull null
                val (name, version, uid) = match.destructured
                val fullUid = uid.toIntOrNull() ?: return@mapNotNull null
                InstalledApp(name, fullUid, version.toLongOrNull() ?: 0, name in system)
            }
        }.toList()
        scannedAt = now
        cachedApps = local + other
        return cachedApps
    }

    @JavascriptInterface
    fun version(): Int = 1

    @JavascriptInterface
    fun listPackages(type: String): String {
        val filter = type.lowercase()
        val packages = installedApps().filter {
            when (filter) {
                "system" -> it.system
                "user" -> !it.system
                else -> true
            }
        }.map { it.name }.distinct().sorted()
        return JSONArray(packages).toString()
    }

    @JavascriptInterface
    fun getPackagesInfo(packageNamesJson: String): String = packagesInfo(packageNamesJson, allUsers = true)

    internal fun packagesInfo(packageNamesJson: String, allUsers: Boolean): String {
        val result = JSONArray()
        val names = runCatching { JSONArray(packageNamesJson) }.getOrNull() ?: return "[]"
        val installed = installedApps().groupBy { it.name }
        for (i in 0 until names.length()) {
            val packageName = names.optString(i)
            val candidates = installed[packageName].orEmpty()
            if (candidates.isEmpty()) {
                result.put(JSONObject().put("packageName", packageName).put("error", "Package not found or inaccessible"))
                continue
            }
            val packageInfo = runCatching {
                packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES)
            }.getOrNull()
            val label = packageInfo?.applicationInfo?.let {
                runCatching { packageManager.getApplicationLabel(it).toString() }.getOrNull()
            } ?: packageName
            val entries = if (allUsers) candidates else candidates.take(1)
            entries.forEach { app ->
                result.put(JSONObject().apply {
                    put("packageName", packageName)
                    put("appLabel", label)
                    put("versionName", packageInfo?.versionName.orEmpty())
                    put("versionCode", app.version)
                    put("isSystem", app.system)
                    put("uid", app.uid)
                    if (allUsers) put("userId", app.uid / 100_000)
                })
            }
        }
        return result.toString()
    }
}
