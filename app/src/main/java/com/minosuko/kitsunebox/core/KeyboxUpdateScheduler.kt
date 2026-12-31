package com.minosuko.kitsunebox.core

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.minosuko.kitsunebox.data.KeyboxUpdateStore
import com.minosuko.kitsunebox.data.SettingsStore
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Schedules keybox auto-updates through JobScheduler so they keep running in the background
 * without requiring the accessibility keep-alive service.
 */
object KeyboxUpdateScheduler {

    private const val JOB_ID = 0x4B42
    private const val JOB_ID_NOW = 0x4B43
    private const val FLEX_MS = 60L * 60L * 1000L

    /** Ensures the periodic job matches the current auto-update setting. */
    fun sync(context: Context) {
        val settings = SettingsStore(context).load()
        if (!settings.keyboxAutoUpdate) {
            cancel(context)
            return
        }
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val component = ComponentName(context, KeyboxUpdateJobService::class.java)
        if (scheduler.getPendingJob(JOB_ID)?.service == component) return
        val job = JobInfo.Builder(JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setPeriodic(KeyboxAutoUpdater.TTL_MS, FLEX_MS)
            .build()
        runCatching { scheduler.schedule(job) }
    }

    /** Schedules the periodic job and, when a target exists, one immediate background attempt. */
    fun enable(context: Context) {
        sync(context)
        val settings = SettingsStore(context).load()
        if (!settings.keyboxAutoUpdate || settings.savedTarget.isNullOrBlank()) return
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val component = ComponentName(context, KeyboxUpdateJobService::class.java)
        scheduler.cancel(JOB_ID_NOW)
        val nowJob = JobInfo.Builder(JOB_ID_NOW, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        runCatching { scheduler.schedule(nowJob) }
    }

    fun cancel(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        scheduler.cancel(JOB_ID)
        scheduler.cancel(JOB_ID_NOW)
    }
}

/** Runs the keybox update in the app process without needing the UI or accessibility service. */
class KeyboxUpdateJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (work?.isActive == true) {
            jobFinished(params, false)
            return false
        }
        work = scope.launch {
            var reschedule = false
            try {
                reschedule = runUpdate()
            } catch (cancelled: CancellationException) {
                reschedule = true
            } catch (t: Throwable) {
                val message = tr("Keybox update failed: {0}", t.message ?: t.javaClass.simpleName)
                val current = KeyboxUpdateStore.status.value
                KeyboxUpdateStore.record(
                    applicationContext,
                    current.lastAttemptAt,
                    ok = false,
                    result = message,
                )
                DiagLog.error("keybox-update", "background: $message")
            } finally {
                work = null
                jobFinished(params, reschedule)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    /** Returns true when the job was interrupted and should be retried. */
    private suspend fun runUpdate(): Boolean {
        val app = applicationContext
        val settings = SettingsStore(app).load()
        if (!settings.keyboxAutoUpdate) {
            KeyboxUpdateScheduler.cancel(app)
            return false
        }
        val target = settings.savedTarget?.takeIf { KeyboxInstaller.targetPathError(it) == null }
        if (target.isNullOrBlank()) {
            val message = tr("No target selected; choose a keybox target first")
            val current = KeyboxUpdateStore.status.value
            KeyboxUpdateStore.record(app, current.lastAttemptAt, ok = false, result = message)
            DiagLog.warn("keybox-update", "background: $message")
            return false
        }
        val outcome = try {
            KeyboxAutoUpdater.run(
                context = app,
                targetPath = target,
                primary = settings.keyboxPrimarySource,
                fallback = settings.keyboxFallbackSource,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            KeyboxAutoUpdater.Outcome(
                ok = false,
                message = tr("Keybox update failed: {0}", t.message ?: t.javaClass.simpleName),
            )
        }
        KeyboxUpdateStore.record(app, System.currentTimeMillis(), outcome.ok, outcome.message)
        DiagLog.info("keybox-update", "background: ${outcome.message}")
        return false
    }
}
