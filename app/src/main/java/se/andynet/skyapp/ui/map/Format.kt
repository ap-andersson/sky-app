package se.andynet.skyapp.ui.map

import se.andynet.skyapp.data.LabelField
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.routes.Route
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * tar1090's default altitude colours (`ColorByAlt` in its defaults.js, GPL-2.0-or-later), so
 * planes look the same as there: the hue runs from orange on the ground through yellow and
 * green to blue, magenta at 40 000 ft and red at 51 000 ft, and the lightness follows the hue
 * so every colour stands out about as much. Ground is tar1090's grey after its +15 lightening.
 */
object AltitudeColors {
    /** Altitude (ft) → hue. */
    private val hues = listOf(
        0f to 20f, 2_000f to 32.5f, 4_000f to 43f, 6_000f to 54f, 8_000f to 72f, 9_000f to 85f,
        11_000f to 140f, 40_000f to 300f, 51_000f to 360f,
    )
    /** Hue → lightness (%). Saturation is 88 % throughout. */
    private val lightness = listOf(
        0f to 53f, 20f to 50f, 32f to 54f, 40f to 52f, 46f to 51f, 50f to 46f, 60f to 43f,
        80f to 41f, 100f to 41f, 120f to 41f, 140f to 41f, 160f to 40f, 180f to 40f, 190f to 44f,
        198f to 50f, 200f to 58f, 220f to 58f, 240f to 58f, 255f to 55f, 266f to 55f, 270f to 58f,
        280f to 58f, 290f to 47f, 300f to 43f, 310f to 48f, 320f to 48f, 340f to 52f, 360f to 53f,
    )
    const val GROUND = "#737373"
    const val UNKNOWN = "#BFBFBF"

    fun hex(altitudeFt: Int?, onGround: Boolean): String {
        if (onGround) return GROUND
        val alt = altitudeFt ?: return UNKNOWN
        val hue = interpolate(hues, alt.toFloat())
        return hslToHex(hue, 0.88f, interpolate(lightness, hue) / 100f)
    }

    /** Piecewise linear through [stops] (sorted by x), flat beyond both ends. */
    private fun interpolate(stops: List<Pair<Float, Float>>, x: Float): Float {
        if (x <= stops.first().first) return stops.first().second
        if (x >= stops.last().first) return stops.last().second
        val i = stops.indexOfLast { it.first <= x }
        val (x0, y0) = stops[i]
        val (x1, y1) = stops[i + 1]
        return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
    }

    /** Plain Kotlin HSL → "#RRGGBB" (no Android classes, so it also runs in unit tests). */
    private fun hslToHex(h: Float, s: Float, l: Float): String {
        val c = (1 - abs(2 * l - 1)) * s
        val x = c * (1 - abs((h / 60f) % 2 - 1))
        val m = l - c / 2
        val (r, g, b) = when {
            h >= 360 -> Triple(c, x, 0f)
            h < 60 -> Triple(c, x, 0f)
            h < 120 -> Triple(x, c, 0f)
            h < 180 -> Triple(0f, c, x)
            h < 240 -> Triple(0f, x, c)
            h < 300 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(v: Float) = ((v + m) * 255).roundToInt().coerceIn(0, 255)
        return String.format(Locale.ROOT, "#%02X%02X%02X", ch(r), ch(g), ch(b))
    }
}

object Fmt {
    fun altitude(a: Aircraft): String? = when {
        a.onGround -> "Ground"
        a.altitude != null -> "%,d ft".format(Locale.ROOT, a.altitude).replace(',', ' ')
        else -> null
    }

    fun feet(v: Double?): String? = v?.let { "%,d ft".format(Locale.ROOT, it.roundToInt()).replace(',', ' ') }
    fun knots(v: Double?): String? = v?.let { "${it.roundToInt()} kt" }
    fun degrees(v: Double?): String? = v?.let { "${it.roundToInt()}°" }
    fun nm(v: Double?): String? = v?.let { "%.1f nm".format(Locale.ROOT, it) }
    fun rate(v: Int?): String? = v?.let {
        val s = "%,d".format(Locale.ROOT, abs(it)).replace(',', ' ')
        when {
            it > 0 -> "+$s ft/min"
            it < 0 -> "−$s ft/min"
            else -> "0 ft/min"
        }
    }

    /**
     * Sweden's transition altitude: 5000 ft unless an area publishes another (AIP ES ENR 1.7,
     * "the highest of 5000 ft AMSL or 3000 ft AGL"). Below it ATC gives altitudes in feet,
     * above it flight levels.
     */
    const val TRANSITION_ALTITUDE_FT = 5000

    /** "FL347" at or above the transition altitude, "2625ft" below it, as ATC would say it. */
    fun labelAltitude(ft: Int): String =
        if (ft >= TRANSITION_ALTITUDE_FT) "FL" + (ft / 100).toString().padStart(3, '0') else "${ft}ft"

    private fun trendArrow(t: Trend) = when (t) {
        // ▲/▼: the map font (Noto Sans from OpenFreeMap) has these, but not ↑/↓ or "−".
        Trend.CLIMB -> "▲"
        Trend.DESCEND -> "▼"
        Trend.LEVEL -> ""
    }

    /** "+1200fpm" / "-800fpm", to the nearest 100 (ASCII minus: the map font has no "−"). */
    fun labelRate(fpm: Int): String {
        val r = (abs(fpm) + 50) / 100 * 100
        return (if (fpm > 0) "+" else "-") + r + "fpm"
    }

    /**
     * Map label: identity on the first line, the route on its own line, numbers last. The
     * altitude gets ▲/▼ while [trend] says climbing/descending.
     */
    fun label(a: Aircraft, fields: Set<LabelField>, route: Route? = null, trend: Trend = Trend.LEVEL): String {
        if (fields.isEmpty()) return ""
        val line1 = buildList {
            if (LabelField.CALLSIGN in fields) (a.callsign ?: a.registration ?: a.hex.uppercase()).let(::add)
            if (LabelField.REGISTRATION in fields) a.registration?.takeIf { it != a.callsign }?.let(::add)
            if (LabelField.TYPE in fields) a.typeCode?.let(::add)
        }
        val line2 = buildList {
            if (LabelField.ALTITUDE in fields) {
                when {
                    a.onGround -> add("GND")
                    a.altitude != null -> add(labelAltitude(a.altitude) + trendArrow(trend))
                }
            }
            if (LabelField.SPEED in fields) a.groundSpeed?.let { add("${it.roundToInt()}kt") }
            if (LabelField.VERTICAL_RATE in fields) a.verticalRate?.takeIf { abs(it) >= 200 }?.let {
                add(labelRate(it))
            }
            if (LabelField.SQUAWK in fields) a.squawk?.let(::add)
        }
        val routeLine = if (LabelField.ROUTE in fields && route != null) listOf(route.airports.joinToString("-") { it.code }) else emptyList()
        return listOf(line1, routeLine, line2).filter { it.isNotEmpty() }.joinToString("\n") { it.joinToString(" ") }
    }

    private val categories = mapOf(
        "A1" to "Light", "A2" to "Small", "A3" to "Large", "A4" to "High vortex large",
        "A5" to "Heavy", "A6" to "High performance", "A7" to "Rotorcraft",
        "B1" to "Glider", "B2" to "Lighter than air", "B3" to "Parachutist", "B4" to "Ultralight",
        "B6" to "UAV", "B7" to "Space vehicle",
        "C1" to "Emergency vehicle", "C2" to "Service vehicle", "C3" to "Obstacle",
    )

    fun category(code: String?): String? = code?.let { c -> categories[c]?.let { "$c · $it" } ?: c }

    fun source(type: String?): String? = when (type) {
        null -> null
        "adsb_icao", "adsb_icao_nt" -> "ADS-B"
        "adsr_icao" -> "ADS-R"
        "tisb_icao", "tisb_trackfile", "tisb_other" -> "TIS-B"
        "mlat" -> "MLAT"
        "mode_s" -> "Mode S"
        "adsc" -> "ADS-C"
        else -> type
    }

    fun dbFlags(flags: Int): String? = buildList {
        if (flags and 1 != 0) add("Military")
        if (flags and 2 != 0) add("Interesting")
        if (flags and 4 != 0) add("PIA")
        if (flags and 8 != 0) add("LADD")
    }.ifEmpty { null }?.joinToString(", ")
}
