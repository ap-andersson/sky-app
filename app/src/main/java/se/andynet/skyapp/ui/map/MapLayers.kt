package se.andynet.skyapp.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconColor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.textJustify
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import se.andynet.skyapp.R
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.adsb.TrailPoint

/** OpenFreeMap styles (PLAN.md D2). No API key needed. */
object MapStyles {
    const val DARK = "https://tiles.openfreemap.org/styles/dark"
    const val LIGHT = "https://tiles.openfreemap.org/styles/positron"
}

object MapIds {
    const val SRC_AIRCRAFT = "aircraft"
    const val SRC_TRAILS = "trails"
    const val SRC_SELECTED_TRAIL = "selected-trail"
    const val SRC_RECEIVER = "receiver"
    const val LYR_AIRCRAFT = "aircraft-icons"
    const val LYR_LABELS = "aircraft-labels"
    const val LYR_TRAILS = "trails"
    const val LYR_SELECTED_TRAIL = "selected-trail"
    const val LYR_RECEIVER = "receiver"
    const val LYR_SELECTED_RING = "selected-ring"
    const val IMG_PLANE = "plane"

    /** Labels show from this zoom up, so a zoomed-out map isn't covered in text. */
    const val LABEL_MIN_ZOOM = 7f
}

/** Adds sources, layers and the plane icon to a freshly loaded style. */
fun setupStyle(context: Context, style: Style, dark: Boolean, settings: AppSettings) {
    style.addImage(MapIds.IMG_PLANE, planeBitmap(context), true) // SDF: tinted per aircraft

    style.addSource(GeoJsonSource(MapIds.SRC_TRAILS))
    style.addSource(GeoJsonSource(MapIds.SRC_SELECTED_TRAIL))
    style.addSource(GeoJsonSource(MapIds.SRC_RECEIVER))
    style.addSource(GeoJsonSource(MapIds.SRC_AIRCRAFT))

    style.addLayer(
        LineLayer(MapIds.LYR_TRAILS, MapIds.SRC_TRAILS).withProperties(
            lineColor(toColor(get("color"))), lineWidth(1.6f), lineOpacity(0.8f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    style.addLayer(
        LineLayer(MapIds.LYR_SELECTED_TRAIL, MapIds.SRC_SELECTED_TRAIL).withProperties(
            lineColor(toColor(get("color"))), lineWidth(3f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    style.addLayer(
        CircleLayer(MapIds.LYR_RECEIVER, MapIds.SRC_RECEIVER).withProperties(
            circleRadius(5f),
            circleColor(if (dark) "#FFFFFF" else "#202020"),
            circleStrokeColor(if (dark) "#202020" else "#FFFFFF"),
            circleStrokeWidth(2f),
        )
    )
    // Ring under the selected aircraft. (An SDF icon halo would draw the whole bitmap as a box.)
    style.addLayer(
        CircleLayer(MapIds.LYR_SELECTED_RING, MapIds.SRC_AIRCRAFT).withProperties(
            circleRadius(SELECTED_RING_RADIUS * settings.iconScale),
            circleColor(if (dark) "rgba(255,255,255,0.15)" else "rgba(0,0,0,0.12)"),
            circleStrokeColor(if (dark) "#FFFFFF" else "#000000"),
            circleStrokeWidth(2f),
        ).withFilter(eq(get("selected"), literal(true)))
    )
    style.addLayer(
        SymbolLayer(MapIds.LYR_AIRCRAFT, MapIds.SRC_AIRCRAFT).withProperties(
            iconImage(MapIds.IMG_PLANE),
            iconRotate(get("track")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            iconSize(settings.iconScale * BASE_ICON_SIZE),
            iconColor(toColor(get("color"))),
        )
    )
    style.addLayer(
        SymbolLayer(MapIds.LYR_LABELS, MapIds.SRC_AIRCRAFT).withProperties(
            textField(get("label")),
            textFont(arrayOf("Noto Sans Regular")),
            textSize(11f),
            textColor(if (dark) "#F0F0F0" else "#111111"),
            textHaloColor(if (dark) "#000000" else "#FFFFFF"),
            textHaloWidth(1.5f),
            // To the right of the icon, vertically centred on it.
            textAnchor(Property.TEXT_ANCHOR_LEFT),
            textJustify(Property.TEXT_JUSTIFY_LEFT),
            textOffset(labelOffset(settings.iconScale)),
            // Always draw every label. With collision detection on, labels were hidden and shown
            // again on every once-a-second update, which looked like blinking.
            textAllowOverlap(true),
            textIgnorePlacement(true),
        ).also { it.minZoom = MapIds.LABEL_MIN_ZOOM }
    )
}

/** Applies settings that can change without reloading the style. */
fun applySettings(style: Style, settings: AppSettings) {
    style.getLayer(MapIds.LYR_AIRCRAFT)?.setProperties(iconSize(settings.iconScale * BASE_ICON_SIZE))
    style.getLayer(MapIds.LYR_SELECTED_RING)?.setProperties(circleRadius(SELECTED_RING_RADIUS * settings.iconScale))
    style.getLayer(MapIds.LYR_LABELS)?.setProperties(textOffset(labelOffset(settings.iconScale)))
}

private const val BASE_ICON_SIZE = 0.5f // bitmap is 2x for sharpness
private const val SELECTED_RING_RADIUS = 16f

/** Label offset in ems: clear of the icon's right edge (the icon is ~24 dp at 100 %). */
private fun labelOffset(iconScale: Float) = arrayOf(1.6f * iconScale + 0.3f, 0f)

private fun planeBitmap(context: Context): Bitmap {
    val d = ContextCompat.getDrawable(context, R.drawable.ic_plane)!!
    val px = (context.resources.displayMetrics.density * 24 * 2).toInt()
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    d.setBounds(0, 0, px, px)
    d.draw(Canvas(bmp))
    return bmp
}

/**
 * Splits a trail into runs of the same colour. Altitudes are bucketed to 500 ft so a
 * climbing aircraft gives a handful of features instead of one per point.
 */
fun trailFeatures(points: List<TrailPoint>, out: MutableList<Feature>) {
    if (points.size < 2) return
    fun colorOf(p: TrailPoint) = AltitudeColors.hex(p.alt?.let { it / 500 * 500 }, p.onGround)
    var run = mutableListOf(points[0].toPoint())
    var color = colorOf(points[1])
    for (i in 1 until points.size) {
        val c = colorOf(points[i])
        val pt = points[i].toPoint()
        if (c != color) {
            run.add(pt)
            out += Feature.fromGeometry(LineString.fromLngLats(run)).apply { addStringProperty("color", color) }
            run = mutableListOf(pt)
            color = c
        } else {
            run.add(pt)
        }
    }
    if (run.size >= 2) {
        out += Feature.fromGeometry(LineString.fromLngLats(run)).apply { addStringProperty("color", color) }
    }
}

private fun TrailPoint.toPoint() = Point.fromLngLat(lon, lat)

fun featureCollection(list: List<Feature>): FeatureCollection = FeatureCollection.fromFeatures(list)
