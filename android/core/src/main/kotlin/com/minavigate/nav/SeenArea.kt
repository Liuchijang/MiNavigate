package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import com.minavigate.protocol.Protocol
import com.minavigate.protocol.TileKey
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Which part of a tile the band will ever show on this route. A tile is 240 px wide and the screen 192, so with the road
 * between two columns more than half of what was sent never came on screen, and bytes are what makes the band restart
 * (decisions.md). Only holds while the rider is on the route, whose positions are always on the line itself.
 */
class SeenArea(private val route: Route, private val plan: HeadingPlan, private val zoom10: Int, private val screen: BandScreen = BandScreen.BAND_9) {
    /** Where the rider is while the map of a heading may show, and how far the band turns it there, clockwise. */
    private class Place(val u: Double, val v: Double, val leanDeg: Double)
    private val places = HashMap<Int, List<Place>>()

    /** [CELLS] x [CELLS] squares of [CELL_PX], row by row; true where the map is needed. */
    @Synchronized
    fun of(key: TileKey): BooleanArray {
        val t = Protocol.TILE_SIZE_PX
        val out = BooleanArray(CELLS * CELLS)
        for (p in places.getOrPut(key.space.heading5) { placesOf(key.space) }) {
            if (abs(p.leanDeg) > UPRIGHT_DEG) { addLeaning(out, key, p); continue }
            val left = cell(p.u - screen.anchorX - MARGIN_PX - key.tu * t)
            val right = cell(p.u - screen.anchorX + screen.width + MARGIN_PX - key.tu * t)
            val top = cell(p.v - screen.anchorY - MARGIN_PX - key.tv * t)
            val bottom = cell(p.v - screen.anchorY + screen.mapHeight + MARGIN_PX - key.tv * t)
            for (y in maxOf(top, 0)..minOf(bottom, CELLS - 1)) for (x in maxOf(left, 0)..minOf(right, CELLS - 1)) out[y * CELLS + x] = true
        }
        return out
    }

    /** Squares on screen while the map is turned. */
    private fun addLeaning(out: BooleanArray, key: TileKey, w: Place) {
        val t = Protocol.TILE_SIZE_PX
        // The far corner of the screen, and a square's own size.
        val reach = hypot(screen.anchorX.toDouble(), maxOf(screen.anchorY, screen.mapHeight - screen.anchorY).toDouble()) + 2 * CELL_PX
        val x0 = key.tu * t - w.u
        val y0 = key.tv * t - w.v
        if (x0 > reach || y0 > reach || x0 + t < -reach || y0 + t < -reach) return
        val c = cos(Math.toRadians(w.leanDeg))
        val s = sin(Math.toRadians(w.leanDeg))
        for (i in out.indices) {
            if (out[i]) continue
            val x = x0 + (i % CELLS + 0.5) * CELL_PX
            val y = y0 + (i / CELLS + 0.5) * CELL_PX
            val sx = x * c - y * s + screen.anchorX
            val sy = x * s + y * c + screen.anchorY
            if (sx > -LEAN_MARGIN_PX && sx < screen.width + LEAN_MARGIN_PX && sy > -LEAN_MARGIN_PX && sy < screen.mapHeight + LEAN_MARGIN_PX) out[i] = true
        }
    }

    private fun cell(px: Double) = Math.floorDiv(px.toInt(), CELL_PX)

    private fun placesOf(space: MapSpace): List<Place> = plan.legs.flatMapIndexed { i, leg ->
        if (leg.heading5 != space.heading5) return@flatMapIndexed emptyList()
        val from = maxOf(0.0, leg.fromM - SPARE_M)
        val to = minOf(route.lengthM, (plan.legs.getOrNull(i + 1)?.fromM ?: route.lengthM) + SPARE_M)
        generateSequence(from) { m -> if (m >= to) null else minOf(m + STEP_M, to) }.map { m ->
            TilePlanner.grid(space, route.pointAt(m), zoom10).let { (u, v) -> Place(u, v, plan.leanDeg(leg.heading5, m)) }
        }.toList()
    }

    companion object {
        const val CELL_PX = 8
        const val CELLS = Protocol.TILE_SIZE_PX / CELL_PX
        /** The band keeps the old map this much longer when tiles of the next are missing (LATE_DM in index.ux). */
        private const val SPARE_M = 25.0
        private const val STEP_M = 2.0
        /** The band glides up to 8 m (18 px) beside the road before it is told better. */
        private const val MARGIN_PX = 24
        /** Between two places the map turns some degrees more: that far from the rider a few pixels. */
        private const val LEAN_MARGIN_PX = 28
        private const val UPRIGHT_DEG = 1.0
    }
}
