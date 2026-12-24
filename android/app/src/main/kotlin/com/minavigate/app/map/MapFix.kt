package com.minavigate.app.map

import android.location.Location
import android.os.SystemClock
import com.minavigate.nav.LatLon
import com.minavigate.nav.RouteSpot

/**
 * One position for the band map. [bearingDeg] is null when standing still or unknown; [spot] is set while the
 * rider is on a route, and then decides position and heading. [atMs] is elapsedRealtime of the fix.
 */
data class MapFix(
    val at: LatLon,
    val bearingDeg: Float?,
    val speedMps: Float,
    val spot: RouteSpot? = null,
    val atMs: Long = SystemClock.elapsedRealtime(),
) {
    /** Speed to move the rider on with at [now]; 0 when standing, or when the fix is too old to go by. */
    fun movingMps(now: Long): Double = if (speedMps < MIN_PREDICT_MPS || now - atMs > MAX_PREDICT_MS) 0.0 else speedMps.toDouble()

    /** Metres along the route by [now]: a fix is up to a second old when shown, 10 m at city speed. */
    fun alongAt(now: Long): Double? {
        val s = spot ?: return null
        if (speedMps < MIN_PREDICT_MPS) return s.alongM
        return (s.alongM + speedMps * (now - atMs).coerceIn(0, MAX_PREDICT_MS) / 1000.0).coerceAtMost(s.route.lengthM)
    }

    companion object {
        private const val MAX_PREDICT_MS = 1_500L
        /** Slower than this counts as standing. */
        const val MIN_PREDICT_MPS = 1.5f
        /** Below walking pace the GPS bearing is noise. */
        private const val MIN_BEARING_SPEED = 1.0f

        fun of(l: Location) = MapFix(
            LatLon(l.latitude, l.longitude),
            l.bearing.takeIf { l.hasBearing() && l.hasSpeed() && l.speed >= MIN_BEARING_SPEED },
            if (l.hasSpeed()) l.speed else 0f,
            atMs = l.elapsedRealtimeNanos / 1_000_000,
        )
    }
}
