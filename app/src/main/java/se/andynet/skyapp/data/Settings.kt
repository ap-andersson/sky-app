package se.andynet.skyapp.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { AUTO, LIGHT, DARK }

/** Base URLs default to the public hosts (PLAN.md D3). */
object Defaults {
    const val ADSB_URL = "https://adsb.andynet.se"
    const val AIRBAND_URL = "https://airband.andynet.se"
    const val HISTORY_URL = "https://skyhistory.eu"
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.AUTO,
    val adsbUrl: String = Defaults.ADSB_URL,
    val airbandUrl: String = Defaults.AIRBAND_URL,
    val historyUrl: String = Defaults.HISTORY_URL,
)

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val ADSB_URL = stringPreferencesKey("adsb_url")
        val AIRBAND_URL = stringPreferencesKey("airband_url")
        val HISTORY_URL = stringPreferencesKey("history_url")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            theme = p[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.AUTO,
            adsbUrl = p[Keys.ADSB_URL] ?: Defaults.ADSB_URL,
            airbandUrl = p[Keys.AIRBAND_URL] ?: Defaults.AIRBAND_URL,
            historyUrl = p[Keys.HISTORY_URL] ?: Defaults.HISTORY_URL,
        )
    }

    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.THEME] = mode.name }

    suspend fun setAdsbUrl(url: String) = context.dataStore.edit { it[Keys.ADSB_URL] = url.trim().trimEnd('/') }
    suspend fun setAirbandUrl(url: String) = context.dataStore.edit { it[Keys.AIRBAND_URL] = url.trim().trimEnd('/') }
    suspend fun setHistoryUrl(url: String) = context.dataStore.edit { it[Keys.HISTORY_URL] = url.trim().trimEnd('/') }

    suspend fun resetUrls() = context.dataStore.edit {
        it.remove(Keys.ADSB_URL); it.remove(Keys.AIRBAND_URL); it.remove(Keys.HISTORY_URL)
    }
}
