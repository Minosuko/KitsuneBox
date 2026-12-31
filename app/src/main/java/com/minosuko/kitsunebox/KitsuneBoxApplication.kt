package com.minosuko.kitsunebox

import android.app.Application
import android.content.res.Configuration
import android.util.Log
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.minosuko.kitsunebox.core.CrashStore
import com.minosuko.kitsunebox.core.KeyboxUpdateScheduler
import com.minosuko.kitsunebox.data.KeyboxRepository
import com.minosuko.kitsunebox.data.KeyboxUpdateStore
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.i18n.I18n
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.coroutines.runBlocking
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiLucide

class KitsuneBoxApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        I18n.init(this)
        // Module-repo thumbnails load over the network: register the OkHttp fetcher on the
        // singleton Coil ImageLoader (Coil 3 does not include a network fetcher by default).
        // The client keeps a 64 MB HTTP disk cache, so scrolling the repo re-serves thumbnails
        // (and any 304-revalidated requests) from disk instead of re-downloading them.
        SingletonImageLoader.setSafe { context ->
            val cachedClient = okhttp3.OkHttpClient.Builder()
                .cache(
                    okhttp3.Cache(
                        java.io.File(context.cacheDir, "image_http_cache"),
                        64L * 1024 * 1024,
                    ),
                )
                .build()
            ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = cachedClient)) }
                .build()
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                DiagLog.error("crash", tr("Uncaught exception"), throwable)
                CrashStore.write(
                    this,
                    DiagLog.dump(tr("Crash report {0}", BuildConfig.VERSION_NAME)) + "\n\n" + Log.getStackTraceString(throwable),
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
        warmUpIcons()
        // RKP device-source cache: load at process start so a refresh does not re-query dozens
        // of entries for their manufacturer fields.
        KeyboxRepository.initBrandCache(this)
        // Keybox auto-update status + background JobScheduler (no accessibility service needed).
        KeyboxUpdateStore.init(this)
        KeyboxUpdateScheduler.sync(this)
    }

    /**
     * Decodes the Lucide vectors used by the shell, Home and the most common actions ahead of time on a
     * background thread so the first frame of those screens does not wait on XML parsing.
     */
    private fun warmUpIcons() {
        val context = applicationContext
        Thread({
            runCatching { runBlocking { MochiLucide.preload(context) } }
            val names = listOf(
                "house", "key", "settings", "shield-check", "box",
                "file-text", "rotate-cw", "info", "circle-exclamation-point",
                "code-xml", "copy", "chevron-right",
            )
            names.forEach { name ->
                runCatching { MochiLucide.vector(context, name, MochiIconStyle.Outline) }
                runCatching { MochiLucide.vector(context, name, MochiIconStyle.Filled) }
            }
        }, "icon-warmup").start()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        I18n.onSystemLocaleChanged()
    }
}
