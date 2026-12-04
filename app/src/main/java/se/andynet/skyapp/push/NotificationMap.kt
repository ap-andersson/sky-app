package se.andynet.skyapp.push

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PointF
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.snapshotter.MapSnapshot
import org.maplibre.android.snapshotter.MapSnapshotter
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.ThemeMode
import se.andynet.skyapp.data.adsb.AdsbApi
import se.andynet.skyapp.data.adsb.TrailPoint
import se.andynet.skyapp.ui.map.AircraftIcons
import se.andynet.skyapp.ui.map.AltitudeColors
import se.andynet.skyapp.ui.map.currentLeg
import kotlin.coroutines.resume

/**
 * The small map in an expanded alert notification: MapLibre renders the app's map style
 * around the aircraft off screen ([MapSnapshotter]), then its last minutes of track (from
 * tar1090's `trace_recent`) and the plane, in its altitude colour, are drawn on top.
 */
object NotificationMap {
    private const val TAG = "NotificationMap"
    private const val WIDTH = 400 // dp; 2:1, as Android shows big pictures
    private const val HEIGHT = 200
    private const val ZOOM = 8.0
    private const val TRAIL_S = 10 * 60
    private const val GAP_S = 60 // no line over a longer gap in the track

    /** The map, or null if it can't be made within 10 s (offline, no style). */
    suspend fun render(context: Context, settings: AppSettings, pos: PushPos, type: String?, hex: String?): Bitmap? =
        withTimeoutOrNull(10_000) {
            val trail = hex?.let { h ->
                runCatching { AdsbApi { settings.adsbUrl }.latestTrace(h) }.getOrNull()
            }.orEmpty()
            val url = settings.mapStyle.resolve(isDark(context, settings)).url ?: return@withTimeoutOrNull null
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    MapLibre.getInstance(context)
                    val options = MapSnapshotter.Options(WIDTH, HEIGHT)
                        .withStyle(url)
                        .withCameraPosition(CameraPosition.Builder().target(LatLng(pos.lat, pos.lon)).zoom(ZOOM).build())
                        .withPixelRatio(context.resources.displayMetrics.density)
                        .withLogo(false)
                    val snapshotter = MapSnapshotter(context, options)
                    snapshotter.start(
                        { snap -> cont.resume(runCatching { draw(context, snap, pos, type, trail) }.getOrNull()) },
                        { err -> Log.w(TAG, "snapshot failed: $err"); cont.resume(null) },
                    )
                    cont.invokeOnCancellation { snapshotter.cancel() }
                }
            }
        }

    private fun isDark(context: Context, s: AppSettings) = when (s.theme) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.AUTO -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }

    /** The trail and the plane on the snapshot. Runs on the main thread, while [snap] is alive. */
    private fun draw(context: Context, snap: MapSnapshot, pos: PushPos, type: String?, trail: List<TrailPoint>): Bitmap {
        val out = snap.bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val d = context.resources.displayMetrics.density
        fun px(lat: Double, lon: Double): PointF = snap.pixelForLatLng(LatLng(lat, lon))

        // The track, coloured by altitude like on the map, ending at the alert's position.
        val leg = currentLeg(trail)
        val recent = leg.lastOrNull()?.let { last -> leg.filter { it.t >= last.t - TRAIL_S } }.orEmpty()
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; strokeCap = Paint.Cap.ROUND }
        for (i in 1 until recent.size) {
            val a = recent[i - 1]
            val b = recent[i]
            if (b.t - a.t > GAP_S) continue
            line.color = AltitudeColors.hex(b.alt, b.onGround).toColorInt()
            val pa = px(a.lat, a.lon)
            val pb = px(b.lat, b.lon)
            c.drawLine(pa.x, pa.y, pb.x, pb.y, line)
        }
        val at = px(pos.lat, pos.lon)
        recent.lastOrNull()?.let { last ->
            line.color = AltitudeColors.hex(pos.alt, pos.ground).toColorInt()
            val p = px(last.lat, last.lon)
            c.drawLine(p.x, p.y, at.x, at.y, line)
        }

        // The plane: its icon class, turned to its track, in its altitude colour with a dark edge.
        val cls = AircraftIcons.classify(type, null).cls
        val size = (30 * d * cls.scale).toInt()
        val plane = createBitmap(size, size).also { bmp ->
            ContextCompat.getDrawable(context, cls.drawable)!!.apply { setBounds(0, 0, size, size) }.draw(Canvas(bmp))
        }
        c.save()
        c.rotate((pos.track ?: 0.0).toFloat(), at.x, at.y)
        val edge = Paint().apply { colorFilter = PorterDuffColorFilter(0xE0101010.toInt(), PorterDuff.Mode.SRC_IN) }
        val r = 1.2f * d
        for (i in 0 until 8) {
            val a = Math.PI * i / 4
            c.drawBitmap(plane, at.x - size / 2f + (Math.cos(a) * r).toFloat(), at.y - size / 2f + (Math.sin(a) * r).toFloat(), edge)
        }
        val fill = Paint().apply {
            colorFilter = PorterDuffColorFilter(AltitudeColors.hex(pos.alt, pos.ground).toColorInt(), PorterDuff.Mode.SRC_IN)
        }
        c.drawBitmap(plane, at.x - size / 2f, at.y - size / 2f, fill)
        c.restore()
        return out
    }
}
