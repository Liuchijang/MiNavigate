package com.minavigate.nav

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

object Geo {
    private const val EARTH_R = 6_371_008.8

    fun distanceM(a: LatLon, b: LatLon): Double {
        val dLat = (b.lat - a.lat).rad
        val dLon = (b.lon - a.lon).rad
        val h = sin(dLat / 2).let { it * it } + cos(a.lat.rad) * cos(b.lat.rad) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_R * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Initial bearing a -> b in degrees, 0..360 clockwise from north. */
    fun bearingDeg(a: LatLon, b: LatLon): Double {
        val y = sin((b.lon - a.lon).rad) * cos(b.lat.rad)
        val x = cos(a.lat.rad) * sin(b.lat.rad) - sin(a.lat.rad) * cos(b.lat.rad) * cos((b.lon - a.lon).rad)
        return (atan2(y, x) * 180 / PI + 360) % 360
    }

    /** Signed turn from bearing [inDeg] to [outDeg] in -180..180; positive = right. */
    fun turnDeg(inDeg: Double, outDeg: Double): Double = ((outDeg - inDeg + 540) % 360) - 180

    /** [m] metres from [a] towards [deg]; good to well under a metre over some hundred metres. */
    fun ahead(a: LatLon, deg: Double, m: Double) =
        LatLon(a.lat + m * cos(deg.rad) / EARTH_R * 180 / PI, a.lon + m * sin(deg.rad) / (EARTH_R * cos(a.lat.rad)) * 180 / PI)

    fun interpolate(a: LatLon, b: LatLon, t: Double) = LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)

    /**
     * Equirectangular projection around [origin] in metres. Accurate to well under a metre over the
     * few hundred metres used for snapping, and far cheaper than geodesic maths at 1 Hz.
     */
    fun toLocal(origin: LatLon, p: LatLon): Pair<Double, Double> {
        val x = (p.lon - origin.lon).rad * EARTH_R * cos(origin.lat.rad)
        val y = (p.lat - origin.lat).rad * EARTH_R
        return x to y
    }

    private val Double.rad get() = this * PI / 180
}
