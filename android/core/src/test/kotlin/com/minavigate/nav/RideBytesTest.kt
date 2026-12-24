package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a ride costs in tiles: the band restarts after a few MB of messages, so no tile may be sent twice. */
class RideBytesTest {
    @Test fun aRideSendsEachTileOnceAndKeepsTheScreenFilled() {
        // 6 km of city: 400 m north, 200 m east, and so on.
        val points = ArrayList<LatLon>().apply { add(LatLon(21.0, 105.8)) }
        repeat(20) { i -> points += points.last().let { if (i % 2 == 0) it.copy(lat = it.lat + 0.0036) else it.copy(lon = it.lon + 0.0019) } }
        val route = Route(points)
        val plan = HeadingPlan(route)
        for (speed in listOf(6.0, 14.0, 20.0)) {
            val held = LinkedHashSet<String>()
            val ever = HashSet<String>()
            var sent = 0
            var gaps = 0
            var ticks = 0
            var t = 0.0
            var calmUntil = 0.0
            var backToBack = 0
            // One tile per 0.35 s, the pace measured on the band.
            while (t * speed < route.lengthM) {
                val spot = RouteSpot(route, t * speed)
                val want = TilePlanner.ahead(plan, spot, speed.toFloat(), 183, 1)
                val (u, v) = TilePlanner.grid(MapSpace(plan.headingAt(spot.alongM), 1), route.pointAt(spot.alongM), 183)
                ticks++
                if (TilePlanner.screen(MapSpace(plan.headingAt(spot.alongM), 1), u, v, BandScreen.BAND_9.clear).any { it.id !in held }) gaps++
                val soon = TilePlanner.ahead(plan, spot, speed.toFloat(), 183, 1, lookaheadS = TilePlanner.SOON_S).toSet()
                want.firstOrNull { it.id !in held }?.takeIf { t >= calmUntil || it in soon }?.let { k ->
                    if (t < calmUntil) backToBack++
                    calmUntil = t + 0.35 + TilePlanner.CALM_GAP_MS / 1000.0
                    val keep = want.mapTo(HashSet()) { it.id }
                    held -= held.filter { it !in keep }.take(maxOf(0, held.size + 2 - TilePlanner.BAND_CACHE)).toSet()
                    held += k.id
                    ever += k.id
                    sent++
                }
                t += 0.35
            }
            println("RIDE $speed m/s: $sent tiles, $backToBack without a pause, $gaps of $ticks moments with a hole")
            assertEquals(ever.size, sent, "tiles sent twice at $speed m/s")
            // 35 at zoom 18; zoom 18.3 shows 1.23 times fewer metres per tile.
            assertTrue(sent / (route.lengthM / 1000) < 40, "$sent tiles for ${route.lengthM} m")
            assertTrue(gaps < ticks / 50, "$gaps of $ticks moments with a hole in the map")
        }
    }
}
