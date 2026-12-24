package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import com.minavigate.protocol.Protocol
import com.minavigate.protocol.TileKey
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertTrue

class SeenAreaTest {
    /** Straight, a right angle, a shallow bend and a winding stretch. */
    private val route = Route(
        listOf(
            LatLon(21.0, 105.8), LatLon(21.004, 105.8003), LatLon(21.0041, 105.803), LatLon(21.0060, 105.8052),
            LatLon(21.0068, 105.8056), LatLon(21.0074, 105.8064), LatLon(21.0085, 105.8066), LatLon(21.0110, 105.8067),
        ),
    )
    private val plan = HeadingPlan(route)
    private val seen = SeenArea(route, plan, 183)

    /** The map as the band turns it, up to 20 m past the change of tiles: no blank part above the panel, and every tile was asked for. */
    @Test fun nothingBlankShowsWhileTheMapTurns() {
        val s = BandScreen.BAND_9
        for ((i, leg) in plan.legs.withIndex()) {
            val to = plan.legs.getOrNull(i + 1)?.fromM ?: route.lengthM
            var m = leg.fromM + 0.7
            while (m < minOf(to + 20, route.lengthM)) {
                val space = MapSpace(leg.heading5, 1)
                val (u, v) = TilePlanner.grid(space, route.pointAt(m), 183)
                val lean = plan.leanDeg(leg.heading5, m)
                val r = Math.toRadians(lean)
                val asked = TilePlanner.screen(space, u, v, s.clear, lean).toSet()
                for (x in 0 until s.width step 13) for (y in 0 until s.clearHeight step 13) {
                    val dx = x - s.anchorX
                    val dy = y - s.anchorY
                    val gu = u + dx * kotlin.math.cos(r) + dy * kotlin.math.sin(r)
                    val gv = v - dx * kotlin.math.sin(r) + dy * kotlin.math.cos(r)
                    val k = TileKey.containing(space, gu, gv)
                    assertTrue(k in asked, "$k not asked for at $m, lean $lean")
                    val cx = floor((gu - k.tu * Protocol.TILE_SIZE_PX) / SeenArea.CELL_PX).toInt()
                    val cy = floor((gv - k.tv * Protocol.TILE_SIZE_PX) / SeenArea.CELL_PX).toInt()
                    assertTrue(seen.of(k)[cy * SeenArea.CELLS + cx], "blank at $x,$y, $m m, heading ${leg.heading5} leaning $lean")
                }
                m += 1.7
            }
        }
    }

    @Test fun everythingTheBandShowsIsThere() {
        val s = BandScreen.BAND_9
        val masks = HashMap<TileKey, BooleanArray>()
        var m = 0.0
        while (m < route.lengthM) {
            // Down to under the panel, and 15 px beside the road, where the map stands upright.
            for (h in listOf(plan.headingAt(m)).filter { plan.leanDeg(it, m) == 0.0 }) {
                val space = MapSpace(h, 1)
                val (u, v) = TilePlanner.grid(space, route.pointAt(m), 183)
                for (off in listOf(-15, 0, 15)) for (x in listOf(0, 40, 96, 150, s.width - 1)) for (y in listOf(0, 100, 260, 400, s.mapHeight - 1)) {
                    val gu = u + off - s.anchorX + x
                    val gv = v - s.anchorY + y
                    val k = TileKey.containing(space, gu, gv)
                    val cx = floor((gu - k.tu * Protocol.TILE_SIZE_PX) / SeenArea.CELL_PX).toInt()
                    val cy = floor((gv - k.tv * Protocol.TILE_SIZE_PX) / SeenArea.CELL_PX).toInt()
                    assertTrue(masks.getOrPut(k) { seen.of(k) }[cy * SeenArea.CELLS + cx], "hole at $m m, heading $h, $x,$y")
                }
            }
            m += 1.7
        }
        val needed = masks.values.sumOf { a -> a.count { it } }.toDouble() / masks.values.sumOf { it.size }
        println("SEEN ${masks.size} tiles, ${(needed * 100).toInt()} % of them ever on screen")
        assertTrue(needed < 0.75, "$needed")
    }
}
