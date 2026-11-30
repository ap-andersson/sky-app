package se.andynet.skyapp.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { AUTO, LIGHT, DARK }

/** Fields that can be shown in an aircraft's map label, in display order. */
enum class LabelField(val title: String) {
    CALLSIGN("Callsign"),
    ROUTE("Route"),
    REGISTRATION("Registration"),
    TYPE("Type"),
    ALTITUDE("Altitude"),
    SPEED("Speed"),
    VERTICAL_RATE("Vertical rate"),
    SQUAWK("Squawk"),
}

enum class LabelPreset(val title: String, val fields: Set<LabelField>) {
    NONE("None", emptySet()),
    MINIMAL("Minimal", setOf(LabelField.CALLSIGN)),
    STANDARD("Standard", setOf(LabelField.CALLSIGN, LabelField.ALTITUDE)),
    DETAILED("Detailed", setOf(LabelField.CALLSIGN, LabelField.ROUTE, LabelField.TYPE, LabelField.ALTITUDE, LabelField.SPEED)),
}

/** Base URLs default to the public hosts (PLAN.md D3). */
object Defaults {
    const val ADSB_URL = "https://adsb.andynet.se"
    const val AIRBAND_URL = "https://airband.andynet.se"
    const val HISTORY_URL = "https://skyhistory.eu"
    const val ICON_SCALE = 1.0f
    const val TRAIL_SECONDS = 90
    const val MAX_TRAIL_SECONDS = 300
    const val TRAIL_STEP_SECONDS = 30
    /** Heading line lengths to choose from, in minutes (0 = off). PLAN.md D29. */
    val HEADING_LINE_MINUTES = listOf(0, 1, 2, 5, 10, 15, 20, 30)
    val LABEL_FIELDS = LabelPreset.STANDARD.fields
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.AUTO,
    val adsbUrl: String = Defaults.ADSB_URL,
    val airbandUrl: String = Defaults.AIRBAND_URL,
    val historyUrl: String = Defaults.HISTORY_URL,
    val iconScale: Float = Defaults.ICON_SCALE,
    /** Trail length in seconds. 0 hides trails (the selected aircraft still shows its track). */
    val trailSeconds: Int = Defaults.TRAIL_SECONDS,
    val labelFields: Set<LabelField> = Defaults.LABEL_FIELDS,
    /** Show ground vehicles, towers and obstacles (ADS-B category C). Off by default. */
    val showGroundObjects: Boolean = false,
    /** Dashed line ahead of the selected plane: where it gets in this many minutes. 0 = off. */
    val headingLineMinutes: Int = 0,
    /** Aircraft outside the map filter: dimmed (grey, no label) instead of hidden. PLAN.md D40. */
    val dimFiltered: Boolean = false,
)

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val ADSB_URL = stringPreferencesKey("adsb_url")
        val AIRBAND_URL = stringPreferencesKey("airband_url")
        val HISTORY_URL = stringPreferencesKey("history_url")
        val ICON_SCALE = floatPreferencesKey("icon_scale")
        val TRAIL_SECONDS = intPreferencesKey("trail_seconds")
        val LABEL_FIELDS = stringPreferencesKey("label_fields")
        val SHOW_GROUND_OBJECTS = booleanPreferencesKey("show_ground_objects")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        val HEADING_LINE_MINUTES = intPreferencesKey("heading_line_minutes")
        val UNKNOWN_TYPES = stringPreferencesKey("unknown_types")
        val DIM_FILTERED = booleanPreferencesKey("dim_filtered")
        val MAP_FILTER = stringPreferencesKey("map_filter")
        val SAVED_FILTERS = stringPreferencesKey("saved_filters")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p -> p.toSettings() }

    private fun Preferences.toSettings() = AppSettings(
        theme = this[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.AUTO,
        adsbUrl = this[Keys.ADSB_URL] ?: Defaults.ADSB_URL,
        airbandUrl = this[Keys.AIRBAND_URL] ?: Defaults.AIRBAND_URL,
        historyUrl = this[Keys.HISTORY_URL] ?: Defaults.HISTORY_URL,
        iconScale = this[Keys.ICON_SCALE] ?: Defaults.ICON_SCALE,
        trailSeconds = (this[Keys.TRAIL_SECONDS] ?: Defaults.TRAIL_SECONDS).let { v ->
            // Fixed steps (PLAN.md D18); older saved values are snapped onto them.
            val step = Defaults.TRAIL_STEP_SECONDS
            ((v + step / 2) / step * step).coerceIn(0, Defaults.MAX_TRAIL_SECONDS)
        },
        labelFields = this[Keys.LABEL_FIELDS]?.let { s ->
            s.split(',').mapNotNull { n -> LabelField.entries.firstOrNull { it.name == n } }.toSet()
        } ?: Defaults.LABEL_FIELDS,
        showGroundObjects = this[Keys.SHOW_GROUND_OBJECTS] ?: false,
        headingLineMinutes = (this[Keys.HEADING_LINE_MINUTES] ?: 0).takeIf { it in Defaults.HEADING_LINE_MINUTES } ?: 0,
        dimFiltered = this[Keys.DIM_FILTERED] ?: false,
    )

    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.THEME] = mode.name }

    suspend fun setAdsbUrl(url: String) = context.dataStore.edit { it[Keys.ADSB_URL] = url.cleanUrl() }
    suspend fun setAirbandUrl(url: String) = context.dataStore.edit { it[Keys.AIRBAND_URL] = url.cleanUrl() }
    suspend fun setHistoryUrl(url: String) = context.dataStore.edit { it[Keys.HISTORY_URL] = url.cleanUrl() }

    suspend fun resetUrls() = context.dataStore.edit {
        it.remove(Keys.ADSB_URL); it.remove(Keys.AIRBAND_URL); it.remove(Keys.HISTORY_URL)
    }

    suspend fun setIconScale(scale: Float) = context.dataStore.edit { it[Keys.ICON_SCALE] = scale }
    suspend fun setTrailSeconds(s: Int) = context.dataStore.edit { it[Keys.TRAIL_SECONDS] = s }
    suspend fun setLabelFields(fields: Set<LabelField>) = context.dataStore.edit {
        it[Keys.LABEL_FIELDS] = fields.joinToString(",") { f -> f.name }
    }

    suspend fun setHeadingLineMinutes(m: Int) = context.dataStore.edit { it[Keys.HEADING_LINE_MINUTES] = m }

    suspend fun setShowGroundObjects(show: Boolean) = context.dataStore.edit { it[Keys.SHOW_GROUND_OBJECTS] = show }

    /** History searches, newest first (PLAN.md D25). */
    val recentSearches: Flow<List<RecentSearch>> = context.dataStore.data.map { p ->
        p[Keys.RECENT_SEARCHES]?.let { RecentSearch.decodeList(it) }.orEmpty()
    }

    suspend fun addRecentSearch(search: RecentSearch) = context.dataStore.edit { p ->
        val list = p[Keys.RECENT_SEARCHES]?.let { RecentSearch.decodeList(it) }.orEmpty()
        val next = (listOf(search) + list.filter { it != search }).take(RecentSearch.MAX)
        p[Keys.RECENT_SEARCHES] = RecentSearch.encodeList(next)
    }

    /** Types the icon table didn't know, most seen first (PLAN.md D33). */
    val unknownTypes: Flow<List<UnknownType>> = context.dataStore.data.map { p ->
        p[Keys.UNKNOWN_TYPES]?.let { UnknownType.decode(it) }.orEmpty()
    }

    /** Adds sightings: [seen] maps type → (desc, category, aircraft count). */
    suspend fun addUnknownTypes(seen: Map<String, Triple<String?, String?, Int>>) = context.dataStore.edit { p ->
        val now = System.currentTimeMillis()
        val byType = p[Keys.UNKNOWN_TYPES]?.let { UnknownType.decode(it) }.orEmpty().associateBy { it.type }.toMutableMap()
        for ((type, v) in seen) {
            val old = byType[type]
            byType[type] = UnknownType(type, v.first ?: old?.desc, v.second ?: old?.category, (old?.count ?: 0) + v.third, now)
        }
        val list = byType.values.sortedWith(compareByDescending<UnknownType> { it.count }.thenByDescending { it.lastSeenMs })
            .take(UnknownType.MAX)
        p[Keys.UNKNOWN_TYPES] = UnknownType.encode(list)
    }

    suspend fun setDimFiltered(dim: Boolean) = context.dataStore.edit { it[Keys.DIM_FILTERED] = dim }

    /** The map filter, kept across restarts (PLAN.md D37). */
    val mapFilter: Flow<MapFilter> = context.dataStore.data.map { p ->
        p[Keys.MAP_FILTER]?.let { runCatching { Http.json.decodeFromString(MapFilter.serializer(), it) }.getOrNull() } ?: MapFilter()
    }

    suspend fun setMapFilter(f: MapFilter) = context.dataStore.edit { it[Keys.MAP_FILTER] = Http.json.encodeToString(MapFilter.serializer(), f) }

    /** Named filters from the rule editor, in the user's order (PLAN.md D41). */
    val savedFilters: Flow<List<SavedFilter>> = context.dataStore.data.map { p ->
        p[Keys.SAVED_FILTERS]?.let { SavedFilter.decodeList(it) }.orEmpty()
    }

    /** Adds [f], or replaces the filter with the same id in place. */
    suspend fun putSavedFilter(f: SavedFilter) = context.dataStore.edit { p ->
        val list = p[Keys.SAVED_FILTERS]?.let { SavedFilter.decodeList(it) }.orEmpty()
        val next = if (list.any { it.id == f.id }) list.map { if (it.id == f.id) f else it } else list + f
        p[Keys.SAVED_FILTERS] = SavedFilter.encodeList(next)
    }

    suspend fun deleteSavedFilter(id: String) = context.dataStore.edit { p ->
        val list = p[Keys.SAVED_FILTERS]?.let { SavedFilter.decodeList(it) }.orEmpty()
        p[Keys.SAVED_FILTERS] = SavedFilter.encodeList(list.filter { it.id != id })
    }

    suspend fun clearUnknownTypes() = context.dataStore.edit { it.remove(Keys.UNKNOWN_TYPES) }

    suspend fun clearRecentSearches() = context.dataStore.edit { it.remove(Keys.RECENT_SEARCHES) }

    private fun String.cleanUrl() = trim().trimEnd('/')
}
