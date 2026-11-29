package se.andynet.skyapp.ui.map

import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point
import se.andynet.skyapp.ui.theme.isDark

@Composable
fun MapScreen(
    vm: MapViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /** Space at the bottom covered by floating UI (the nav bar); overlays stay above it. */
    bottomInset: Dp = 0.dp,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val dark = isDark(settings.theme)
    var expanded by rememberSaveable { mutableStateOf(false) }

    // Poll only while this screen is visible and the app is in the foreground.
    LaunchedEffect(vm, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.runPolling() }
    }

    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val currentSettings by rememberUpdatedState(settings)

    // Forward lifecycle events to the MapView, and tear it down when leaving the tab.
    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            map?.cameraPosition?.let { c ->
                vm.camera = CameraState(c.target?.latitude ?: 0.0, c.target?.longitude ?: 0.0, c.zoom, c.bearing)
            }
            val s = lifecycleOwner.lifecycle.currentState
            if (s.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (s.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Get the map once, wire up taps.
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = true
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.isLogoEnabled = false
            m.addOnMapClickListener { latLng ->
                val p = m.projection.toScreenLocation(latLng)
                val r = 30f * context.resources.displayMetrics.density / 2
                val hit = m.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), MapIds.LYR_AIRCRAFT)
                    .minByOrNull { f ->
                        val pt = f.geometry() as? Point ?: return@minByOrNull Double.MAX_VALUE
                        val s = m.projection.toScreenLocation(LatLng(pt.latitude(), pt.longitude()))
                        ((s.x - p.x) * (s.x - p.x) + (s.y - p.y) * (s.y - p.y)).toDouble()
                    }
                vm.select(hit?.getStringProperty("hex"))
                true
            }
            map = m
        }
    }

    // (Re)load the style when the theme changes.
    LaunchedEffect(map, dark) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromUri(if (dark) MapStyles.DARK else MapStyles.LIGHT)) { s ->
            setupStyle(context, s, dark, currentSettings)
            style = s
        }
    }

    // Initial camera: where we left off, else the receiver. Set once, after the style has
    // loaded, because loading a style can apply the style's own default view.
    var cameraSet by remember { mutableStateOf(false) }
    LaunchedEffect(map, style, state.receiver) {
        val m = map ?: return@LaunchedEffect
        if (cameraSet || style == null) return@LaunchedEffect
        val c = vm.camera
        val r = state.receiver
        val pos = when {
            c != null -> CameraPosition.Builder().target(LatLng(c.lat, c.lon)).zoom(c.zoom).bearing(c.bearing).build()
            r?.lat != null && r.lon != null -> CameraPosition.Builder().target(LatLng(r.lat, r.lon)).zoom(8.0).build()
            else -> return@LaunchedEffect
        }
        m.cameraPosition = pos
        cameraSet = true
    }

    // Keep MapLibre's attribution button and compass clear of the floating bar and status bar.
    val density = LocalDensity.current
    val topInsetPx = WindowInsets.statusBars.getTop(density)
    LaunchedEffect(map, bottomInset, topInsetPx) {
        val m = map ?: return@LaunchedEffect
        val margin = with(density) { 8.dp.roundToPx() }
        val bottom = with(density) { bottomInset.roundToPx() }
        m.uiSettings.setAttributionMargins(margin, 0, 0, bottom)
        m.uiSettings.setCompassMargins(0, topInsetPx + with(density) { 64.dp.roundToPx() }, margin, 0)
    }

    LaunchedEffect(style, settings.iconScale) { style?.let { applySettings(it, settings) } }

    // Push data to the map whenever state or relevant settings change.
    LaunchedEffect(style) {
        val s = style ?: return@LaunchedEffect
        combine(vm.state, vm.settings) { st, se -> st to se }
            .map { (st, se) -> buildFeatures(st, se) }
            .flowOn(Dispatchers.Default)
            .collect { f ->
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_AIRCRAFT)?.setGeoJson(featureCollection(f.aircraft))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_TRAILS)?.setGeoJson(featureCollection(f.trails))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_SELECTED_TRAIL)?.setGeoJson(featureCollection(f.selectedTrail))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_RECEIVER)?.setGeoJson(featureCollection(f.receiver))
            }
    }

    // If the selected aircraft disappears, close its sheet.
    val selected = state.selected
    LaunchedEffect(state.selectedHex, selected == null, state.lastSuccessMs) {
        if (state.selectedHex != null && selected == null && state.lastSuccessMs > 0) {
            vm.select(null); expanded = false
        }
    }

    Box(modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        StatusPill(
            lastSuccessMs = state.lastSuccessMs,
            error = state.error,
            count = state.aircraft.size,
            modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
        )
        SmallFloatingActionButton(
            onClick = onOpenSettings,
            modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
        ) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }

        if (selected != null) {
            if (expanded) {
                BackHandler { expanded = false }
                AircraftDetails(
                    selected, onCollapse = { expanded = false },
                    bottomInset = bottomInset, modifier = Modifier.fillMaxSize(),
                )
            } else {
                BackHandler { vm.select(null) }
                AircraftSummary(
                    selected,
                    onExpand = { expanded = true },
                    onClose = { vm.select(null) },
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(start = 8.dp, end = 8.dp, bottom = bottomInset),
                )
            }
        }
    }
}

/** "123 aircraft", or a warning when updates have stopped. */
@Composable
private fun StatusPill(lastSuccessMs: Long, error: String?, count: Int, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val ageS = if (lastSuccessMs == 0L) null else (now - lastSuccessMs) / 1000
    val (text, warn) = when {
        lastSuccessMs == 0L && error != null -> "Can't reach server · retrying" to true
        lastSuccessMs == 0L -> "Loading…" to false
        ageS != null && ageS >= 5 -> "No update for ${ageS}s · retrying" to true
        else -> "$count aircraft" to false
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        tonalElevation = 2.dp,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            color = if (warn) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private class MapFeatures(
    val aircraft: List<Feature>,
    val trails: List<Feature>,
    val selectedTrail: List<Feature>,
    val receiver: List<Feature>,
)

private fun buildFeatures(st: MapUiState, se: se.andynet.skyapp.data.AppSettings): MapFeatures {
    val aircraft = st.aircraft.map { a ->
        Feature.fromGeometry(Point.fromLngLat(a.lon!!, a.lat!!)).apply {
            addStringProperty("hex", a.hex)
            addNumberProperty("track", a.track ?: 0.0)
            addStringProperty("color", AltitudeColors.hex(a.altitude, a.onGround))
            addStringProperty("label", Fmt.label(a, se.labelFields))
            addBooleanProperty("selected", a.hex == st.selectedHex)
        }
    }
    val trails = ArrayList<Feature>()
    if (se.trailSeconds > 0) st.trails.forEach { (hex, pts) -> if (hex != st.selectedHex) trailFeatures(pts, trails) }
    val selectedTrail = ArrayList<Feature>()
    trailFeatures(st.selectedTrail, selectedTrail)
    val receiver = st.receiver?.let { r ->
        if (r.lat != null && r.lon != null) listOf(Feature.fromGeometry(Point.fromLngLat(r.lon, r.lat))) else null
    }.orEmpty()
    return MapFeatures(aircraft, trails, selectedTrail, receiver)
}
