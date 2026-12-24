package com.minavigate.app.nav

import android.location.Location
import android.os.SystemClock
import com.minavigate.app.RideLog
import com.minavigate.app.guidance.GuidanceRelay
import com.minavigate.app.map.LocationFeed
import com.minavigate.app.map.MapFix
import com.minavigate.app.tr
import com.minavigate.nav.Destination
import com.minavigate.nav.Geo
import com.minavigate.nav.Guidance
import com.minavigate.nav.LatLon
import com.minavigate.nav.RideReplay
import com.minavigate.nav.Route
import com.minavigate.nav.RouteGuide
import com.minavigate.nav.RouteSpot
import com.minavigate.nav.Vehicle
import com.minavigate.nav.stopsAhead
import com.minavigate.protocol.Maneuver
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What our own navigation is doing, for the UI. */
sealed interface NavState {
    data object Idle : NavState
    data class Planning(val dest: Destination) : NavState
    data class Active(val dest: Destination, val route: Route, val turn: Guidance.Active?, val rerouting: Boolean = false) : NavState
    data class Failed(val dest: Destination, val reason: String) : NavState
}

/**
 * Navigation on our own route, G Navigation's main mode: GPS fix -> Valhalla route -> [RouteGuide] per fix ->
 * turns, haptics and a band map with the route drawn in, through the same [GuidanceRelay] as the Google Maps mode.
 * Leaving the route asks for a new one from where the rider is, heading the way they are going.
 */
class OwnNavigation(
    private val relay: GuidanceRelay,
    private val locations: LocationFeed,
    private val vehicle: StateFlow<Vehicle>,
    private val log: (String) -> Unit,
) {
    private data class Fix(val at: LatLon, val bearing: Float?, val speed: Float, val accuracy: Float?, val atMs: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val _state = MutableStateFlow<NavState>(NavState.Idle)
    val state = _state.asStateFlow()

    private val _rider = MutableStateFlow<MapFix?>(null)

    /** Where the band shows the rider (snapped to the route); null when not navigating. */
    val rider = _rider.asStateFlow()

    /** [replay] (debug) plays a recorded ride, on [ridden] when the rider is to leave the route; without [reroutes] no new one is asked for, as without a network. [chosen] is a route the user picked beforehand. [simulateMps] (debug) drives along the route at that speed instead of using GPS after the first fix. */
    fun start(dest: Destination, simulateMps: Double? = null, chosen: Route? = null, replay: RideReplay? = null, ridden: Route? = null, reroutes: Boolean = true) {
        job?.cancel()
        job = scope.launch {
            try {
                run(dest, simulateMps, chosen, replay, ridden, reroutes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Navigation failed: ${e.javaClass.simpleName} ${e.message}")
                relay.endOwn(arrived = false)
                _state.value = NavState.Failed(dest, e.message ?: e.javaClass.simpleName)
            } finally {
                _rider.value = null
            }
        }
    }

    fun stop() {
        if (job?.isActive != true) { _state.value = NavState.Idle; return }
        job?.cancel()
        relay.endOwn(arrived = false)
        log("Navigation stopped")
        _state.value = NavState.Idle
    }

    private suspend fun run(dest: Destination, simulateMps: Double?, chosen: Route?, replay: RideReplay?, ridden: Route?, reroutes: Boolean) = coroutineScope {
        _state.value = NavState.Planning(dest)
        if (!locations.granted()) error(tr("Location permission is needed", "Cần quyền vị trí"))
        val gps = locations.fixes().map(::fixOf)
        var route = chosen ?: fetchRoute(withTimeoutOrNull(FIRST_FIX_MS) { gps.first() } ?: error(tr("No GPS fix", "Chưa có tín hiệu GPS")), dest, dest.via)
        var guide = RouteGuide(route)
        val fixes: Flow<Fix> = if (replay != null) replayed(ridden ?: route, replay) else if (simulateMps != null) simulated(route, simulateMps) else gps

        val snapped = MutableSharedFlow<MapFix>(replay = 1, extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        relay.startOwn(route, snapped)
        _state.value = NavState.Active(dest, route, null)
        var search: Job? = null
        val found = AtomicReference<Pair<Route, LatLon>?>()
        val again = AtomicLong(0)
        var alongM = 0.0

        var gpsAt = 0L
        var gpsLoggedAt = 0L
        // Indoors the satellites fade before the last metres: a ride went on for 1 h 40 min after arriving (2026-12-24).
        val sharpAt = AtomicLong(SystemClock.elapsedRealtime())
        launch {
            while (true) {
                delay(LOST_CHECK_MS)
                if (!guide.nearEnd || SystemClock.elapsedRealtime() - sharpAt.get() < LOST_AT_END_MS) continue
                log("Navigation: arrived (no good position for ${LOST_AT_END_MS / 1000} s near the end)")
                relay.endOwn(arrived = true)
                _state.value = NavState.Idle
                this@coroutineScope.cancel(CancellationException("arrived"))
            }
        }
        fun show(m: MapFix) { snapped.tryEmit(m); _rider.value = m }
        fixes.collect { f ->
            if ((f.accuracy ?: 0f) < ROUGH_M) sharpAt.set(SystemClock.elapsedRealtime())
            found.getAndSet(null)?.let { (r, from) ->
                // Back on the old route meanwhile: then that one stays.
                if (guide.update(f.at, f.accuracy?.toDouble(), f.bearing?.toDouble()) is RouteGuide.State.OffRoute) {
                    route = r
                    alongM = 0.0
                    guide = RouteGuide(r, askedFrom = from)
                    relay.reroutedOwn(r)
                }
            }
            val state = guide.update(f.at, f.accuracy?.toDouble(), f.bearing?.toDouble())
            // Never where: only how good the fix is and how far along.
            val gap = if (gpsAt == 0L) 0 else f.atMs - gpsAt
            gpsAt = f.atMs
            if (gap > GPS_GAP_MS || f.atMs - gpsLoggedAt >= GPS_LOG_MS || state !is RouteGuide.State.OnRoute) {
                gpsLoggedAt = f.atMs
                val where = (state as? RouteGuide.State.OnRoute)?.let { "along ${it.alongM.toInt()} m, off ${Geo.distanceM(f.at, it.snapped).toInt()} m" }
                RideLog.add("gps ${f.accuracy?.toInt()} m, ${"%.1f".format(Locale.US, f.speed)} m/s, gap $gap ms, ${where ?: state.javaClass.simpleName}")
            }
            when (val s = state) {
                is RouteGuide.State.OnRoute -> {
                    alongM = s.alongM
                    // Indoors before setting off, fixes 30-200 m wrong moved past turns and buzzed for them (2026-12-23).
                    relay.updateOwn(s.turn, mayBuzz = f.speed >= STANDING_MPS || (f.accuracy ?: 0f) < ROUGH_M)
                    // On the route the marker sits on the line and the map turns with the line, not with GPS noise.
                    show(MapFix(s.snapped, s.bearingDeg.toFloat(), f.speed, RouteSpot(route, s.alongM), f.atMs))
                    _state.value = NavState.Active(dest, route, s.turn)
                }
                is RouteGuide.State.OffRoute -> {
                    show(MapFix(f.at, f.bearing, f.speed, atMs = f.atMs))
                    // The old turn no longer holds; leaving it there looks like a frozen band.
                    relay.updateOwn(s.turn.copy(maneuver = Maneuver.REROUTE, distanceM = -1, street = tr("Finding a new route…", "Đang tìm đường mới…"), roundaboutExit = null))
                    val now = SystemClock.elapsedRealtime()
                    if (reroutes && search?.isActive != true && now >= again.get()) {
                        log(if (s.backwards) "Navigation: riding back along the route, rerouting" else "Navigation: ${s.offM} m off route, rerouting")
                        _state.value = NavState.Active(dest, route, s.turn, rerouting = true)
                        val ahead = route.stopsAhead(dest.via, f.at, alongM)
                        // Beside the fixes, not between them: waiting for the server here froze the band (2026-12-23).
                        search = launch {
                            try {
                                found.set(fetchRoute(f, dest, ahead) to f.at)
                                again.set(SystemClock.elapsedRealtime() + REROUTE_COOLDOWN_MS)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                log("Navigation: reroute failed (${e.message}), trying again")
                                again.set(SystemClock.elapsedRealtime() + REROUTE_RETRY_MS)
                            }
                        }
                    }
                }
                RouteGuide.State.Arrived -> {
                    log("Navigation: arrived")
                    relay.endOwn(arrived = true)
                    _state.value = NavState.Idle
                    throw CancellationException("arrived")
                }
            }
        }
    }

    private suspend fun fetchRoute(from: Fix, dest: Destination, via: List<LatLon>): Route {
        val t0 = SystemClock.elapsedRealtime()
        val r = withContext(Dispatchers.IO) { RoutingClient.route(from.at, dest, via, vehicle.value, from.bearing?.toDouble()) }
        log("Navigation: ${vehicle.value.name.lowercase()} route ${r.lengthM.toInt()} m, ${r.maneuvers.size} turns, " +
            "${((r.durationS ?: 0.0) / 60).toInt()} min, in ${SystemClock.elapsedRealtime() - t0} ms")
        return r
    }

    /** A recorded ride's stops and starts on [route], as satellites would report them. */
    private fun replayed(route: Route, ride: RideReplay): Flow<Fix> = flow {
        val t0 = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val m = ride.at(now - t0, route)
            emit(Fix(m.at, m.bearingDeg.toFloat().takeIf { m.speedMps >= 1 }, m.speedMps.toFloat(), 6f, now))
            if (now - t0 > ride.durationMs) {
                // A finished test must leave nothing on Home; as a failure it stayed there as "No route to ..." (user, 2026-12-23).
                log("Replay over")
                relay.endOwn(arrived = false)
                _state.value = NavState.Idle
                throw CancellationException("replay over")
            }
            delay(1_000)
        }
    }

    private fun simulated(route: Route, mps: Double): Flow<Fix> = flow {
        var along = 0.0
        // Nobody taps Start at full speed; without this the ride is 40 m on before the band has a map.
        repeat(STAND_S) { emit(Fix(route.pointAt(0.0), null, 0f, 5f, SystemClock.elapsedRealtime())); delay(1_000) }
        while (true) {
            emit(Fix(route.pointAt(along), route.bearingAt(along).toFloat(), mps.toFloat(), 5f, SystemClock.elapsedRealtime()))
            delay(1_000)
            along = (along + mps).coerceAtMost(route.lengthM)
        }
    }

    private fun fixOf(l: Location) = Fix(
        LatLon(l.latitude, l.longitude),
        l.bearing.takeIf { l.hasBearing() && l.hasSpeed() && l.speed >= 1f },
        if (l.hasSpeed()) l.speed else 0f,
        l.accuracy.takeIf { l.hasAccuracy() },
        l.elapsedRealtimeNanos / 1_000_000,
    )

    private companion object {
        const val STAND_S = 4
        const val STANDING_MPS = 0.5f
        const val ROUGH_M = 30f
        const val GPS_LOG_MS = 5_000L
        const val GPS_GAP_MS = 3_000L
        const val LOST_CHECK_MS = 5_000L
        const val LOST_AT_END_MS = 60_000L
        const val FIRST_FIX_MS = 30_000L
        /** The server is a shared one. */
        const val REROUTE_COOLDOWN_MS = 10_000L
        const val REROUTE_RETRY_MS = 4_000L
    }
}
