package se.andynet.skyapp.ui.map

import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import se.andynet.skyapp.data.OpenAipKey
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import se.andynet.skyapp.ui.AppIcons
import se.andynet.skyapp.ui.FloatingNavBarDefaults
import se.andynet.skyapp.ui.history.HistoryTrack
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.alpha
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import android.app.Activity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import android.graphics.PointF
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point
import se.andynet.skyapp.data.ActiveFilter
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.rules.Geo
import se.andynet.skyapp.ui.theme.isDark

@Composable
fun MapScreen(
    vm: MapViewModel,
    modifier: Modifier = Modifier,
    /** Space at the bottom covered by floating UI (the nav bar); map controls stay above it. */
    bottomInset: Dp = 0.dp,
    /** The app's nav bar. Drawn here so the aircraft sheet can slide up over it. */
    navBar: @Composable BoxScope.() -> Unit = {},
    /** "Past flights" in the aircraft sheet: open History for this hex. */
    onShowHistory: (String) -> Unit = {},
    /** "Alert me" in the aircraft sheet. */
    onCreateAlert: (Aircraft) -> Unit = {},
    /** Back while a History track is shown (the banner's ✕ just closes it). */
    onHistoryBack: () -> Unit = vm::clearHistory,
    /**
     * False while another tab or Settings covers the map. The map stays alive
     * (no reload) but stops polling and rendering, and hides its overlays and Back handling.
     */
    active: Boolean = true,
    /**
     * Poll even while the map is hidden, e.g. while an alert editor over another tab shows
     * live matches and aircraft. The MapView itself stays paused.
     */
    keepPolling: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val activeFilter by vm.activeFilter.collectAsStateWithLifecycle()
    val saved by vm.savedFilters.collectAsStateWithLifecycle()
    val filtersOpen by vm.filtersOpen.collectAsStateWithLifecycle()
    // The base map; `dark` is whether it's a dark map, which sets label and border colours.
    val mapStyle = settings.mapStyle.resolve(isDark(settings.theme))
    val dark = mapStyle.dark
    var expanded by rememberSaveable { mutableStateOf(false) }
    // Map only: the system bars, the nav bar and the map's buttons and pills are hidden;
    // aircraft can still be tapped. Not remembered: lasts until left or the map is.
    var mapOnly by remember { mutableStateOf(false) }
    if (!active) mapOnly = false
    MapOnlySystemBars(mapOnly)

    // Poll only while the map is showing and the app is in the foreground. On return after
    // a pause, the poll loop fills the gap in the trails from history.
    LaunchedEffect(vm, lifecycleOwner, active || keepPolling) {
        if (active || keepPolling) lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.runPolling() }
    }

    val mapView = remember {
        MapLibre.getInstance(context)
        // Until the style has loaded, MapLibre paints the "foreground load colour" (white by
        // default), which flashed every time the Map tab came back. Use the style's background.
        val loadColor = mapStyle.background
        val options = MapLibreMapOptions.createFromAttributes(context).foregroundLoadColor(loadColor)
        MapView(context, options).apply {
            setBackgroundColor(loadColor)
            onCreate(null)
        }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    /** True from the start of a touch gesture on the map until the camera settles. */
    var userMoving by remember { mutableStateOf(false) }
    // Map pixels covered by the aircraft side panel on the left (wide screens), or 0.
    var panelPx by remember { mutableIntStateOf(0) }
    // What panelPx becomes when an aircraft is selected: the panel's width on wide screens, else 0.
    var panelOpenPx by remember { mutableIntStateOf(0) }
    var aipKey by remember { mutableStateOf<String?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val currentSettings by rememberUpdatedState(settings)

    // The MapView runs (started/resumed) only while the app is in the foreground AND the map
    // is the active tab. It is torn down only when this screen leaves composition for good.
    val mapLife = remember(mapView) { MapViewLife(mapView) }
    val activeState = rememberUpdatedState(active)
    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, _ -> mapLife.sync(lifecycleOwner.lifecycle.currentState, activeState.value) }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            map?.cameraPosition?.let { c ->
                vm.camera = CameraState(c.target?.latitude ?: 0.0, c.target?.longitude ?: 0.0, c.zoom, c.bearing)
            }
            mapLife.destroy()
        }
    }
    LaunchedEffect(active) { mapLife.sync(lifecycleOwner.lifecycle.currentState, active) }

    // Get the map once, wire up taps.
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = true
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.isLogoEnabled = false
            m.addOnMapClickListener { latLng ->
                if (vm.state.value.historyTrack != null) return@addOnMapClickListener true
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
            // Following stops when the user pans away from the plane (zoom and rotate keep the
            // middle while following, see the focal point below, so they don't count).
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) userMoving = true
            }
            m.addOnCameraIdleListener {
                if (!userMoving) return@addOnCameraIdleListener
                userMoving = false
                if (!vm.following.value) return@addOnCameraIdleListener
                val st = vm.state.value
                val a = st.aircraft.firstOrNull { it.hex == st.selectedHex } ?: return@addOnCameraIdleListener
                val p = m.projection.toScreenLocation(LatLng(a.lat!!, a.lon!!))
                val dx = p.x - (panelPx + (mapView.width - panelPx) / 2f)
                val dy = p.y - mapView.height / 2f
                val limit = 48 * context.resources.displayMetrics.density
                if (dx * dx + dy * dy > limit * limit) vm.setFollowing(false)
            }
            map = m
        }
    }

    // (Re)load the style when the theme changes.
    LaunchedEffect(map, mapStyle) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromUri(mapStyle.url!!)) { s ->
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
    LaunchedEffect(map, bottomInset, topInsetPx, panelPx, mapOnly) {
        val m = map ?: return@LaunchedEffect
        val margin = with(density) { 8.dp.roundToPx() }
        val bottom = if (mapOnly) margin else with(density) { bottomInset.roundToPx() }
        m.uiSettings.setAttributionMargins(panelPx + margin, 0, 0, bottom)
        // Under the map-only, layers and filters buttons (44 dp each, 12 dp margin, 8 dp between).
        m.uiSettings.setCompassMargins(0, topInsetPx + with(density) { 168.dp.roundToPx() }, with(density) { 12.dp.roundToPx() }, 0)
    }

    // Fit a history track into view, clear of the banner and the floating UI.
    LaunchedEffect(map, style, state.historyTrack) {
        val m = map ?: return@LaunchedEffect
        val h = state.historyTrack ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val bounds = LatLngBounds.Builder().includes(h.points.map { LatLng(it.lat, it.lon) }).build()
        val pad = with(density) { 48.dp.roundToPx() }
        val top = topInsetPx + with(density) { 96.dp.roundToPx() }
        val bottom = with(density) { bottomInset.roundToPx() } + pad
        m.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, pad, top, pad, bottom), 600)
    }

    // openAIP layers: the key comes from tar1090's config.js; the opacity follows the
    // slider live while it's dragged and is saved when let go.
    var aipOpacityPreview by remember { mutableStateOf<Float?>(null) }
    val aip = settings.aip.let { a -> aipOpacityPreview?.let { a.copy(opacity = it) } ?: a }
    val aipKeyState by produceState(AipKeyState.LOADING, settings.adsbUrl, settings.aip.enabled) {
        if (!settings.aip.enabled) return@produceState
        aipKey = OpenAipKey.get(settings.adsbUrl)
        value = if (aipKey != null) AipKeyState.AVAILABLE else AipKeyState.MISSING
    }
    LaunchedEffect(style, aipKeyState, aip, dark) {
        val s = style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        AipMapLayers.apply(s, if (aipKeyState == AipKeyState.AVAILABLE) aipKey else null, aip, dark)
    }

    // Follow the selected aircraft: keep it in the middle as it moves. Pinch zoom and
    // rotation turn around the middle meanwhile, so the plane stays put.
    val following by vm.following.collectAsStateWithLifecycle()
    LaunchedEffect(map, following, panelPx) {
        val m = map ?: return@LaunchedEffect
        m.uiSettings.focalPoint = if (following) PointF(panelPx + (mapView.width - panelPx) / 2f, mapView.height / 2f) else null
        if (!following) return@LaunchedEffect
        vm.state
            .map { st -> st.aircraft.firstOrNull { it.hex == st.selectedHex }?.let { LatLng(it.lat!!, it.lon!!) } }
            .distinctUntilChanged()
            .collect { p ->
                if (p != null && !userMoving) m.easeCamera(CameraUpdateFactory.newLatLng(p), FOLLOW_EASE_MS)
            }
    }

    // Jump to an aircraft picked in the filter sheet's search.
    LaunchedEffect(map) {
        val m = map ?: return@LaunchedEffect
        vm.focus.collect { hex ->
            val a = vm.state.value.aircraft.firstOrNull { it.hex == hex } ?: return@collect
            val zoom = maxOf(m.cameraPosition.zoom, FOCUS_MIN_ZOOM)
            // focusOn also selects it, which opens the side panel on wide screens: make room
            // for it here, so the panel's own map shift doesn't cut this move short.
            panelPx = panelOpenPx
            val pos = CameraPosition.Builder(m.cameraPosition).target(LatLng(a.lat!!, a.lon!!)).zoom(zoom)
                .padding(panelOpenPx.toDouble(), 0.0, 0.0, 0.0).build()
            m.easeCamera(CameraUpdateFactory.newCameraPosition(pos), 600)
        }
    }

    LaunchedEffect(style, settings.iconScale) { style?.takeIf { it.isFullyLoaded }?.let { applySettings(it, settings) } }

    // Push data to the map whenever state or relevant settings change.
    LaunchedEffect(style) {
        val s = style ?: return@LaunchedEffect
        var glow: Pair<IconClass, String>? = null
        combine(vm.state, vm.settings, vm.activeFilter) { st, se, fi -> Triple(st, se, fi) }
            .map { (st, se, fi) -> buildFeatures(st, se, fi) }
            .flowOn(Dispatchers.Default)
            .collect { f ->
                // A newer style is loading (map style switched): this one can't be touched any
                // more, and this effect is about to be restarted for the new one.
                if (!s.isFullyLoaded) return@collect
                if (f.glow != null && f.glow != glow) {
                    glow = f.glow
                    setSelectionGlow(context, s, f.glow.first, f.glow.second)
                }
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_AIRCRAFT)?.setGeoJson(featureCollection(f.aircraft))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_TRAILS)?.setGeoJson(featureCollection(f.trails))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_SELECTED_TRAIL)?.setGeoJson(featureCollection(f.selectedTrail))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_HEADING)?.setGeoJson(featureCollection(f.heading))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_TRAIL_GAPS)?.setGeoJson(featureCollection(f.gaps))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_HEADING_TICKS)?.setGeoJson(featureCollection(f.headingTicks))
            }
    }

    // If the selected aircraft disappears, close its sheet.
    val selected = state.selected
    LaunchedEffect(state.selectedHex, selected == null, state.lastSuccessMs) {
        if (state.selectedHex != null && selected == null && state.lastSuccessMs > 0) {
            vm.select(null); expanded = false
        }
    }

    // Wide screens in landscape (tablets, phones on their side) show the selected aircraft in
    // a panel on the left instead of the bottom sheet. The map moves right by the panel's
    // width while it's open, and the nav bar stays centred in what's left of the map.
    val conf = LocalConfiguration.current
    val wide = conf.screenWidthDp >= WIDE_MIN_DP && conf.screenWidthDp > conf.screenHeightDp
    LaunchedEffect(wide) { if (wide) expanded = false }
    val panelOpen = wide && active && selected != null
    val panelProgress = remember { Animatable(0f) }
    LaunchedEffect(panelOpen) { panelProgress.animateTo(if (panelOpen) 1f else 0f, spring(dampingRatio = 0.9f, stiffness = 500f)) }
    val panelWidth = SidePanelWidth + with(density) { WindowInsets.safeDrawing.getLeft(density, LocalLayoutDirection.current).toDp() }
    val panelShift = panelWidth * panelProgress.value
    val panelWidthPx = with(density) { panelWidth.roundToPx() }
    panelOpenPx = if (wide) panelWidthPx else 0
    LaunchedEffect(map, panelOpen, panelWidthPx) {
        val m = map ?: return@LaunchedEffect
        val to = if (panelOpen) panelWidthPx else 0
        val delta = to - panelPx
        if (delta == 0) return@LaunchedEffect
        panelPx = to
        // The middle of the map stays the middle of what's visible: the camera keeps its
        // target and only the padding changes, so the map moves by half the panel's width and
        // everything keeps its side of the middle.
        val w = mapView.width.toFloat()
        var target = m.cameraPosition.target ?: return@LaunchedEffect
        // The selected plane: keep it clear of the panel and on screen, and in the middle
        // while following.
        val sel = vm.state.value.selected
        if (panelOpen && sel?.lat != null && sel.lon != null) {
            val ll = LatLng(sel.lat, sel.lon)
            val x = m.projection.toScreenLocation(ll).x + delta / 2f
            val margin = 48 * density.density
            if (vm.following.value || x > w - margin || x < to + margin) target = ll
        }
        val pos = CameraPosition.Builder(m.cameraPosition).target(target).padding(to.toDouble(), 0.0, 0.0, 0.0).build()
        m.easeCamera(CameraUpdateFactory.newCameraPosition(pos), 350)
    }

    Box(modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        if (active) Column(
            Modifier.align(Alignment.TopCenter).padding(start = panelShift).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConnectionWarning(lastSuccessMs = state.lastSuccessMs, error = state.error)
            if (!mapOnly) state.notice?.let { msg ->
                LaunchedEffect(msg) { delay(6000); vm.clearNotice() }
                Surface(
                    onClick = vm::clearNotice,
                    shape = RoundedCornerShape(percent = 50),
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = FloatingNavBarDefaults.BackgroundAlpha),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                ) {
                    Text(msg, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
            if (activeFilter.isActive && state.historyTrack == null && !mapOnly) {
                val outside = remember(state.aircraft, activeFilter) { state.aircraft.count { !activeFilter.matches(it, state.routeOf(it)) } }
                FilterPill(
                    outside = outside, dimmed = settings.dimFiltered,
                    onClick = { vm.setFiltersOpen(true) },
                    onClear = vm::clearAllFilters,
                )
            }
        }

        if (active) state.historyTrack?.let { h ->
            BackHandler(onBack = onHistoryBack)
            HistoryBanner(
                h, onClose = vm::clearHistory,
                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
            )
        }

        if (!active) return@Box

        if (state.historyTrack == null) Column(
            Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapRoundButton(
                icon = if (mapOnly) AppIcons.Minimize else AppIcons.Maximize,
                description = if (mapOnly) "Show everything" else "Map only",
                on = false,
                onClick = { mapOnly = !mapOnly },
                modifier = Modifier.alpha(if (mapOnly) 0.45f else 1f),
            )
            if (!mapOnly) {
                MapRoundButton(
                    icon = AppIcons.Layers, description = "Map layers", on = settings.aip.enabled,
                    onClick = { vm.setLayersOpen(true) },
                )
                MapRoundButton(
                    icon = AppIcons.Funnel, description = "Filters", on = activeFilter.isActive,
                    onClick = { vm.setFiltersOpen(true) },
                )
            }
        }

        if (!mapOnly) Box(Modifier.fillMaxSize().padding(start = panelShift)) { navBar() }
        // Back leaves map only (after closing an open aircraft, whose handler comes later).
        if (mapOnly) BackHandler { mapOnly = false }

        if (wide) AircraftSidePanel(
            aircraft = if (active) selected else null,
            route = selected?.let { state.routeOf(it) },
            operator = selected?.let { state.operatorOf(it) },
            trend = selected?.let { state.trendOf(it) } ?: Trend.LEVEL,
            photo = state.selectedPhoto,
            onDismiss = { vm.select(null) },
            progress = panelProgress.value,
            onShowHistory = { hex -> vm.select(null); onShowHistory(hex) },
            onCreateAlert = onCreateAlert,
            following = following,
            onFollowChange = vm::setFollowing,
        ) else AircraftSheet(
            aircraft = selected,
            route = selected?.let { state.routeOf(it) },
            operator = selected?.let { state.operatorOf(it) },
            trend = selected?.let { state.trendOf(it) } ?: Trend.LEVEL,
            photo = state.selectedPhoto,
            expanded = expanded,
            onExpandedChange = { expanded = it },
            onDismiss = { vm.select(null); expanded = false },
            onShowHistory = { hex -> expanded = false; vm.select(null); onShowHistory(hex) },
            onCreateAlert = onCreateAlert,
            following = following,
            onFollowChange = vm::setFollowing,
        )
        LaunchedEffect(state.selectedHex) { if (state.selectedHex == null) expanded = false }
        if (filtersOpen) FilterSheet(
            filter = filter,
            saved = saved,
            aircraft = state.aircraft,
            onToggleSaved = vm::setFilterEnabled,
            onEditSaved = vm::editFilter,
            onClearAll = vm::clearAllFilters,
            onChange = vm::setFilter,
            onJumpTo = { hex -> vm.setFiltersOpen(false); vm.focusOn(hex) },
            onDismiss = { vm.setFiltersOpen(false) },
        )
        val layersOpen by vm.layersOpen.collectAsStateWithLifecycle()
        if (layersOpen) LayersSheet(
            mapStyle = settings.mapStyle,
            onMapStyle = vm::setMapStyle,
            aip = aip,
            keyState = aipKeyState,
            onEnabled = vm::setAipEnabled,
            onCategories = vm::setAipCategories,
            onOpacityPreview = { aipOpacityPreview = it },
            onOpacity = { vm.setAipOpacity(it); aipOpacityPreview = null },
            onDismiss = { vm.setLayersOpen(false) },
        )
        if (selected != null) {
            if (expanded && !wide) BackHandler { expanded = false } else BackHandler { vm.select(null) }
        }
    }
}

/**
 * Moves the MapView through its lifecycle calls to match "app state AND tab active", without
 * calling any of them twice.
 */
private class MapViewLife(private val view: MapView) {
    private var started = false
    private var resumed = false

    fun sync(appState: Lifecycle.State, active: Boolean) {
        val wantStarted = active && appState.isAtLeast(Lifecycle.State.STARTED)
        val wantResumed = active && appState.isAtLeast(Lifecycle.State.RESUMED)
        if (wantStarted && !started) { view.onStart(); started = true }
        if (wantResumed && !resumed) { view.onResume(); resumed = true }
        if (!wantResumed && resumed) { view.onPause(); resumed = false }
        if (!wantStarted && started) { view.onStop(); started = false }
    }

    fun destroy() {
        sync(Lifecycle.State.CREATED, false)
        view.onDestroy()
    }
}

/** Shown while a past flight is on the map; ✕ goes back to live traffic. */
@Composable
private fun HistoryBanner(h: HistoryTrack, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("HISTORY · ${h.title}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(h.subtitle, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onClose) {
                Icon(painterResource(AppIcons.Close), "Back to live traffic", Modifier.size(20.dp))
            }
        }
    }
}

/** A round button floating on the map; tinted while its feature is on. */
@Composable
private fun MapRoundButton(icon: Int, description: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = colors.surfaceContainer.copy(alpha = FloatingNavBarDefaults.BackgroundAlpha),
        contentColor = if (on) colors.primary else colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier.size(44.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = description, modifier = Modifier.size(22.dp))
        }
    }
}

/** Hides the status and navigation bars while [hidden]; a swipe from the edge shows them for a moment. */
@Composable
private fun MapOnlySystemBars(hidden: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, hidden) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (hidden && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (hidden) controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** Shows that a filter is on and how many aircraft it hides; tap to edit, ✕ to clear. */
@Composable
private fun FilterPill(outside: Int, dimmed: Boolean, onClick: () -> Unit, onClear: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(percent = 50),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = FloatingNavBarDefaults.BackgroundAlpha),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(AppIcons.Funnel), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                "Filter on · $outside " + if (dimmed) "dimmed" else "hidden",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp),
            )
            IconButton(onClick = onClear, modifier = Modifier.size(36.dp)) {
                Icon(painterResource(AppIcons.Close), "Clear filter", Modifier.size(16.dp))
            }
        }
    }
}

/** Shown only when something is wrong: the server can't be reached, or updates have stopped. */
@Composable
private fun ConnectionWarning(lastSuccessMs: Long, error: String?, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    // Polling pauses on other tabs and in the background, so count from when the map was
    // shown again (this is only composed while the map is showing) or the app was resumed.
    // Otherwise the old timestamp flashed the warning before the first new poll arrived.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val shownSince by produceState(System.currentTimeMillis(), lifecycle) {
        lifecycle.currentStateFlow.collect { if (it == Lifecycle.State.RESUMED) value = System.currentTimeMillis() }
    }
    val ageS = (now - maxOf(lastSuccessMs, shownSince)) / 1000
    val text = when {
        lastSuccessMs == 0L && error != null -> "Can't reach server · retrying"
        lastSuccessMs != 0L && ageS >= 5 -> "No update for ${ageS}s · retrying"
        else -> return
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
        tonalElevation = 2.dp,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

/** History mode: only the past flight's track, with the plane at its last position. */
private fun historyFeatures(h: HistoryTrack): MapFeatures {
    val line = ArrayList<Feature>()
    val gaps = ArrayList<Feature>()
    trailFeatures(h.points, line, gaps)
    val last = h.points.last()
    val prev = h.points.getOrNull(h.points.size - 2) ?: last
    val cls = AircraftIcons.classify(h.typeCode, null).cls
    val color = AltitudeColors.hex(last.alt, last.onGround)
    val plane = Feature.fromGeometry(Point.fromLngLat(last.lon, last.lat)).apply {
        addStringProperty("hex", "")
        addNumberProperty("track", Geo.bearing(prev.lat, prev.lon, last.lat, last.lon))
        addStringProperty("icon", iconId(cls))
        addNumberProperty("size", cls.scale)
        addNumberProperty("opacity", 1f)
        addStringProperty("color", color)
        addStringProperty("label", h.title)
        addBooleanProperty("selected", true)
    }
    return MapFeatures(listOf(plane), emptyList(), line, gaps = gaps, glow = cls to color)
}

private class MapFeatures(
    val aircraft: List<Feature>,
    val trails: List<Feature>,
    val selectedTrail: List<Feature>,
    val heading: List<Feature> = emptyList(),
    val headingTicks: List<Feature> = emptyList(),
    val gaps: List<Feature> = emptyList(),
    /** The selected plane's icon class and colour, for its glow. */
    val glow: Pair<IconClass, String>? = null,
)

private fun buildFeatures(st: MapUiState, se: AppSettings, filter: ActiveFilter): MapFeatures {
    st.historyTrack?.let { return historyFeatures(it) }
    // The filter: aircraft outside it are left out, or dimmed. The selected one always shows.
    val shown = ArrayList<Pair<Aircraft, Boolean>>(st.aircraft.size)
    for (a in st.aircraft) {
        val match = !filter.isActive || a.hex == st.selectedHex || filter.matches(a, st.routeOf(a))
        if (match || se.dimFiltered) shown += a to match
    }
    // Dimmed ones first, so matching aircraft are drawn on top of them.
    shown.sortBy { it.second }
    val aircraft = shown.map { (a, match) ->
        Feature.fromGeometry(Point.fromLngLat(a.lon!!, a.lat!!)).apply {
            addStringProperty("hex", a.hex)
            addNumberProperty("track", a.track ?: 0.0)
            val cls = AircraftIcons.classify(a.typeCode, a.category).cls
            addStringProperty("icon", iconId(cls))
            addNumberProperty("size", cls.scale)
            addStringProperty("color", if (match) AltitudeColors.hex(a.altitude, a.onGround) else DIM_COLOR)
            addNumberProperty("opacity", if (match) 1f else DIM_OPACITY)
            addStringProperty("label", if (match) Fmt.label(a, se.labelFields, st.routeOf(a), st.trendOf(a)) else "")
            addBooleanProperty("selected", a.hex == st.selectedHex)
        }
    }
    val trails = ArrayList<Feature>()
    val gaps = ArrayList<Feature>()
    // Only trails of matching aircraft on the map: one that has left (or whose position went
    // stale) loses its trail at once instead of leaving a line without a plane.
    val onMap = shown.filter { it.second }.mapTo(HashSet()) { it.first.hex }
    if (se.trailSeconds > 0) st.trails.forEach { (hex, pts) ->
        if (hex != st.selectedHex && hex in onMap) trailFeatures(pts, trails, gaps)
    }
    val selectedTrail = ArrayList<Feature>()
    trailFeatures(st.selectedTrail, selectedTrail, gaps)
    // Heading line for the selected plane only, not on the ground.
    val heading = ArrayList<Feature>()
    val ticks = ArrayList<Feature>()
    st.selected?.let { a ->
        val track = a.track
        val gs = a.groundSpeed
        if (!a.onGround && track != null && gs != null && a.hasPosition) {
            headingFeatures(a.lat!!, a.lon!!, track, gs, se.headingLineMinutes,
                AltitudeColors.hex(a.altitude, a.onGround), heading, ticks)
        }
    }
    val glow = st.selected?.let {
        AircraftIcons.classify(it.typeCode, it.category).cls to AltitudeColors.hex(it.altitude, it.onGround)
    }
    return MapFeatures(aircraft, trails, selectedTrail, heading, ticks, gaps, glow)
}

/** How long the camera takes to glide to a followed plane's new position (it moves once a second). */
/** Screens at least this wide (dp), in landscape, get the aircraft side panel. */
private const val WIDE_MIN_DP = 840

private const val FOLLOW_EASE_MS = 900

/** Jumping to an aircraft (a notification, search) zooms in to at least this, keeping the area around it in view. */
private const val FOCUS_MIN_ZOOM = 6.0
