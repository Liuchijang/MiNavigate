package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeadingPlanTest {
    private val origin = LatLon(21.0, 105.0)
    private fun at(eastM: Double, northM: Double) = LatLon(origin.lat + northM / 111_195.0, origin.lon + eastM / (111_195.0 * cos(Math.toRadians(origin.lat))))
    private fun route(vararg p: Pair<Double, Double>) = Route(p.map { at(it.first, it.second) })

    @Test fun sharpCornerTurnsOnceAtTheCorner() {
        val plan = HeadingPlan(route(0.0 to 0.0, 0.0 to 300.0, 300.0 to 300.0))
        assertEquals(listOf(0, 18), plan.legs.map { it.heading5 }, "${plan.legs}")
        assertTrue(abs(plan.legs[1].fromM - 300) <= 10, "${plan.legs}")
        assertEquals(plan.legs[1].fromM, plan.nextTurnM(100.0))
        assertEquals(null, plan.nextTurnM(400.0))
    }

    @Test fun roundedCornerAlsoTurnsOnce() {
        // A 15 m radius bend in 10 pieces.
        val bend = (0..10).map { val a = Math.toRadians(it * 9.0); (15 - 15 * cos(a)) to (200 + 15 * sin(a)) }
        val plan = HeadingPlan(route(0.0 to 0.0, *bend.toTypedArray(), 300.0 to 215.0))
        assertEquals(listOf(0, 18), plan.legs.map { it.heading5 }, "${plan.legs}")
    }

    @Test fun aShortStreetBetweenTwoCornersTurnsTheMapTwice() {
        for (m in listOf(23.0, 30.0)) {
            val plan = HeadingPlan(route(0.0 to 0.0, 0.0 to 100.0, m to 100.0, m to 250.0))
            assertEquals(listOf(0, 18, 0), plan.legs.map { it.heading5 }, "$m m: ${plan.legs}")
            assertEquals(90.0, plan.roadDeg(100 + m / 2), 3.0)
        }
    }

    /** User, 2026-12-24: the arrow must run along the road at all times, also where it only bends. */
    @Test fun theArrowRunsAlongABendingRoad() {
        val bend = (0..45).map { val a = Math.toRadians(it * 2.0); (150 - 150 * cos(a)) to (100 + 150 * sin(a)) }
        val r = route(0.0 to 0.0, *bend.toTypedArray(), 400.0 to 250.0)
        val plan = HeadingPlan(r)
        var m = 10.0
        while (m < r.lengthM - 10) {
            val h = plan.headingAt(m)
            val road = Geo.bearingDeg(r.pointAt(m - 3), r.pointAt(m + 3))
            assertTrue(abs(Geo.turnDeg(h * 5.0 - plan.leanDeg(h, m), road)) <= 4.5, "at $m")
            assertTrue(abs(plan.leanDeg(h, m)) <= 50, "names lean ${plan.leanDeg(h, m)} at $m")
            m += 1.0
        }
    }

    @Test fun theMapsChangeWhenTheTurnIsOver() {
        val plan = HeadingPlan(route(0.0 to 0.0, 0.0 to 300.0, 300.0 to 300.0))
        val m = plan.legs[1].fromM
        assertEquals(0.0, plan.leanDeg(18, m), 0.01)
        assertTrue(m in 300.0..320.0, "$m")
        assertEquals(-45.0, plan.leanDeg(0, 298.5), 15.0)
    }

    @Test fun wigglesDoNotTurnTheMap() {
        val pts = (0..40).map { (if (it % 2 == 0) 0.0 else 3.0) to it * 20.0 }
        assertEquals(listOf(0), HeadingPlan(route(*pts.toTypedArray())).legs.map { it.heading5 })
    }

    @Test fun northwardHeadingsAverageAcrossZero() {
        val plan = HeadingPlan(route(0.0 to 0.0, -2.0 to 100.0, 0.0 to 200.0))
        assertEquals(1, plan.legs.size)
        assertTrue(plan.legs[0].heading5 in setOf(71, 0, 1))
    }

    /** Leaning a few degrees for minutes takes the band twice as long per step (2026-12-24). */
    @Test fun onALongStraightTheMapStandsUpright() {
        // Bends of 12 degrees between straights of 200 m.
        val r = route(0.0 to 0.0, 0.0 to 200.0, 41.6 to 395.6, 41.6 to 600.0)
        val plan = HeadingPlan(r)
        for (m in listOf(20.0, 100.0, 170.0, 230.0, 300.0, 370.0, 430.0, 500.0)) assertEquals(0.0, abs(plan.leanDeg(plan.headingAt(m), m)), 0.01, "at $m: ${plan.legs}")
        assertTrue(plan.legs.size <= 3, "${plan.legs}")
    }

    @Test fun tinyRouteHasALeg() = assertEquals(1, HeadingPlan(route(0.0 to 0.0, 1.0 to 1.0)).legs.size)

    @Test fun holdIgnoresJitterAndStops() {
        val h = HeadingHold()
        assertEquals(0, h.update(null))
        assertEquals(18, h.update(92f))
        assertEquals(18, h.update(100f))
        assertEquals(18, h.update(null))
        assertEquals(36, h.update(178f))
        h.set(0)
        assertEquals(0, h.update(355f), "wraps at north")
    }

    @Test fun screenIsSmallAndStartsUnderTheRider() {
        val s = MapSpace(0, 1)
        for (o in 0 until 240 step 17) {
            val u = 10_000.0 + o; val v = 20_000.0 + o * 3
            val keys = TilePlanner.screen(s, u, v)
            assertTrue(TilePlanner.screen(s, u, v, BandScreen.BAND_9.clear).size <= 6)
            assertTrue(keys.size <= 8, "${keys.size}")
            assertEquals(com.minavigate.protocol.TileKey.containing(s, u, v), keys.first { it.tu * 240 <= u && u < it.tu * 240 + 240 && it.tv * 240 <= v && v < it.tv * 240 + 240 })
        }
    }

    /** The point of the whole design: the turned map is on the band before the corner. */
    @Test fun nextHeadingIsPrefetchedBeforeTheCorner() {
        val r = route(0.0 to 0.0, 0.0 to 500.0, 500.0 to 500.0)
        val plan = HeadingPlan(r)
        val w = TilePlanner.ahead(plan, RouteSpot(r, 380.0), 8f, 175, 1)
        assertTrue(w.size <= TilePlanner.BAND_CACHE)
        assertEquals(w.size, w.distinct().size)
        assertEquals(0, w.first().space.heading5)
        val corner = plan.nextTurnM(380.0)!!
        val (u, v) = TilePlanner.grid(MapSpace(18, 1), r.pointAt(corner), 175)
        assertTrue(w.containsAll(TilePlanner.screen(MapSpace(18, 1), u, v)), "the whole first screen after the turn")
    }
}
