package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import com.minavigate.protocol.WebMercator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FreeRoadTest {
    private val z = 183
    private val o = LatLon(21.03, 105.85)
    private fun at(x: Double, y: Double) = LatLon(o.lat + y / 111_195, o.lon + x / (111_195 * cos(Math.toRadians(o.lat))))

    private class Result(val jumpM: Double, val degPerStep: Double, val lateMs: Int, val offM: Double, val sent: Int, val turns: List<Int>, val road: FreeRoad)

    /** Rides [parts] (seconds, degrees turned in them) with a noisy fix a second; what the band shows is looked at every 50 ms. */
    private fun ride(parts: List<Pair<Int, Double>>, mps: Double = 8.0, noiseM: Double = 1.0, noiseDeg: Double = 2.0): Result {
        val r = Random(5)
        val f = FreeRoad(z, MapSpace(0, 1))
        val m = WebMercator.metersPerPixel(o.lat, z)
        var x = 0.0; var y = 0.0; var h = 0.0; var now = 1_000_000L
        var last: FreeRoad.Pose? = null
        var jump = 0.0; var spin = 0.0; var late = 0; var worst = 0; var off = 0.0; var sent = 0
        val turns = ArrayList<Int>()
        var along = Double.NaN
        for ((s, deg) in parts) for (i in 0 until s * 20) {
            if (i == 0) late = 0
            if ((now / 50) % 20 == 0L) {
                if (f.fix(at(x + r.nextDouble(-noiseM, noiseM), y + r.nextDouble(-noiseM, noiseM)), (h + r.nextDouble(-noiseDeg, noiseDeg) + 360) % 360, mps, now)) sent++
                if (f.turn(now, 1) { _, _ -> true }) { turns += f.way(now)!!.legs.last().space.substringBefore('.').toInt(36); sent++ }
            }
            // As the band rides (glideBy in index.ux): what is missing is made good over 0.6 s, never backwards.
            val to = f.alongAt(now)
            along = if (along.isNaN()) to else along + maxOf(0.0, mps * 0.05 + (to - along - mps * 0.05) * 0.05 / 0.6)
            val p = f.pose(along)!!
            last?.let { jump = maxOf(jump, hypot(p.x - it.x, p.y - it.y) * m); spin = maxOf(spin, abs(Geo.turnDeg(it.deg, p.deg))) }
            last = p
            val (wx, wy) = at(x, y).let { WebMercator.toPixelExact(it.lat, it.lon, z) }
            off = maxOf(off, hypot(p.x - wx, p.y - wy) * m)
            if (deg == 0.0 && abs(Geo.turnDeg(p.deg, h)) > 10) { late += 50; worst = maxOf(worst, late) }
            h += deg / (s * 20)
            x += sin(Math.toRadians(h)) * mps / 20; y += cos(Math.toRadians(h)) * mps / 20
            now += 50
        }
        return Result(jump, spin, worst, off, sent, turns, f)
    }

    @Test fun straightOnStaysUprightAndQuiet() {
        val r = ride(listOf(60 to 0.0))
        assertEquals(emptyList(), r.turns)
        assertEquals(0.0, r.degPerStep)
        assertTrue(r.sent < 60, "${r.sent} messages")
    }

    @Test fun atACornerTheMapTurnsEvenlyAndChangesTilesOnce() {
        for (deg in listOf(90.0, -90.0, 120.0)) {
            val r = ride(listOf(10 to 0.0, 3 to deg, 15 to 0.0))
            println("corner $deg: jump ${r.jumpM} m, ${r.degPerStep} deg per step, late ${r.lateMs} ms, off ${r.offM} m, tiles ${r.turns}, sent ${r.sent}")
            assertTrue(r.turns.size in 1..2, "${r.turns}")
            assertEquals(0.0, abs(Geo.turnDeg(r.turns.last() * 5.0, deg)), 5.1)
            assertTrue(r.jumpM < 1.6, "jumps ${r.jumpM} m in 50 ms, 0.4 would be even")
            assertTrue(r.lateMs <= 1_500, "${r.lateMs} ms after the corner still more than 10 degrees behind")
            assertTrue(r.degPerStep < 3.5, "${r.degPerStep} degrees in 50 ms")
            assertTrue(r.offM < 8, "${r.offM} m off")
        }
    }

    @Test fun aNewVersionKeepsTheOldTilesUntilTheNewOnesAreThere() {
        val f = FreeRoad(z, MapSpace(0, 1))
        f.fix(o, 0.0, 8.0, 1_000)
        assertTrue(!f.turn(1_000, 2) { _, _ -> false })
        assertEquals(MapSpace(0, 2), f.candidate)
        assertEquals(MapSpace(0, 1), f.space)
        assertTrue(f.tiles(1_000, 2).let { t -> t.isNotEmpty() && t.all { it.space.version == 2 } })
        assertTrue(f.turn(1_500, 2) { _, _ -> true })
        assertEquals(listOf("0.1", "0.2"), f.way(1_500)!!.legs.map { it.space })
        f.turn(4_000, 2) { _, _ -> true }
        assertEquals(listOf("0.2"), f.way(4_000)!!.legs.map { it.space })
    }

    @Test fun standingStillHoldsTheMap() {
        val f = FreeRoad(z, MapSpace(0, 1))
        f.fix(o, 0.0, 8.0, 1_000)
        f.fix(at(0.0, 8.0), null, 0.0, 2_000)
        for (i in 1..20) assertTrue(!f.fix(at(0.5, 8.5), null, 0.0, 2_000L + i * 1_000))
        assertEquals(0, f.way(30_000)!!.speedDms)
        assertEquals(MapSpace(0, 1), f.space)
    }

    @Test fun aFarFixIsAJumpForTheBandToo() {
        val f = FreeRoad(z, MapSpace(0, 1))
        f.fix(o, 0.0, 8.0, 1_000)
        val before = f.way(1_000)!!.alongDm
        f.fix(at(200.0, 0.0), 0.0, 8.0, 2_000)
        assertTrue(f.way(2_000)!!.alongDm - before > 360)
    }

    @Test fun aWayFitsOneMessage() {
        val f = FreeRoad(z, MapSpace(0, 1))
        f.fix(o, 45.0, 30.0, 1_000)
        assertTrue(com.minavigate.protocol.Codec.encode(f.way(1_000)!!).length < 600)
    }
}
