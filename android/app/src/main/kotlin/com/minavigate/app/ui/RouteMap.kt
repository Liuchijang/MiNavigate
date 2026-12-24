package com.minavigate.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import android.location.Location
import android.os.SystemClock
import android.view.Gravity
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minavigate.app.R
import com.minavigate.app.guidance.GuidanceState
import com.minavigate.app.map.MapFix
import com.minavigate.app.nav.NavState
import com.minavigate.nav.Geo
import com.minavigate.nav.LatLon
import com.minavigate.nav.RiderGlide
import com.minavigate.nav.Route
import com.minavigate.protocol.MapMode
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnLocationCameraTransitionListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** The stretch around the rider: short, so it can be redrawn every frame. [ROUTE_SRC] holds the rest. */
private const val NEAR_SRC = "minav-near"
private const val ROUTE_SRC = "minav-route"
private const val ROUTE_LAYER = "minav-route"
private const val OTHERS_SRC = "minav-others"
private const val OTHERS_LAYER = "minav-others"
private const val ROUTE_INDEX = "i"
private const val CHOICE_TILT = 35.0
private const val PIN_SRC = "minav-pin"
private const val PIN_LAYER = "minav-pin"
private const val FRAME_MS = 33L
private const val NEAR_STEP_M = 300.0
private const val BUILDINGS_3D = "building-3d"
private const val BROWSE_TILT = 45.0
private const val FOLLOW_ZOOM = 16.5
private const val NAV_ZOOM = 17.5
private const val NAV_TILT = 50.0

/**
 * The map itself: rider, route, pin and camera. [preview] is the picture on Home: it takes taps but
 * leaves dragging to the page. A tap on a grey route picks it; any other tap is [onTap].
 */
@Composable
fun RouteMap(
    vm: MainViewModel,
    locationGranted: Boolean,
    following: Boolean,
    onFollowing: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    preview: Boolean = false,
    /** Height of what covers the map from below while choosing a route, px. */
    coveredPx: Int = 0,
    /** Height of what covers it from above, px. */
    coveredTopPx: Int = 0,
    onTap: () -> Unit = {},
) {
    val mode by vm.mode.collectAsStateWithLifecycle()
    val tilted by vm.tilted.collectAsStateWithLifecycle()
    val nav by vm.nav.collectAsStateWithLifecycle()
    val maps by vm.guidance.state.collectAsStateWithLifecycle()
    val pending by vm.trips.pending.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    val mapView = remember {
        // A SurfaceView ignores rounded corners and lags behind a scrolling page.
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(preview)).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    DisposableEffect(lifecycle) {
        // A new observer is replayed up to the current state, so start/resume happen here too.
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isAttributionEnabled = true
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isCompassEnabled = !preview
            m.uiSettings.setAllGesturesEnabled(!preview)
            m.addOnMapClickListener { p -> pickRouteAt(vm, m, m.projection.toScreenLocation(p), context.resources.displayMetrics.density) }
            m.addOnMapLongClickListener { p -> vm.trips.pickOnMap(LatLon(p.latitude, p.longitude)); true }
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) onFollowing(false)
            }
            m.cameraPosition = CameraPosition.Builder().target(LatLng(21.0285, 105.8542)).zoom(13.0).build()
            map = m
        }
    }

    // Compass and the map data's credit, which has to stay visible: just below whatever card is on top.
    LaunchedEffect(map, coveredTopPx) {
        val ui = map?.uiSettings ?: return@LaunchedEffect
        if (preview) return@LaunchedEffect
        val side = (12 * context.resources.displayMetrics.density).toInt()
        ui.setCompassMargins(0, coveredTopPx + side / 2, side, 0)
        ui.attributionGravity = Gravity.TOP or Gravity.START
        ui.setAttributionMargins(side, coveredTopPx + side / 2, 0, 0)
    }

    LaunchedEffect(map, mode) {
        val m = map ?: return@LaunchedEffect
        style = null
        val json = withContext(Dispatchers.IO) { runCatching { vm.styleJson(mode) }.getOrNull() } ?: return@LaunchedEffect
        m.setStyle(styleWithPin(json)) { s ->
            addOverlays(s, mode)
            enableLocation(m, s, context, locationGranted)
            style = s
        }
    }
    val navigating = nav is NavState.Active
    LaunchedEffect(style, locationGranted, navigating) {
        val m = map ?: return@LaunchedEffect
        if (style == null || !locationGranted || navigating) return@LaunchedEffect
        vm.locationUpdates().collect { m.moveArrow(it) }
    }
    LaunchedEffect(locationGranted) {
        val m = map ?: return@LaunchedEffect
        if (locationGranted && !m.locationComponent.isLocationComponentActivated) style?.let { enableLocation(m, it, context, true) }
    }
    val choices by vm.trips.choices.collectAsStateWithLifecycle()
    val route = (nav as? NavState.Active)?.route ?: choices.route
    LaunchedEffect(style, route, navigating) {
        val m = map ?: return@LaunchedEffect
        val s = style ?: return@LaunchedEffect
        val others = if (navigating) emptyList() else choices.routes.withIndex().filter { it.value !== route }
        (s.getSource(OTHERS_SRC) as? GeoJsonSource)?.setGeoJson(
            FeatureCollection.fromFeatures(others.map { (i, r) -> lineFeature(r.points).apply { addNumberProperty(ROUTE_INDEX, i) } }),
        )
        val line = RouteLine(s, route)
        line.startAt(0.0)
        if (navigating && route != null) followRoute(vm.rider, route, m, line)
    }
    LaunchedEffect(style, pending) {
        val p = pending
        (style?.getSource(PIN_SRC) as? GeoJsonSource)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(p?.let { Feature.fromGeometry(Point.fromLngLat(it.at.lon, it.at.lat)) })),
        )
        if (p != null) {
            focus.clearFocus() // Also for a pin dropped while typing.
            onFollowing(false)
            map?.animateCamera(CameraUpdateFactory.newLatLng(LatLng(p.at.lat, p.at.lon)))
        }
    }
    // All routes in view, so that they can be compared and tapped.
    LaunchedEffect(map, style, choices.routes, tilted, coveredPx) {
        val m = map ?: return@LaunchedEffect
        if (style == null || choices.routes.isEmpty()) return@LaunchedEffect
        val box = LatLngBounds.Builder().includes(choices.routes.flatMap { r -> r.points.map { LatLng(it.lat, it.lon) } }).build()
        val dp = context.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val top = if (preview) 24 else 150 // The trip ends lie over the map.
        val bottom = if (preview) px(24) else coveredPx + px(24)
        fun fit(ms: Int) = m.easeCamera(CameraUpdateFactory.newLatLngBounds(box, 0.0, if (tilted) CHOICE_TILT else 0.0, px(36), px(top), px(if (preview) 36 else 76), bottom), ms)
        fit(600)
        // MapLibre works the zoom out from the tilt and zoom it starts at: coming from a tilted close-up the routes
        // ended up tiny. A second look from the new position gets it right (2026-12-22).
        delay(650)
        fit(300)
    }
    // While a route runs the camera drives like G Navigation's: tilted, turning with the rider, closer in.
    val guiding = navigating || maps is GuidanceState.Active
    val tilt = if (!tilted) 0.0 else if (guiding) NAV_TILT else BROWSE_TILT
    LaunchedEffect(style, tilted) {
        style?.getLayer(BUILDINGS_3D)?.setProperties(PropertyFactory.visibility(if (tilted) Property.VISIBLE else Property.NONE))
    }
    // Looking around: only the 2D/3D button may move the camera.
    var shownTilted by remember { mutableStateOf(tilted) }
    LaunchedEffect(tilted) {
        if (shownTilted == tilted) return@LaunchedEffect
        shownTilted = tilted
        if (!following && choices.routes.isEmpty()) map?.animateCamera(CameraUpdateFactory.tiltTo(tilt))
    }
    LaunchedEffect(style, following, guiding, tilted, locationGranted) {
        val m = map ?: return@LaunchedEffect
        if (style == null || !m.locationComponent.isLocationComponentActivated) return@LaunchedEffect
        if (following) {
            val lc = m.locationComponent
            // Any camera move from code cancels tracking (it left the camera at its start, 2026-12-21), so zoom and
            // tilt go through the tracking calls, once the switch to tracking has finished.
            // Browsing: follow the rider north-up. Navigating: turn with the rider, as G Navigation does.
            lc.setCameraMode(if (guiding) CameraMode.TRACKING_GPS else CameraMode.TRACKING_GPS_NORTH, object : OnLocationCameraTransitionListener {
                override fun onLocationCameraTransitionFinished(cameraMode: Int) {
                    lc.zoomWhileTracking(if (guiding) NAV_ZOOM else FOLLOW_ZOOM)
                    lc.tiltWhileTracking(tilt)
                }
                override fun onLocationCameraTransitionCanceled(cameraMode: Int) {}
            })
        } else m.locationComponent.cameraMode = CameraMode.NONE
    }

    if (!preview) AndroidView({ mapView }, modifier)
    else Box(modifier) {
        AndroidView({ mapView }, Modifier.fillMaxSize())
        // Above the map: a MapView swallows drags that should scroll the page.
        val dp = context.resources.displayMetrics.density
        Box(Modifier.fillMaxSize().pointerInput(map) {
            detectTapGestures { o -> if (map?.let { pickRouteAt(vm, it, PointF(o.x, o.y), dp) } != true) onTap() }
        })
    }
}

private fun MapLibreMap.moveArrow(l: Location) {
    if (locationComponent.isLocationComponentActivated) locationComponent.forceLocationUpdate(l)
}

/**
 * Drives the arrow and the end of the line together, both from one position per frame. They used to run on two
 * clocks, MapLibre's and ours, and the line stayed behind the arrow (user, 2026-12-22).
 */
private suspend fun followRoute(rider: StateFlow<MapFix?>, route: Route, m: MapLibreMap, line: RouteLine) {
    val glide = RiderGlide()
    var last = SystemClock.elapsedRealtime()
    var heading: Double? = null
    var drawn = -1.0
    var offRoute: MapFix? = null
    while (true) {
        delay(FRAME_MS)
        val now = SystemClock.elapsedRealtime()
        val dt = (now - last) / 1000.0
        last = now
        val f = rider.value ?: continue
        val target = f.takeIf { it.spot?.route === route }?.alongAt(now)
        if (target == null) {
            if (f !== offRoute) m.moveArrow(location(f.at, f.bearingDeg?.toDouble(), f.speedMps))
            offRoute = f
            continue
        }
        val along = glide.step(dt, target, f.movingMps(now))
        val ahead = Geo.bearingDeg(route.pointAt(minOf(along, route.lengthM - HEADING_CHORD_M)), route.pointAt(minOf(along, route.lengthM - HEADING_CHORD_M) + HEADING_CHORD_M))
        val turn = heading?.let { Geo.turnDeg(it, ahead) } ?: 0.0
        // Standing still: nothing to draw.
        if (abs(along - drawn) < 0.05 && abs(turn) < 0.5 && offRoute == null) continue
        heading = ((heading ?: ahead) + turn * minOf(1.0, dt / TURN_S) + 360) % 360
        offRoute = null
        drawn = along
        line.startAt(along)
        m.moveArrow(location(route.pointAt(along), heading, f.speedMps))
    }
}

private const val HEADING_CHORD_M = 8.0
private const val TURN_S = 0.25

private fun location(at: LatLon, bearingDeg: Double?, speedMps: Float) = Location("route").apply {
    latitude = at.lat; longitude = at.lon; speed = speedMps; time = System.currentTimeMillis()
    bearingDeg?.let { bearing = it.toFloat() }
}

/** The route from some point on. Only the short near part changes each frame; the rest moves on every [NEAR_STEP_M]. */
private class RouteLine(style: Style, private val route: Route?) {
    private val near = style.getSource(NEAR_SRC) as? GeoJsonSource
    private val rest = style.getSource(ROUTE_SRC) as? GeoJsonSource
    private var restFrom = -1.0

    fun startAt(alongM: Double) {
        val r = route
        if (r == null) { near?.setGeoJson(NOTHING); rest?.setGeoJson(NOTHING); return }
        // The rest always starts ahead of the rider, and the near part reaches well into it, so a late rest leaves no gap.
        val from = if (alongM <= 0.0) 0.0 else (floor((alongM + NEAR_MARGIN_M) / NEAR_STEP_M) + 1) * NEAR_STEP_M
        if (alongM <= 0.0) near?.setGeoJsonSync(NOTHING)
        else near?.setGeoJsonSync(lineFeature(r.pointsBetween(alongM, minOf(from + NEAR_STEP_M + NEAR_MARGIN_M, r.lengthM))))
        if (from == restFrom) return
        restFrom = from
        if (from < r.lengthM) rest?.setGeoJson(lineFeature(r.pointsFrom(from))) else rest?.setGeoJson(NOTHING)
    }

    private companion object {
        const val NEAR_MARGIN_M = 50.0
        val NOTHING: FeatureCollection = FeatureCollection.fromFeatures(emptyList<Feature>())
    }
}

/** Picks the grey route at [at], looking a finger's width around it. False when there is none, or the picked one is nearer. */
private fun pickRouteAt(vm: MainViewModel, m: MapLibreMap, at: PointF, density: Float): Boolean {
    if (vm.trips.choices.value.routes.size < 2) return false
    for (reach in listOf(6, 14, 26)) {
        val r = reach * density
        val box = RectF(at.x - r, at.y - r, at.x + r, at.y + r)
        if (m.queryRenderedFeatures(box, ROUTE_LAYER).isNotEmpty()) return true
        val hit = m.queryRenderedFeatures(box, OTHERS_LAYER).firstOrNull() ?: continue
        vm.trips.pickRoute(hit.getNumberProperty(ROUTE_INDEX).toInt())
        return true
    }
    return false
}

private fun lineFeature(points: List<LatLon>): Feature =
    Feature.fromGeometry(LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) }))

/**
 * The pin layer is part of the style, not added once it has loaded: on a style switch MapLibre puts the arrow back,
 * above [PIN_LAYER], before our callback runs, and crashes if that layer is missing (2026-12-22).
 */
private fun styleWithPin(json: String) = Style.Builder().fromJson(json)
    .withSource(GeoJsonSource(PIN_SRC))
    .withLayer(CircleLayer(PIN_LAYER, PIN_SRC).withProperties(
        PropertyFactory.circleColor("#D71921"), PropertyFactory.circleRadius(9f),
        PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(3f),
    ))

/** The route (casing + line) in Google's blue. */
private fun addOverlays(s: Style, mode: MapMode) {
    s.addSource(GeoJsonSource(ROUTE_SRC))
    s.addSource(GeoJsonSource(NEAR_SRC))
    val (line, casing) = if (mode == MapMode.DARK) "#4C8DFF" to "#173A7A" else "#1A66FF" to "#0B3FB3"
    // Under the street names but above every road: liberty draws one-way arrows, also symbols, before its bridges.
    val lastRoad = s.layers.indexOfLast { it is LineLayer || it is FillLayer }
    val firstLabel = s.layers.drop(lastRoad + 1).firstOrNull { it is SymbolLayer }?.id
    fun addRoute(l: LineLayer) = if (firstLabel != null) s.addLayerBelow(l, firstLabel) else s.addLayer(l)
    s.addSource(GeoJsonSource(OTHERS_SRC))
    for ((id, colour, width) in listOf(
        Triple("minav-others-casing", if (mode == MapMode.DARK) "#27406B" else "#6F8FC9", 10f),
        Triple(OTHERS_LAYER, if (mode == MapMode.DARK) "#86A6D9" else "#A9C4F5", 6f),
    )) addRoute(LineLayer(id, OTHERS_SRC).withProperties(
        PropertyFactory.lineColor(colour), PropertyFactory.lineWidth(width),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ))
    // Both casings first, so that the seam between the two parts does not show.
    for ((id, colour, width) in listOf(Triple("casing", casing, 13f), Triple("line", line, 9f))) for (src in listOf(ROUTE_SRC, NEAR_SRC)) {
        addRoute(LineLayer(if (src == ROUTE_SRC && id == "line") ROUTE_LAYER else "$src-$id", src).withProperties(
            PropertyFactory.lineColor(colour), PropertyFactory.lineWidth(width),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ))
    }
}

/** Called on every style load: the puck belongs to the style, so a style switch needs a fresh activation. */
@SuppressLint("MissingPermission") // Only with the location permission granted.
private fun enableLocation(m: MapLibreMap, s: Style, context: Context, granted: Boolean) {
    if (!granted) return
    m.locationComponent.activateLocationComponent(
        // Fed from LocationFeed (fused provider): MapLibre's default engine asks for raw GPS, which gave no fix
        // indoors and left the camera at its start position (2026-12-21).
        LocationComponentActivationOptions.builder(context, s).useDefaultLocationEngine(false)
            // Pinned above our own layers: the route used to cover the arrow.
            .locationComponentOptions(
                LocationComponentOptions.builder(context).layerAbove(PIN_LAYER)
                    .gpsDrawable(R.drawable.ic_rider).accuracyAlpha(0f).build(),
            ).build(),
    )
    m.locationComponent.isLocationComponentEnabled = true
    m.locationComponent.renderMode = RenderMode.GPS
}
