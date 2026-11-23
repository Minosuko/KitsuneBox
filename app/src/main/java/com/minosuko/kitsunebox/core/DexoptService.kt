package com.minosuko.kitsunebox.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.minosuko.kitsunebox.MainActivity
import com.minosuko.kitsunebox.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.minosuko.kitsunebox.i18n.tr

/**
 * Foreground service for dex2oat: holds a foreground notification during compilation to reduce the chance of being killed by the system.
 * The notification also attempts to write Xiaomi "focus notification / super island" and ColorOS "fluid cloud" extras;
 * unsupported systems silently ignore them, without affecting compilation.
 */
class DexoptService : Service() {

    companion object {
        private const val CHANNEL_ID = "dexopt"
        private const val NOTIFICATION_ID = 0x2E01

        fun start(context: Context) {
            val intent = Intent(context, DexoptService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, DexoptService::class.java)) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collector: Job? = null
    private var sawRunning = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification(DexoptRuntime(message = tr("Preparing to compile…"))))
        collector = scope.launch {
            DexoptRunner.state.collect { runtime ->
                if (runtime.running) sawRunning = true
                val manager = getSystemService(NotificationManager::class.java)
                runCatching { manager.notify(NOTIFICATION_ID, buildNotification(runtime)) }
                if (sawRunning && !runtime.running) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    stopSelf()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // When the same service is reused (the previous stopSelf has not fully destroyed it), onCreate is not re-run,
        // but the notification has already been removed in stopForeground — here the foreground notification is re-held and state reset,
        // otherwise a second / resumed compile would hit "unable to create notification".
        sawRunning = false
        startForeground(NOTIFICATION_ID, buildNotification(DexoptRuntime(message = tr("Preparing to compile…"))))
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        collector?.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                tr("dex2oat Compile"),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = tr("Show dex2oat compilation progress")
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(runtime: DexoptRuntime): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (runtime.running) tr("dex2oat compiling") else tr("dex2oat finished")
        val text = when {
            runtime.running && runtime.currentLabel != null ->
                "${runtime.currentLabel} · ${runtime.done + runtime.failed}/${runtime.total}"
            runtime.message != null -> runtime.message
            else -> tr("Preparing")
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_dexopt)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(runtime.running)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        if (runtime.total > 0) {
            builder.setProgress(runtime.total, runtime.done + runtime.failed, false)
            builder.setSubText("${runtime.done + runtime.failed}/${runtime.total}")
        } else {
            builder.setProgress(0, 0, runtime.running)
        }

        // Note: deliberately do not write vendor "island" extras (miui.focus.param / com.oplus.*).
        // Previously, after writing community fields, Xiaomi's SystemUI crashed repeatedly when parsing the notification extras
        // because it referenced unregistered image/action resources. A purely standard notification is enough to show progress safely.
        return builder.build()
    }
}

/** An accessibility service used only to raise the process priority; it performs no UI operations. */
class KeepAliveService : android.accessibilityservice.AccessibilityService() {
    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}
