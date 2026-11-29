package se.andynet.skyapp.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import se.andynet.skyapp.ui.AppIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.adsb.num
import se.andynet.skyapp.data.adsb.str
import java.util.Locale

/**
 * Collapsed sheet: the essentials, full width at the bottom of the screen (over the nav bar).
 * Tap it, press the chevron or drag it up for everything; drag it down to close.
 */
@Composable
fun AircraftSummary(a: Aircraft, onExpand: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onVerticalDrag = { _, dy -> total += dy },
                    onDragEnd = {
                        if (total < -threshold) onExpand() else if (total > threshold) onClose()
                    },
                )
            }
            .clickable(onClick = onExpand),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        tonalElevation = 3.dp,
        shadowElevation = 12.dp,
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = 16.dp, end = 4.dp, bottom = 16.dp)) {
            // Drag handle
            Box(
                Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 4.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(2.dp))
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                AltitudeDot(a)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(
                        a.callsign ?: a.registration ?: a.hex.uppercase(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        listOfNotNull(a.registration, a.typeCode, a.hex.uppercase()).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onExpand) { Icon(painterResource(AppIcons.ChevronUp), "Show details") }
                IconButton(onClick = onClose) { Icon(painterResource(AppIcons.Close), "Close") }
            }
            a.description?.let {
                Text(
                    it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, end = 12.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Tile("Altitude", Fmt.altitude(a))
                Tile("Speed", Fmt.knots(a.groundSpeed))
                Tile("V/S", Fmt.rate(a.verticalRate))
                Tile("Squawk", a.squawk)
                Tile("Distance", Fmt.nm(a.distanceNm))
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String?) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: "–", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AltitudeDot(a: Aircraft) {
    val c = Color(android.graphics.Color.parseColor(AltitudeColors.hex(a.altitude, a.onGround)))
    Surface(shape = MaterialTheme.shapes.extraSmall, color = c, modifier = Modifier.padding(top = 4.dp)) {
        Text("  ", style = MaterialTheme.typography.titleLarge)
    }
}

/** Expanded, full-screen: every field aircraft.json has for this aircraft, grouped. */
@Composable
fun AircraftDetails(a: Aircraft, onCollapse: () -> Unit, modifier: Modifier = Modifier, bottomInset: Dp = 0.dp) {
    val sections = detailSections(a)
    Surface(modifier = modifier) {
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars)) {
            Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCollapse) { Icon(painterResource(AppIcons.ChevronDown), "Collapse") }
                Column(Modifier.weight(1f)) {
                    Text(
                        a.callsign ?: a.registration ?: a.hex.uppercase(),
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                    )
                    a.description?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                AltitudeDot(a)
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
            LazyColumn(
                Modifier.padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = bottomInset),
            ) {
                sections.forEach { (title, rows) ->
                    item(key = title) {
                        Text(
                            title, style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 20.dp, bottom = 6.dp),
                        )
                    }
                    items(rows, key = { title + it.first }) { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(v, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }
}

private fun detailSections(a: Aircraft): List<Pair<String, List<Pair<String, String>>>> {
    val r = a.raw
    fun n(k: String) = r.num(k)
    fun s(k: String) = r.str(k)
    fun i(k: String) = n(k)?.let { "%d".format(Locale.ROOT, it.toInt()) }
    fun d1(k: String, unit: String = "") = n(k)?.let { "%.1f".format(Locale.ROOT, it) + unit }
    fun d3(k: String) = n(k)?.let { "%.3f".format(Locale.ROOT, it) }

    val sections = listOf(
        "Identity" to listOf(
            "Callsign" to a.callsign,
            "Hex (ICAO)" to a.hex.uppercase(),
            "Registration" to a.registration,
            "Type" to a.typeCode,
            "Description" to a.description,
            "Category" to Fmt.category(s("category")),
            "Squawk" to a.squawk,
            "Emergency" to s("emergency")?.takeIf { it != "none" },
            "Flags" to Fmt.dbFlags(a.dbFlags),
        ),
        "Altitude and speed" to listOf(
            "Baro altitude" to Fmt.altitude(a),
            "Geometric altitude" to Fmt.feet(n("alt_geom")),
            "Baro rate" to Fmt.rate(n("baro_rate")?.toInt()),
            "Geometric rate" to Fmt.rate(n("geom_rate")?.toInt()),
            "Ground speed" to Fmt.knots(n("gs")),
            "IAS" to Fmt.knots(n("ias")),
            "TAS" to Fmt.knots(n("tas")),
            "Mach" to d3("mach"),
        ),
        "Direction" to listOf(
            "Track" to Fmt.degrees(n("track")),
            "True heading" to Fmt.degrees(n("true_heading")),
            "Magnetic heading" to Fmt.degrees(n("mag_heading")),
            "Track rate" to d1("track_rate", "°/s"),
            "Roll" to d1("roll", "°"),
        ),
        "Position" to listOf(
            "Latitude, longitude" to if (a.hasPosition) "%.4f, %.4f".format(Locale.ROOT, a.lat, a.lon) else null,
            "Distance" to Fmt.nm(a.distanceNm),
            "Bearing from receiver" to Fmt.degrees(n("r_dir")),
            "Position age" to d1("seen_pos", " s"),
        ),
        "Autopilot" to listOf(
            "Selected altitude (MCP)" to Fmt.feet(n("nav_altitude_mcp")),
            "Selected altitude (FMS)" to Fmt.feet(n("nav_altitude_fms")),
            "Selected heading" to Fmt.degrees(n("nav_heading")),
            "QNH" to d1("nav_qnh", " hPa"),
            "Modes" to (r["nav_modes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
                ?.ifEmpty { null }?.joinToString(", "),
        ),
        "Weather" to listOf(
            "Wind" to if (n("ws") != null && n("wd") != null) "${i("wd")}° / ${i("ws")} kt" else null,
            "Outside air temperature" to i("oat")?.let { "$it °C" },
            "Total air temperature" to i("tat")?.let { "$it °C" },
        ),
        "Signal" to listOf(
            "Source" to Fmt.source(s("type")),
            "RSSI" to d1("rssi", " dBFS"),
            "Messages" to i("messages"),
            "Last seen" to d1("seen", " s ago"),
            "ADS-B version" to i("version"),
            "NACp / NIC / SIL" to listOf(i("nac_p"), i("nic"), i("sil")).let { l ->
                if (l.all { it == null }) null else l.joinToString(" / ") { it ?: "–" }
            },
            "NIC baro / SDA / GVA" to listOf(i("nic_baro"), i("sda"), i("gva")).let { l ->
                if (l.all { it == null }) null else l.joinToString(" / ") { it ?: "–" }
            },
        ),
    )
    return sections
        .map { (t, rows) -> t to rows.mapNotNull { (k, v) -> v?.let { k to it } } }
        .filter { it.second.isNotEmpty() }
}
