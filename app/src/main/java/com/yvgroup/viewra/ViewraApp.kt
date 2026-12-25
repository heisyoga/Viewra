package com.yvgroup.viewra

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.StrictMode
import android.telephony.TelephonyManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.getSystemService
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowRgb565
import coil3.request.crossfade
import com.yvgroup.viewra.core.UpdatesJob
import com.yvgroup.viewra.core.data.CrashLog
import com.yvgroup.viewra.core.data.Diagnostics
import com.yvgroup.viewra.core.data.LibraryRepository
import com.yvgroup.viewra.core.data.Profile
import com.yvgroup.viewra.core.data.SecretStore
import com.yvgroup.viewra.core.data.SettingsRepository
import com.yvgroup.viewra.core.data.StartupPrefs
import com.yvgroup.viewra.core.data.ViewraDatabase
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.net.Http
import com.yvgroup.viewra.core.playback.Downloads
import com.yvgroup.viewra.core.playback.PlaybackCoordinator
import com.yvgroup.viewra.core.provider.ContentRepository
import com.yvgroup.viewra.core.provider.YouTubeProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

class ViewraApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectActivityLeaks().detectLeakedClosableObjects().penaltyLog().build())
        AppCompatDelegate.setDefaultNightMode(StartupPrefs.theme(this).night)
        container = AppContainer(this)
        container.crashLog.install()
        container.scope.launch {
            container.settings.state.map { it.updates }.distinctUntilChanged().collect { UpdatesJob.schedule(this@ViewraApp, it) }
        }
        container.scope.launch {
            delay(10_000) // housekeeping stays out of startup
            container.library.maintain()
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val profile = container.settings.state.value.profile
        val low = profile == Profile.EFFICIENCY
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.client })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, if (low) 0.08 else 0.15).build() }
            .diskCache {
                DiskCache.Builder().directory(File(cacheDir, IMAGES)).maxSizeBytes(profile.cacheMb * MB * 3 / 4).build()
            }
            .allowRgb565(low)
            .crossfade(if (low) 0 else 150)
            .build()
    }

    companion object {
        const val IMAGES = "images"
        const val HTTP = "http"
        const val MB = 1024L * 1024
    }
}

/** Manual DI. Everything expensive is lazy so cold start only pays for what the first screen needs. */
class AppContainer(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = SettingsRepository(app, scope)
    val secrets by lazy { SecretStore(app) }
    val crashLog = CrashLog(app) { settings.state.value.diagnostics != Diagnostics.OFF }
    private val database by lazy { ViewraDatabase.create(app) }
    val library by lazy { LibraryRepository(database.library(), { settings.state.value }, scope) }

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .cache(Cache(File(app.cacheDir, ViewraApp.HTTP), settings.state.value.profile.cacheMb * ViewraApp.MB / 4))
            .addInterceptor { c ->
                c.proceed(c.request().newBuilder().header("User-Agent", "Viewra/${BuildConfig.VERSION_NAME} (Android)").build())
            }
            // Listings change slowly; a short lifetime makes back-and-forth navigation free.
            .addNetworkInterceptor { c ->
                val r = c.proceed(c.request())
                if (r.isSuccessful && r.header("Cache-Control") == null && r.header("Content-Type").orEmpty().contains("json"))
                    r.newBuilder().header("Cache-Control", "private, max-age=120").build() else r
            }
            .build()
    }
    private val http by lazy { Http(client) }

    val youTube by lazy {
        YouTubeProvider(http, { secrets.get(SecretStore.YOUTUBE_KEY) }, appIdentity(), {
            app.getSystemService<TelephonyManager>()?.networkCountryIso?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 }
                ?: Locale.getDefault().country.takeIf { it.length == 2 } ?: "ID"
        })
    }
    val content by lazy { ContentRepository(http, { settings.state.value }, library, youTube) }
    val playback by lazy { PlaybackCoordinator(app, scope, content, library, settings) }
    val downloads by lazy { Downloads(app, library) }

    /** Title and author of a YouTube link through the public oEmbed endpoint; needs no key. */
    suspend fun oEmbed(id: String, url: String): ContentItem = http.json(
        "https://www.youtube.com/oembed".toHttpUrl().newBuilder().addQueryParameter("format", "json").addQueryParameter("url", url).build(),
    ) {
        ContentItem(ContentItem.keyOf(ProviderId.YOUTUBE, id), ProviderId.YOUTUBE, id, it.getString("title"),
            creatorName = it.optString("author_name"), thumb = "https://i.ytimg.com/vi/$id/mqdefault.jpg", url = url)
    }

    /** Images and API responses only; favourites, playlists, history and downloads are untouched. */
    suspend fun clearCache() = withContext(Dispatchers.IO) {
        SingletonImageLoader.get(app).run { memoryCache?.clear(); diskCache?.clear() }
        client.cache?.evictAll()
    }

    suspend fun cacheSize(): Long = withContext(Dispatchers.IO) {
        (SingletonImageLoader.get(app).diskCache?.size ?: 0) + (client.cache?.size() ?: 0)
    }

    private fun appIdentity(): Map<String, String> {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val cert = info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray() ?: return emptyMap()
        val sha1 = MessageDigest.getInstance("SHA-1").digest(cert).joinToString("") { "%02X".format(it) }
        return mapOf("X-Android-Package" to app.packageName, "X-Android-Cert" to sha1)
    }
}

val Context.container: AppContainer get() = (applicationContext as ViewraApp).container
