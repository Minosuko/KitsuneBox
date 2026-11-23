package com.minosuko.kitsunebox

import android.app.Application
import android.content.res.Configuration
import android.util.Log
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.minosuko.kitsunebox.core.CrashStore
import com.minosuko.kitsunebox.core.DiagLog
import com.minosuko.kitsunebox.i18n.I18n
import com.minosuko.kitsunebox.i18n.tr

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
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        I18n.onSystemLocaleChanged()
    }
}
