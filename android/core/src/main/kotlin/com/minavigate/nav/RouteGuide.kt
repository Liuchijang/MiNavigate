package com.minavigate.nav

import com.minavigate.protocol.Maneuver
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Turn-by-turn on our own route: snaps fixes, names the next turn and decides when the rider has left the route
 * or arrived. Thresholds follow G Navigation's engine (docs/research §9.4): off route beyond 35 m, arrived within
 * 25 m along the route and 35 m straight-line of the destination. [askedFrom] is where the rider was when this route was asked for.
 */
class RouteGuide(val route: Route, private val askedFrom: LatLon? = null) {
    sealed interface State {
        /** [snapped] and [bearingDeg] place the rider on the route line, as the band map draws it. */
        data class OnRoute(val turn: Guidance.Active, val snapped: LatLon, val bearingDeg: Double, val alongM: Double) : State
        /** Off the route long enough to ask for a new one; [turn] is the last good instruction. */
        /** [backwards]: still on its line, but riding it the wrong way. */
        data class OffRoute(val turn: Guidance.Active, val offM: Int, val backwards: Boolean = false) : State
        data object Arrived : State
    }

    private val follower = RouteFollower(route, offRouteThresholdM = OFF_ROUTE_M)
    private var offCount = 0
    private var doubtful = 0
    private var last: Guidance.Active? = null
    private var againstCount = 0
    private var againstFromM = 0.0

    /**
     * A fix worse than [MAX_ACCURACY_M] counts as off route only when it is further away than twice its own error: a jumpy
     * fix is not a wrong turn, but 833 m off at 50 m accuracy went unnoticed for two minutes (ride of 2026-12-23).
     * Off by less than its own error it says nothing at all: 47 m off at 67 m accuracy asked for the same route 12 times and cost the
     * band 0.28 MB (ride of 2026-12-24).
     */
    fun update(fix: LatLon, accuracyM: Double? = null, headingDeg: Double? = null): State {
        val p = follower.update(fix, headingDeg)
        val toEnd = Geo.distanceM(fix, route.points.last())
        if (p.remainingM <= ARRIVE_ALONG_M && toEnd <= ARRIVE_STRAIGHT_M) return State.Arrived

        val turn = Guidance.Active(
            maneuver = p.next.maneuver,
            distanceM = p.distanceToNextM.roundToInt(),
            street = p.next.street.ifEmpty { if (p.next.maneuver == Maneuver.ARRIVE) "" else p.street },
            roundaboutExit = p.next.exit,
            remainingM = p.remainingM.roundToInt(),
            remainingS = remainingS(p.remainingM),
            turnAtM = p.next.alongM.roundToInt(),
        )
        val reliable = accuracyM == null || accuracyM <= MAX_ACCURACY_M || p.offRouteM > 2 * accuracyM
        // A poor fix neither counts towards leaving the route nor clears the count, but many in a row are no accident.
        if (reliable) offCount = if (p.offRoute) offCount + 1 else 0
        doubtful = if (p.offRoute && (accuracyM == null || p.offRouteM > accuracyM)) doubtful + 1 else 0
        // The nearest road can be further away than OFF_ROUTE_M; asked again from the same place the server says the same.
        if (askedFrom != null && Geo.distanceM(fix, askedFrom) < SAME_PLACE_M) { offCount = 0; doubtful = 0 }
        if (offCount >= OFF_ROUTE_FIXES || doubtful >= DOUBTFUL_FIXES) return State.OffRoute(last ?: turn, p.offRouteM.roundToInt())
        if (reliable && backwards(p, headingDeg)) return State.OffRoute(last ?: turn, p.offRouteM.roundToInt(), backwards = true)
        last = turn
        return State.OnRoute(turn, route.pointAt(p.alongM), route.bearingAt(p.alongM), p.alongM)
    }

    /** So near the end that losing the satellites most likely means the rider went indoors there. */
    val nearEnd get() = (last?.remainingM ?: Int.MAX_VALUE) <= NEAR_END_M

    /**
     * Riding back along the route never leaves its line, so distance alone missed it for 100 s and 330 m (ride of 2026-12-23).
     * Both signs are needed: a heading alone is wrong for a moment in every U-turn, and noise moves a standing rider back.
     */
    private fun backwards(p: Progress, headingDeg: Double?): Boolean {
        if (p.offRoute) { againstCount = 0; return false }
        // Standing still says nothing either way.
        if (headingDeg != null) {
            if (abs(Geo.turnDeg(route.bearingAt(p.alongM), headingDeg)) < AGAINST_DEG) againstCount = 0
            else if (againstCount++ == 0) againstFromM = p.alongM
        }
        return againstCount >= AGAINST_FIXES && againstFromM - p.alongM >= AGAINST_M
    }

    /** Router time scaled by what is left; falls back to a moped's city pace when the router gave none. */
    private fun remainingS(remainingM: Double): Int {
        val total = route.durationS
        return if (total != null && route.lengthM > 0) (total * remainingM / route.lengthM).roundToInt()
        else (remainingM / FALLBACK_SPEED_MPS).roundToInt()
    }

    companion object {
        const val OFF_ROUTE_M = 35.0
        const val OFF_ROUTE_FIXES = 3
        const val DOUBTFUL_FIXES = 10
        const val ARRIVE_ALONG_M = 25.0
        const val ARRIVE_STRAIGHT_M = 35.0
        /** Where the arrival buzz comes, too (HapticSettings.turnM). */
        const val NEAR_END_M = 70
        const val SAME_PLACE_M = 25.0
        const val MAX_ACCURACY_M = 30.0
        const val AGAINST_DEG = 120.0
        const val AGAINST_FIXES = 5
        const val AGAINST_M = 20.0
        const val FALLBACK_SPEED_MPS = 6.0
    }
}
