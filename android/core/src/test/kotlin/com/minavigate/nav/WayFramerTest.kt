package com.minavigate.nav

import com.minavigate.protocol.Codec
import com.minavigate.protocol.Way
import com.minavigate.protocol.WayOn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WayFramerTest {
    private val route = Route(ArrayList<LatLon>().apply {
        add(LatLon(21.0, 105.8))
        repeat(24) { i -> this += last().let { if (i % 2 == 0) it.copy(lat = it.lat + 0.0021) else it.copy(lon = it.lon + 0.0014 + i * 0.00003) } }
    })
    private val plan = HeadingPlan(route)
    private fun way(m: Double, mps: Double, version: Int = 1, spareS: Double = 0.0) = TilePlanner.way(plan, RouteSpot(route, m), mps, 183, version, spareS)

    /** The band's own reading of its messages must be what the full message says, at every moment and every speed. */
    @Test fun theBandKnowsTheSameRoadForFewerBytes() {
        val f = WayFramer()
        var held: Way? = null
        var full = 0
        var sent = 0
        var m = 0.0
        var t = 0L
        while (m < route.lengthM) {
            val mps = when ((t / 1000) % 90) { in 0..19 -> 0.0; in 20..30 -> 3.0; in 31..70 -> 8.0; else -> 14.0 }
            val fresh = way(m, mps)
            full += Codec.encode(fresh).length
            val msg = f.frame(fresh, t) { way(m, mps, spareS = WayFramer.SPARE_S) }
            sent += Codec.encode(msg).length
            assertEquals(msg, Codec.decode(Codec.encode(msg)))
            if (msg is Way) held = msg
            val h = held!!
            val along = if (msg is WayOn) msg.alongDm else (msg as Way).alongDm
            assertEquals(fresh.alongDm, along)
            fresh.points.forEachIndexed { i, p -> assertEquals(p, h.points[fresh.first + i - h.first], "at $m m") }
            // The map for every place the band may ride to before the next message.
            for (k in 0..90) {
                val at = along + k * fresh.speedDms / 10
                if (at > (fresh.first + fresh.points.size - 1) * fresh.stepDm) break
                assertEquals(fresh.legs.lastOrNull { it.fromDm <= at } ?: fresh.legs.first(), h.legs.lastOrNull { it.fromDm <= at } ?: h.legs.first(), "map at $at dm")
            }
            m += mps * 2
            t += 2_000
        }
        println("WAY ${t / 1000} s: $full B before, $sent B now, ${full * 1000 / t} -> ${sent * 1000 / t} B/s")
        assertTrue(sent < full / 2, "$sent of $full")
    }

    @Test fun fullAgainWhenAnythingDiffers() {
        val f = WayFramer()
        fun ask(m: Double, t: Long, version: Int = 1) = f.frame(way(m, 8.0, version), t) { way(m, 8.0, version, WayFramer.SPARE_S) }
        assertIs<Way>(ask(100.0, 0))
        assertIs<WayOn>(ask(116.0, 2_000))
        assertIs<Way>(ask(130.0, 4_000, version = 2), "other tiles")
        assertIs<Way>(ask(60.0, 6_000, version = 2), "back along the road")
        assertIs<Way>(ask(400.0, 8_000, version = 2), "past its end")
        assertIs<WayOn>(ask(416.0, 10_000, version = 2))
        f.reset()
        assertIs<Way>(ask(420.0, 11_000, version = 2), "after a lost message")
        assertIs<Way>(ask(424.0, 27_000, version = 2), "now and then")
    }
}
