package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Makes driven road disappear from the band map. The route is part of the tiles, so a small piece of map, drawn with the
 * line starting further on, goes over the stretch just driven. Whole tiles did the same for some ten times the bytes,
 * and bytes are what makes the band restart (2026-12-22, decisions.md). Not thread-safe.
 */
class TrailEraser(private val zoom10: Int) {
    /** A rectangle of [space]'s grid, to be drawn with the route line starting at [toM]. */
    data class Patch(val space: MapSpace, val left: Int, val top: Int, val width: Int, val height: Int, val toM: Double)

    /** How far along the route each space is clean. Spaces come back: a road may head the same way after a short bend. */
    private val cleanM = HashMap<MapSpace, Double>()

    /**
     * What to cover next in [space]. [spot] is where the rider will be when the patch shows. [aheadM] is for a band that
     * shows patches only behind the rider: they can be there that much earlier.
     */
    fun next(space: MapSpace, plan: HeadingPlan, spot: RouteSpot, aheadM: Double = 0.0): Patch? {
        val clean = cleanM.getOrPut(space) { spot.alongM }
        val from = maxOf(clean, spot.alongM - REACH_M)
        // Road past the corner is still to be driven in this view.
        val last = minOf(plan.nextTurnM(spot.alongM) ?: Double.MAX_VALUE, spot.route.lengthM)
        val end = minOf(spot.alongM + LEAD_M + aheadM, last)
        // The stretch before a corner is often shorter than a step.
        if (end - from < when { aheadM <= 0 -> STEP_M; end == last -> MIN_STEP_M; else -> LONG_STEP_M }) return null
        val to = minOf(end, from + MAX_PIECE_M)
        var l = Double.MAX_VALUE
        var t = Double.MAX_VALUE
        var r = -Double.MAX_VALUE
        var b = -Double.MAX_VALUE
        var m = from
        while (true) {
            val (u, v) = TilePlanner.grid(space, spot.route.pointAt(m), zoom10)
            l = minOf(l, u); r = maxOf(r, u); t = minOf(t, v); b = maxOf(b, v)
            if (m >= to) break
            m = minOf(m + SAMPLE_M, to)
        }
        val left = floor(l - MARGIN_PX).toInt()
        val top = floor(t - MARGIN_PX).toInt()
        return Patch(space, left, top, ceil(r + MARGIN_PX).toInt() - left, ceil(b + MARGIN_PX).toInt() - top, to)
    }

    /** The first tile of [space] shows the line from [fromM] on; it may be some seconds before [next] is first asked. */
    fun tileDrawn(space: MapSpace, fromM: Double) { cleanM.putIfAbsent(space, fromM) }

    fun done(p: Patch) { cleanM[p.space] = p.toM }

    /** Forgets spaces of earlier routes and styles. */
    fun keepOnly(version: Int) { cleanM.keys.removeAll { it.version != version } }

    companion object {
        /**
         * Metres per patch for a band that shows them only behind the rider, so their length is not seen. Each new picture
         * stops the band's map for some 250 ms (measured 2026-12-23), so few and long ones. Ask [next] for at least this much ahead.
         */
        const val LONG_STEP_M = 35.0
        /** The arrow covers the line this far ahead of the rider (its tip is 22 px up, ~0.45 m/px). */
        private const val LEAD_M = 10.0
        /** Line that shows behind the arrow before a patch is worth sending. */
        private const val STEP_M = 14.0
        private const val MIN_STEP_M = 3.0
        private const val MAX_PIECE_M = 40.0
        /** As far as the band shows road behind the rider (187 px), with some to spare. */
        private const val REACH_M = 130.0
        private const val SAMPLE_M = 2.0
        /** Half the line with its edge (10 px), and turn dots (10.5 px). */
        private const val MARGIN_PX = 12.0
    }
}
