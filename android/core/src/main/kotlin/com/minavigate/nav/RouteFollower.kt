package com.minavigate.nav

import com.minavigate.protocol.Maneuver
import kotlin.math.abs
import kotlin.math.sqrt

data class Progress(
    val alongM: Double,
    val offRouteM: Double,
    val offRoute: Boolean,
    val next: RouteManeuver,
    val distanceToNextM: Double,
    val remainingM: Double,
    val street: String,
)

/**
 * Snaps fixes onto the route. Only segments shortly behind/ahead of the last match are searched,
 * so a route that passes the same street twice (loops, out-and-back) does not jump between laps.
 * Nearest alone is not enough: beside a route that winds round a block it jumped 150 and 276 m ahead at 6.6 m/s and
 * announced turns there (ride of 2026-12-23). So a match much further along than the rider can have come counts only
 * when they are right on that part and heading its way.
 */
class RouteFollower(
    val route: Route,
    private val offRouteThresholdM: Double = 30.0,
    private val searchBackM: Double = 50.0,
    private val searchAheadM: Double = 400.0,
) {
    private var lastAlong = 0.0

    /** [headingDeg]: which way the rider moves, null when unknown (standing still). */
    fun update(fix: LatLon, headingDeg: Double? = null): Progress {
        var bestAlong = lastAlong
        var bestDist = Double.MAX_VALUE
        var jumpAlong = lastAlong
        var jumpDist = Double.MAX_VALUE
        // Straight-line, so it also covers the time without fixes; a route with corners is longer than that.
        val reach = lastAlong + Geo.distanceM(route.pointAt(lastAlong), fix) * CORNER_FACTOR + JUMP_SLACK_M
        val from = route.segmentAt(lastAlong - searchBackM)
        val to = route.segmentAt(lastAlong + searchAheadM)
        for (i in from..to) {
            val (along, dist) = project(i, fix)
            if (along <= reach) {
                if (dist < bestDist) { bestDist = dist; bestAlong = along }
            } else if (dist < jumpDist && dist <= JUMP_OFF_M && headingDeg != null &&
                abs(Geo.turnDeg(route.bearingAt(along), headingDeg)) <= JUMP_HEADING_DEG) {
                jumpDist = dist
                jumpAlong = along
            }
        }
        // A cut corner or a short cut back onto the route.
        if (jumpDist + JUMP_GAIN_M < bestDist) { bestDist = jumpDist; bestAlong = jumpAlong }
        val off = bestDist > offRouteThresholdM
        // While off route, keep the last good position instead of snapping to something far away.
        if (!off) lastAlong = bestAlong
        val next = route.maneuvers.first { it.alongM > lastAlong + 1.0 || it.maneuver == Maneuver.ARRIVE }
        return Progress(
            alongM = lastAlong,
            offRouteM = bestDist,
            offRoute = off,
            next = next,
            distanceToNextM = (next.alongM - lastAlong).coerceAtLeast(0.0),
            remainingM = (route.lengthM - lastAlong).coerceAtLeast(0.0),
            street = route.streets[route.segmentAt(lastAlong)],
        )
    }

    fun reset(alongM: Double = 0.0) {
        lastAlong = alongM
    }

    private companion object {
        const val CORNER_FACTOR = 1.5
        const val JUMP_SLACK_M = 40.0
        const val JUMP_OFF_M = 15.0
        const val JUMP_HEADING_DEG = 45.0
        const val JUMP_GAIN_M = 10.0
    }

    private fun project(i: Int, p: LatLon): Pair<Double, Double> {
        val a = route.points[i]
        val (bx, by) = Geo.toLocal(a, route.points[i + 1])
        val (px, py) = Geo.toLocal(a, p)
        val len2 = bx * bx + by * by
        val t = if (len2 == 0.0) 0.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
        val dx = px - t * bx
        val dy = py - t * by
        return route.cumulativeM[i] + t * sqrt(len2) to sqrt(dx * dx + dy * dy)
    }
}
