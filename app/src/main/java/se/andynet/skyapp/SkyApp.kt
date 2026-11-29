package se.andynet.skyapp

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import se.andynet.skyapp.data.Http
import se.andynet.skyapp.data.SettingsRepository

/** Holds the app-wide singletons. Small enough that no DI framework is needed. */
class SkyApp : Application(), SingletonImageLoader.Factory {
    lateinit var settings: SettingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
    }

    val http get() = Http.client

    /** Coil loads images through our OkHttp client, so they carry the app's User-Agent. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.client })) }
            .crossfade(true)
            .build()
}
