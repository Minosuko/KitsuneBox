package com.minosuko.kitsunebox.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import com.minosuko.kitsunebox.i18n.tr

/** An app to compile. */
data class DexoptApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
)

enum class DexoptScope(val includeSystem: Boolean) {
    CURRENT_USER(false),
    ALL_USERS_SYSTEM(true);

    val label: String
        get() = when (this) {
            CURRENT_USER -> tr("User apps")
            ALL_USERS_SYSTEM -> tr("All apps")
        }

    val description: String
        get() = when (this) {
            CURRENT_USER -> tr("Compile third-party (non-system) apps only")
            ALL_USERS_SYSTEM -> tr("Includes system apps; takes longer")
        }
}

enum class DexoptMode(val cmd: String) {
    QUICKEN("quicken"),
    SPEED_PROFILE("speed-profile"),
    SPEED("speed");

    val label: String
        get() = when (this) {
            QUICKEN -> tr("Fast")
            SPEED_PROFILE -> tr("Hotspot")
            SPEED -> tr("Full")
        }

    val description: String
        get() = when (this) {
            QUICKEN -> tr("Only necessary verification and fast compilation; fastest")
            SPEED_PROFILE -> tr("Compile hot code using profiles; recommended for daily use")
            SPEED -> tr("Full AOT compilation; largest space usage, fastest startup")
        }
}

enum class DexoptThreads(val value: Int) {
    SYSTEM(-1),
    TWO(2),
    FOUR(4),
    EIGHT(8),
    ALL(0);

    val label: String
        get() = when (this) {
            SYSTEM -> tr("System default")
            TWO -> tr("2 threads")
            FOUR -> tr("4 threads")
            EIGHT -> tr("8 threads")
            ALL -> tr("Max")
        }
}

/** A compile job; persisted to files/dexopt/job.json, resumable after interruption. */
data class DexoptJob(
    val id: String,
    val packages: List<String>,
    val labels: Map<String, String>,
    val mode: String,
    val threads: Int,
    val scope: String,
    val done: List<String> = emptyList(),
    val failed: Map<String, String> = emptyMap(),
    val startedAt: Long = System.currentTimeMillis(),
    val status: String = "running",
) {
    val finished: Boolean get() = status == "finished"
    fun remaining(): List<String> = packages.filterNot { it in done || failed.containsKey(it) }
}

data class DexoptRuntime(
    val running: Boolean = false,
    val jobId: String? = null,
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val currentLabel: String? = null,
    val currentPackage: String? = null,
    val message: String? = null,
    val finishedAt: Long? = null,
    /** Non-null when the compile runs at the default thread count because setprop was blocked. */
    val threadNote: String? = null,
)

object DexoptStore {

    private fun file(context: Context): File =
        File(context.filesDir, "dexopt").apply { mkdirs() }.resolve("job.json")

    fun load(context: Context): DexoptJob? = runCatching {
        val f = file(context)
        if (!f.isFile) return null
        val json = JSONObject(f.readText())
        val packages = json.optJSONArray("packages")?.let { array ->
            (0 until array.length()).map { array.optString(it) }
        }.orEmpty()
        if (packages.isEmpty()) return null
        val labels = json.optJSONObject("labels")?.let { obj ->
            buildMap { obj.keys().forEach { put(it, obj.optString(it)) } }
        }.orEmpty()
        val done = json.optJSONArray("done")?.let { array ->
            (0 until array.length()).map { array.optString(it) }
        }.orEmpty()
        val failed = json.optJSONObject("failed")?.let { obj ->
            buildMap { obj.keys().forEach { put(it, obj.optString(it)) } }
        }.orEmpty()
        DexoptJob(
            id = json.optString("id"),
            packages = packages,
            labels = labels,
            mode = json.optString("mode", "speed-profile"),
            threads = json.optInt("threads", -1),
            scope = json.optString("scope", "CURRENT_USER"),
            done = done,
            failed = failed,
            startedAt = json.optLong("startedAt"),
            status = json.optString("status", "paused"),
        )
    }.getOrNull()

    fun save(context: Context, job: DexoptJob) {
        runCatching {
            val json = JSONObject().apply {
                put("id", job.id)
                put("mode", job.mode)
                put("threads", job.threads)
                put("scope", job.scope)
                put("startedAt", job.startedAt)
                put("status", job.status)
                put("packages", org.json.JSONArray(job.packages))
                put("done", org.json.JSONArray(job.done))
                put("labels", JSONObject().apply { job.labels.forEach { (k, v) -> put(k, v) } })
                put("failed", JSONObject().apply { job.failed.forEach { (k, v) -> put(k, v) } })
            }
            file(context).writeText(json.toString())
        }
    }

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}

/** Lists the apps that can be compiled (including system apps). */
suspend fun listDexoptApps(context: Context, includeSystem: Boolean): List<DexoptApp> {
    val pm = context.packageManager
    @Suppress("DEPRECATION")
    val packages = pm.getInstalledPackages(0)
    return packages.mapNotNull { info ->
        val appInfo: ApplicationInfo = info.applicationInfo ?: return@mapNotNull null
        val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        if (isSystem && !includeSystem) return@mapNotNull null
        DexoptApp(
            packageName = info.packageName,
            label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(info.packageName),
            isSystem = isSystem,
        )
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

/**
 * dex2oat compile runner: `cmd package compile` + temporary `setprop dalvik.vm.dex2oat-threads`.
 * The task runs package by package and is persisted, so it can be resumed from the remaining packages after interruption.
 */
object DexoptRunner {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(DexoptRuntime())
    val state: StateFlow<DexoptRuntime> = _state.asStateFlow()

    private var runningJob: Job? = null

    @Volatile
    private var cancelled = false

    fun isRunning(): Boolean = runningJob?.isActive == true

    fun start(context: Context, job: DexoptJob) {
        if (isRunning()) return
        cancelled = false
        DexoptStore.save(context, job.copy(status = "running"))
        runningJob = scope.launch { runJob(context.applicationContext, job) }
    }

    fun cancel(context: Context) {
        cancelled = true
        runningJob?.cancel()
        val job = DexoptStore.load(context)
        if (job != null) DexoptStore.save(context, job.copy(status = "paused"))
        _state.value = _state.value.copy(running = false, message = tr("Paused"))
    }

    private suspend fun runJob(context: Context, initial: DexoptJob) {
        val mode = DexoptMode.entries.firstOrNull { it.name == initial.mode } ?: DexoptMode.SPEED_PROFILE
        val threads = DexoptThreads.entries.firstOrNull { it.value == initial.threads } ?: DexoptThreads.SYSTEM

        val packages = initial.remaining()
        val total = packages.size
        // This run's counters start from 0; job.done/failed keep the historical cumulative values for persistence.
        // If initial.done.size were reused directly, resuming a task would show "already done > needs compile".
        var doneCount = 0
        var failedCount = 0

        val threadValue = when (threads) {
            DexoptThreads.SYSTEM -> null
            DexoptThreads.ALL -> Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            else -> threads.value
        }
        val originalThreads = if (threadValue != null) getProp("dalvik.vm.dex2oat-threads") else null
        // setprop is blocked on some ROMs; detect that up front and say so instead of letting the
        // whole compile run silently at the default thread count.
        val threadNote: String? = if (threadValue != null) {
            val applied = Shell.su("setprop dalvik.vm.dex2oat-threads $threadValue")
            if (applied.ok) {
                null
            } else {
                DiagLog.warn("dexopt", tr("Failed to set the thread count: {0}", applied.brief()))
                tr("Could not set the thread count; this ROM restricts dalvik.vm.dex2oat-threads")
            }
        } else null

        _state.value = DexoptRuntime(
            running = true,
            jobId = initial.id,
            total = total,
            done = 0,
            failed = 0,
            message = tr("Preparing to compile {0} apps", packages.size),
            threadNote = threadNote,
        )

        var job = initial
        try {
            for ((index, pkg) in packages.withIndex()) {
                if (cancelled) break
                val label = job.labels[pkg] ?: pkg
                _state.value = _state.value.copy(
                    currentPackage = pkg,
                    currentLabel = label,
                    done = doneCount,
                    failed = failedCount,
                )
                var lastError: String? = null
                // `cmd package compile` does not support `--user` (it reports unknown option and fails every time);
                // without it the current user is compiled by default, so the command can actually run.
                val result = Shell.su(
                    "cmd package compile -m ${mode.cmd} -f $pkg",
                    timeoutMs = 600_000L,
                )
                if (!result.ok) lastError = result.brief().take(400)
                job = if (lastError == null) {
                    doneCount++
                    job.copy(done = job.done + pkg)
                } else {
                    failedCount++
                    job.copy(failed = job.failed + (pkg to lastError))
                }
                // Throttle persistence: the job.json rewrite costs a disk flush, so every 5 apps
                // (plus the final one) is plenty — a crash loses at most 4 apps of bookkeeping.
                if ((index + 1) % 5 == 0 || index == packages.lastIndex) {
                    DexoptStore.save(context, job)
                }
                _state.value = _state.value.copy(
                    done = doneCount,
                    failed = failedCount,
                    message = tr("Processed {0}/{1}", index + 1, packages.size),
                )
            }
        } finally {
            if (threadValue != null) {
                // The restore must survive cancellation: if the user cancels the compile while the
                // suspend Shell.su is in flight, a CancellationException would otherwise skip the
                // dalvik.vm.dex2oat-threads reset and leave the system property pointing at the
                // compile-time thread count for every future dex2oat. Run it in NonCancellable.
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    val restore = originalThreads?.takeIf { it.isNotBlank() } ?: ""
                    Shell.su(
                        if (restore.isNotEmpty()) {
                            "setprop dalvik.vm.dex2oat-threads $restore"
                        } else {
                            "setprop dalvik.vm.dex2oat-threads 0"
                        },
                    )
                }
            }
            val finalJob = job.copy(status = if (cancelled) "paused" else "finished")
            DexoptStore.save(context, finalJob)
            if (!cancelled) {
                // Compilation finished: write a report recording the full details of this task.
                DexoptReportStore.append(
                    context,
                    DexoptReport(
                        id = finalJob.id.toLongOrNull() ?: System.currentTimeMillis(),
                        startedAt = finalJob.startedAt,
                        finishedAt = System.currentTimeMillis(),
                        scope = finalJob.scope,
                        mode = finalJob.mode,
                        threads = finalJob.threads,
                        total = finalJob.packages.size,
                        done = finalJob.done.size,
                        failed = finalJob.failed.size,
                        failedDetail = finalJob.failed,
                    ),
                )
            }
            _state.value = _state.value.copy(
                running = false,
                currentLabel = null,
                currentPackage = null,
                finishedAt = System.currentTimeMillis(),
                message = if (cancelled) tr("Paused") else tr("Compilation complete"),
            )
        }
    }

    private fun getProp(name: String): String? {
        // This only reads a property; some of it can be read without root, and if it can't be read that's fine.
        return runCatching {
            val process = ProcessBuilder("getprop", name).start()
            val text = process.inputStream.bufferedReader().use { it.readText() }.trim()
            process.waitFor()
            text.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }
}

/** dex2oat compile parameters (scope / mode / threads) persisted so the last selection is restored on the next visit. */
object DexoptPrefs {
    private const val NAME = "dexopt_prefs"

    fun loadScope(context: Context): DexoptScope =
        DexoptScope.entries.firstOrNull { it.name == prefs(context).getString("scope", null) }
            ?: DexoptScope.CURRENT_USER

    fun loadMode(context: Context): DexoptMode =
        DexoptMode.entries.firstOrNull { it.name == prefs(context).getString("mode", null) }
            ?: DexoptMode.SPEED_PROFILE

    fun loadThreads(context: Context): DexoptThreads =
        DexoptThreads.entries.firstOrNull { it.value == prefs(context).getInt("threads", -1) }
            ?: DexoptThreads.SYSTEM

    fun save(context: Context, scope: DexoptScope, mode: DexoptMode, threads: DexoptThreads) {
        prefs(context).edit {
            putString("scope", scope.name)
                .putString("mode", mode.name)
                .putInt("threads", threads.value)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
}

/** A completion report for one compile run. */
data class DexoptReport(
    val id: Long,
    val startedAt: Long,
    val finishedAt: Long,
    val scope: String,
    val mode: String,
    val threads: Int,
    val total: Int,
    val done: Int,
    val failed: Int,
    val failedDetail: Map<String, String> = emptyMap(),
)

/** Compile-report persistence; keeps at most the latest 50 entries. */
object DexoptReportStore {
    private fun file(context: Context): File =
        File(context.filesDir, "dexopt").apply { mkdirs() }.resolve("reports.json")

    fun load(context: Context): List<DexoptReport> = runCatching {
        val f = file(context)
        if (!f.isFile) return emptyList()
        val arr = org.json.JSONArray(f.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val failedDetail = o.optJSONObject("failedDetail")?.let { obj ->
                buildMap { obj.keys().forEach { put(it, obj.optString(it)) } }
            }.orEmpty()
            DexoptReport(
                id = o.optLong("id"),
                startedAt = o.optLong("startedAt"),
                finishedAt = o.optLong("finishedAt"),
                scope = o.optString("scope"),
                mode = o.optString("mode"),
                threads = o.optInt("threads"),
                total = o.optInt("total"),
                done = o.optInt("done"),
                failed = o.optInt("failed"),
                failedDetail = failedDetail,
            )
        }
    }.getOrDefault(emptyList()).let { list ->
        // Stored reports can contain duplicate ids (a re-run after a crash reuses the id);
        // duplicates collide with LazyColumn row keys. Keep the newest occurrence of each id.
        list.reversed().distinctBy { it.id }.reversed()
    }

    fun append(context: Context, report: DexoptReport) {
        runCatching {
            // Drop any earlier report with the same id before appending, so LazyColumn keys stay
            // unique and "Key ... was already used" crashes can never happen.
            val list = (load(context).filterNot { it.id == report.id } + report).takeLast(50)
            val arr = org.json.JSONArray()
            list.forEach { r ->
                arr.put(org.json.JSONObject().apply {
                    put("id", r.id)
                    put("startedAt", r.startedAt)
                    put("finishedAt", r.finishedAt)
                    put("scope", r.scope)
                    put("mode", r.mode)
                    put("threads", r.threads)
                    put("total", r.total)
                    put("done", r.done)
                    put("failed", r.failed)
                    put("failedDetail", org.json.JSONObject().apply { r.failedDetail.forEach { (k, v) -> put(k, v) } })
                })
            }
            file(context).writeText(arr.toString())
        }
    }

    /** Deletes every stored compile report. */
    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    /** Size of the stored reports file in bytes; 0 when none. */
    fun size(context: Context): Long =
        runCatching { file(context).takeIf { it.isFile }?.length() ?: 0L }.getOrDefault(0L)
}
