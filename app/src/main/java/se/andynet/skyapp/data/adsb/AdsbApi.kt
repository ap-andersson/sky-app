package se.andynet.skyapp.data.adsb

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import se.andynet.skyapp.data.Http

/** The parts of tar1090's receiver.json the app uses. */
data class Receiver(
    val refreshMs: Long,
    val lat: Double?,
    val lon: Double?,
    val haveTraces: Boolean,
    val version: String?,
)

/**
 * One aircraft from aircraft.json. The raw object is kept so the detail screen
 * can show every field, while the map uses the typed accessors below.
 */
class Aircraft(val raw: JsonObject) {
    val hex: String = raw.str("hex") ?: ""
    val callsign: String? = raw.str("flight")?.trim()?.ifEmpty { null }
    val registration: String? = raw.str("r")
    val typeCode: String? = raw.str("t")
    val description: String? = raw.str("desc")
    val lat: Double? = raw.num("lat")
    val lon: Double? = raw.num("lon")
    val track: Double? = raw.num("track") ?: raw.num("true_heading") ?: raw.num("mag_heading")
    val onGround: Boolean = raw.str("alt_baro") == "ground"
    /** Barometric altitude in feet, falling back to geometric. Null when on the ground or unknown. */
    val altitude: Int? = if (onGround) null else (raw.num("alt_baro") ?: raw.num("alt_geom"))?.toInt()
    val groundSpeed: Double? = raw.num("gs")
    val verticalRate: Int? = (raw.num("baro_rate") ?: raw.num("geom_rate"))?.toInt()
    val squawk: String? = raw.str("squawk")
    val seenPos: Double? = raw.num("seen_pos")
    val distanceNm: Double? = raw.num("r_dst")
    val dbFlags: Int = raw.num("dbFlags")?.toInt() ?: 0

    val hasPosition get() = lat != null && lon != null
    val isMilitary get() = dbFlags and 1 != 0
}

/** A point on a trail. [alt] is in feet, null on the ground. [t] is epoch seconds. */
data class TrailPoint(val lat: Double, val lon: Double, val alt: Int?, val onGround: Boolean, val t: Double)

class AdsbApi(private val baseUrl: () -> String) {

    suspend fun receiver(): Receiver {
        val o = Http.json.parseToJsonElement(Http.getText("${baseUrl()}/data/receiver.json")).jsonObject
        return Receiver(
            refreshMs = o.num("refresh")?.toLong()?.coerceIn(500, 10_000) ?: 1000,
            lat = o.num("lat"),
            lon = o.num("lon"),
            haveTraces = (o["haveTraces"] as? JsonPrimitive)?.booleanOrNull ?: false,
            version = o.str("version"),
        )
    }

    /** Returns the server's "now" (epoch seconds) and the aircraft list. */
    suspend fun aircraft(): Pair<Double, List<Aircraft>> {
        val o = Http.json.parseToJsonElement(Http.getText("${baseUrl()}/data/aircraft.json")).jsonObject
        val now = o.num("now") ?: (System.currentTimeMillis() / 1000.0)
        val list = o["aircraft"]?.jsonArray.orEmpty().mapNotNull { (it as? JsonObject)?.let(::Aircraft) }
        return now to list.filter { it.hex.isNotEmpty() }
    }

    /**
     * The recent trace of one aircraft (readsb `trace_recent`), oldest first.
     * Each entry is `[secondsAfterTimestamp, lat, lon, alt|"ground"|null, ...]`.
     */
    suspend fun recentTrace(hex: String): List<TrailPoint> {
        val h = hex.lowercase()
        val url = "${baseUrl()}/data/traces/${h.takeLast(2)}/trace_recent_$h.json"
        val o = Http.json.parseToJsonElement(Http.getText(url)).jsonObject
        val base = o.num("timestamp") ?: return emptyList()
        return o["trace"]?.jsonArray.orEmpty().mapNotNull { e ->
            val a = e as? JsonArray ?: return@mapNotNull null
            val dt = a.getOrNull(0).num() ?: return@mapNotNull null
            val lat = a.getOrNull(1).num() ?: return@mapNotNull null
            val lon = a.getOrNull(2).num() ?: return@mapNotNull null
            val altEl = a.getOrNull(3) as? JsonPrimitive
            val ground = altEl?.isString == true && altEl.content == "ground"
            TrailPoint(lat, lon, if (ground) null else altEl?.doubleOrNull?.toInt(), ground, base + dt)
        }
    }
}

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.num(key: String): Double? = this[key].num()

internal fun JsonElement?.num(): Double? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
