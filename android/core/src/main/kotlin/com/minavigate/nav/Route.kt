package com.minavigate.nav

import com.minavigate.protocol.Maneuver
import kotlin.math.abs

/** [exit] is the roundabout exit number when the router gives one. */
data class RouteManeuver(val pointIndex: Int, val maneuver: Maneuver, val alongM: Double, val street: String, val exit: Int? = null)

/** A turn given by a router, before distances along the route are known. */
data class PlannedTurn(val pointIndex: Int, val maneuver: Maneuver, val street: String, val exit: Int? = null)

/**
 * A followable route. [streets] names each segment (segment i = points[i]..points[i+1]); when
 * absent, segments are unnamed. Maneuvers come from the router when given ([turns]); otherwise they are derived
 * from geometry, so GPX tracks get turns too. [durationS] is the router's travel time, when known.
 */
class Route(
    val points: List<LatLon>,
    streets: List<String>? = null,
    turns: List<PlannedTurn>? = null,
    val durationS: Double? = null,
) {
    init {
        require(points.size >= 2) { "route needs at least 2 points" }
    }

    val streets: List<String> = streets ?: List(points.size - 1) { "" }

    /** Distance from the start to each point. */
    val cumulativeM: DoubleArray = DoubleArray(points.size).also { c ->
        for (i in 1 until points.size) c[i] = c[i - 1] + Geo.distanceM(points[i - 1], points[i])
    }

    val lengthM: Double get() = cumulativeM.last()

    val maneuvers: List<RouteManeuver> = if (turns != null) {
        val fromRouter = turns.filter { it.maneuver != Maneuver.ARRIVE && it.maneuver != Maneuver.DEPART && it.maneuver != Maneuver.CONTINUE }
            .map { RouteManeuver(it.pointIndex, it.maneuver, cumulativeM[it.pointIndex.coerceIn(0, points.size - 1)], it.street, it.exit) }
        turningBack(fromRouter) + RouteManeuver(points.size - 1, Maneuver.ARRIVE, lengthM, turns.lastOrNull { it.maneuver == Maneuver.ARRIVE }?.street ?: "")
    } else buildList {
        for (i in 1 until points.size - 1) {
            val turn = Geo.turnDeg(Geo.bearingDeg(points[i - 1], points[i]), Geo.bearingDeg(points[i], points[i + 1]))
            val m = classify(turn)
            if (m != Maneuver.CONTINUE) add(RouteManeuver(i, m, cumulativeM[i], this@Route.streets[i]))
        }
        add(RouteManeuver(points.size - 1, Maneuver.ARRIVE, lengthM, ""))
    }

    /**
     * Turning back across a divided or one-way street comes from the router as two turns to the same side, such as "slight left" and "left"
     * 57 m apart (Nguyen Trai, Hanoi, 2026-12-24). The first is then shown as the U-turn it begins; the second stays, for the way out of it.
     */
    private fun turningBack(list: List<RouteManeuver>): List<RouteManeuver> = list.mapIndexed { i, m ->
        val n = list.getOrNull(i + 1) ?: return@mapIndexed m
        val side = sideOf(m.maneuver)
        if (side == 0 || side != sideOf(n.maneuver) || n.alongM - m.alongM > BACK_WITHIN_M || m.alongM < 1) return@mapIndexed m
        val into = Geo.bearingDeg(pointAt(m.alongM - BACK_LOOK_M), pointAt(m.alongM))
        val out = Geo.bearingDeg(pointAt(n.alongM), pointAt(n.alongM + BACK_LOOK_M))
        if (abs(Geo.turnDeg(into, out)) < BACK_DEG) m
        else m.copy(maneuver = if (side > 0) Maneuver.U_TURN_RIGHT else Maneuver.U_TURN, street = n.street)
    }

    fun pointAt(alongM: Double): LatLon {
        val d = alongM.coerceIn(0.0, lengthM)
        var i = cumulativeM.binarySearch(d).let { if (it >= 0) it else -it - 2 }
        i = i.coerceIn(0, points.size - 2)
        val seg = cumulativeM[i + 1] - cumulativeM[i]
        return if (seg <= 0) points[i] else Geo.interpolate(points[i], points[i + 1], (d - cumulativeM[i]) / seg)
    }

    /** The shape still ahead at [alongM]; at least two points, so it can always be drawn. */
    fun pointsFrom(alongM: Double): List<LatLon> =
        if (alongM <= 0) points else listOf(pointAt(alongM)) + points.subList(segmentAt(alongM) + 1, points.size)

    /** The shape from [fromM] to [toM]; at least two points. */
    fun pointsBetween(fromM: Double, toM: Double): List<LatLon> =
        listOf(pointAt(fromM)) + points.indices.filter { cumulativeM[it] > fromM && cumulativeM[it] < toM }.map(points::get) + pointAt(toM)

    fun bearingAt(alongM: Double): Double {
        val i = segmentAt(alongM)
        return Geo.bearingDeg(points[i], points[i + 1])
    }

    fun segmentAt(alongM: Double): Int {
        val i = cumulativeM.binarySearch(alongM.coerceIn(0.0, lengthM)).let { if (it >= 0) it else -it - 2 }
        return i.coerceIn(0, points.size - 2)
    }

    companion object {
        private const val BACK_WITHIN_M = 60.0
        private const val BACK_LOOK_M = 15.0
        private const val BACK_DEG = 150.0

        /** 1 right, -1 left, 0 neither. */
        private fun sideOf(m: Maneuver) = when (m) {
            Maneuver.SLIGHT_RIGHT, Maneuver.RIGHT, Maneuver.SHARP_RIGHT -> 1
            Maneuver.SLIGHT_LEFT, Maneuver.LEFT, Maneuver.SHARP_LEFT -> -1
            else -> 0
        }

        // Small wiggles in GPX tracks are not turns a runner needs to be told about.
        fun classify(turnDeg: Double): Maneuver {
            val a = abs(turnDeg)
            val right = turnDeg > 0
            return when {
                a < 25 -> Maneuver.CONTINUE
                a < 50 -> if (right) Maneuver.SLIGHT_RIGHT else Maneuver.SLIGHT_LEFT
                a < 130 -> if (right) Maneuver.RIGHT else Maneuver.LEFT
                a < 165 -> if (right) Maneuver.SHARP_RIGHT else Maneuver.SHARP_LEFT
                else -> Maneuver.U_TURN
            }
        }
    }
}
