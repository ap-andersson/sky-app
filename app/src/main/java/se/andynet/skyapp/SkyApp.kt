package se.andynet.skyapp

import android.app.Application
import se.andynet.skyapp.data.Http
import se.andynet.skyapp.data.SettingsRepository

/** Holds the app-wide singletons. Small enough that no DI framework is needed. */
class SkyApp : Application() {
    lateinit var settings: SettingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
    }

    val http get() = Http.client
}
