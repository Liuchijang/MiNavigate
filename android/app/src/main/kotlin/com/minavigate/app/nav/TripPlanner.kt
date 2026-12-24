package com.minavigate.app.nav

import com.minavigate.app.BuildConfig
import com.minavigate.app.MiNavApp
import com.minavigate.app.map.LocationFeed
import com.minavigate.app.tr
import com.minavigate.nav.Destination
import com.minavigate.nav.LatLon
import com.minavigate.nav.Route
import com.minavigate.nav.Vehicle
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class RouteChoices(val routes: List<Route> = emptyList(), val picked: Int = 0, val loading: Boolean = false, val error: String? = null) {
    val route: Route? get() = routes.getOrNull(picked)
}

/** Everything before a ride: finding a place, the routes to it per vehicle, and picking one. [OwnNavigation] does the riding. */
class TripPlanner(
    private val app: MiNavApp,
    private val scope: CoroutineScope,
    private val locations: LocationFeed,
    /** The band can be reached, so it is worth taking hold of it while the user chooses. */
    private val bandUsable: () -> Boolean,
    private val log: (String) -> Unit,
) {
    val vehicle = app.mapSettings.vehicle
    fun setVehicle(v: Vehicle) = app.mapSettings.setVehicle(v)

    private val _results = MutableStateFlow<List<Destination>>(emptyList())
    val results = _results.asStateFlow()
    private val _searching = MutableStateFlow(false)
    val searching = _searching.asStateFlow()
    private var searchJob: Job? = null

    /** A place handed over by another app (Google Maps "Share", a geo: link), waiting for the user to start. */
    private val _pending = MutableStateFlow<Destination?>(null)
    val pending = _pending.asStateFlow()

    fun search(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) { _results.value = emptyList(); return }
        searchJob = scope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            _searching.value = true
            val near = locations.lastKnown()
            _results.value = withContext(Dispatchers.IO) {
                runCatching { PlaceSearch.search(query, near) }.onFailure { log("Search failed: ${it.message}") }.getOrDefault(emptyList())
            }
            _searching.value = false
        }
    }

    fun openShared(text: String) = scope.launch {
        // What Google Maps really sends is not documented; the last one stays on this phone, in debug builds only.
        if (BuildConfig.DEBUG) withContext(Dispatchers.IO) { runCatching { File(app.noBackupFilesDir, "last-share.txt").writeText(text) } }
        val found = withContext(Dispatchers.IO) {
            runCatching { SharedPlaces.resolve(text, locations.lastKnown()) }.onFailure { log("Shared link failed: ${it.javaClass.simpleName}") }.getOrNull()
        }
        if (found == null) { log("No location in the shared text"); return@launch }
        val (d, by) = found
        log("Shared: ${d.via.size} points on the way, street ${if (d.viaStreet == null) "not " else ""}named, by ${by?.name?.lowercase() ?: "any"}")
        // Google Maps' "driving" is also what motorbike riders share; as a car they would be sent onto expressways.
        if (by != null && !(by == Vehicle.CAR && vehicle.value == Vehicle.MOTORCYCLE)) setVehicle(by)
        _pending.value = d
    }

    fun clearPending() { _pending.value = null }

    /** A ride begins: what was searched and chosen is done with. */
    fun clear() {
        _pending.value = null
        _results.value = emptyList()
    }

    /** Routes found so far to one destination, per vehicle. */
    private data class Found(val dest: Destination?, val by: Map<Vehicle, RouteChoices> = emptyMap())
    private val _found = MutableStateFlow(Found(null))

    /** Routes to the pending destination with the chosen vehicle. */
    val choices: StateFlow<RouteChoices> = combine(_pending, vehicle, _found) { d, v, f ->
        if (d == null) RouteChoices() else f.takeIf { it.dest === d }?.by?.get(v) ?: RouteChoices(loading = true)
    }.stateIn(scope, SharingStarted.Eagerly, RouteChoices())

    /** Best travel time per vehicle to the pending destination, as far as known. */
    val vehicleTimes: StateFlow<Map<Vehicle, Double>> = _found.map { f ->
        f.by.mapNotNull { (v, c) -> c.routes.firstOrNull()?.durationS?.let { v to it } }.toMap()
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    fun pickRoute(i: Int) {
        log("Route ${i + 1} of ${choices.value.routes.size} picked")
        val v = vehicle.value
        _found.update { f -> f.by[v]?.let { f.copy(by = f.by + (v to it.copy(picked = i))) } ?: f }
    }

    init {
        scope.launch {
            _pending.collectLatest { d ->
                _found.value = Found(d)
                if (d == null) return@collectLatest
                if (bandUsable()) app.guidance.prepare()
                findRoutes(d)
            }
        }
    }

    /** The chosen vehicle first, then the others one by one: the server is a shared one. */
    private suspend fun findRoutes(d: Destination) {
        val from = locations.lastKnown() ?: withTimeoutOrNull(FIRST_FIX_MS) { locations.fixes().first() }?.let { LatLon(it.latitude, it.longitude) }
        while (true) {
            val by = _found.value.by
            val v = vehicle.value.takeIf { it !in by } ?: Vehicle.entries.firstOrNull { it !in by } ?: return
            val r = if (from == null) Result.failure(Exception(tr("No location yet", "Chưa có vị trí")))
            else withContext(Dispatchers.IO) { runCatching { RoutingClient.choices(from, d, v) } }
            // runCatching also returns for a destination that is no longer wanted.
            currentCoroutineContext().ensureActive()
            _found.update { it.copy(by = it.by + (v to RouteChoices(r.getOrDefault(emptyList()), error = r.exceptionOrNull()?.let { e -> e.message ?: tr("No route", "Không có đường") }))) }
            if (from != null) delay(ROUTE_GAP_MS)
        }
    }

    /** A search result or a long-press on the map: shown as the pending destination until the user taps Go. */
    fun choose(d: Destination) {
        searchJob?.cancel() // Its late results would cover the chosen place.
        _searching.value = false
        _results.value = emptyList()
        _pending.value = d
    }

    fun pickOnMap(at: LatLon) = choose(Destination((tr("Dropped pin", "Điểm đã chọn") + " · %.5f, %.5f").format(at.lat, at.lon), at))

    private companion object {
        /** Between route requests for the other vehicles; FOSSGIS asks for at most one a second. */
        const val ROUTE_GAP_MS = 1_000L
        const val SEARCH_DEBOUNCE_MS = 400L
        const val FIRST_FIX_MS = 15_000L
    }
}
