package com.minavigate.nav

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The ride of 2026-12-23 again, second by second, through the code that decides what the band shows. */
class RideReplayTest {
    private val ride = RideReplay.recorded()

    /** 3 km with a corner every 300 m; the log does not say where the real one ran. */
    private val route = Route(ArrayList<LatLon>().apply {
        add(LatLon(21.0, 105.8))
        repeat(10) { i -> add(last().let { if (i % 2 == 0) it.copy(lat = it.lat + 0.0027) else it.copy(lon = it.lon + 0.0029) }) }
    })

    /** Metres between where the rider was and where the band put them, every second. */
    private fun errors(satellites: (Long) -> Boolean): List<Double> {
        val guide = RouteGuide(route)
        val chooser = FixChooser()
        var shown = 0.0
        return (0..ride.durationMs / 1000).map { s ->
            val ms = s * 1000
            // The network keeps answering all the time, as it did on the ride.
            val net = ride.seen.last { it.atMs <= ms || it === ride.seen.first() }
            if (chooser.accept(false, ms)) (guide.update(route.pointAt(net.alongM), net.accuracyM) as? RouteGuide.State.OnRoute)?.let { shown = it.alongM }
            if (satellites(ms) && chooser.accept(true, ms)) (guide.update(ride.at(ms, route).at, 6.0) as? RouteGuide.State.OnRoute)?.let { shown = it.alongM }
            abs(shown - ride.alongAt(ms).first)
        }
    }

    @Test fun theRecordingIsWhatTheLogSaid() {
        assertTrue(ride.drops.size > 50)
        assertTrue(ride.drops.sumOf { it.downMs } > ride.durationMs / 3, "the band was away for more than a third of the time")
        assertTrue((0..ride.durationMs step 1000).maxOf { ride.alongAt(it).second } < 25)
    }

    @Test fun aPartOfTheRideMovesLikeTheWhole() {
        for ((from, to) in listOf(125 to 185, 328 to 398)) {
            val part = ride.part(from, to)
            val m0 = ride.alongAt(from * 1000L).first
            for (s in from..to) assertEquals(ride.alongAt(s * 1000L).first - m0, part.alongAt((s - from) * 1000L).first, 25.0, "$from-$to at $s s")
        }
    }

    @Test fun aSteadyRideGoesAllTheWayFromWhereItStarts() {
        val steady = RideReplay.steady(190, 790)
        assertEquals(75_000, steady.durationMs)
        val guide = RouteGuide(route)
        for (s in 0..74) {
            val m = steady.at(s * 1000L, route)
            assertEquals(190.0 + 8 * s, m.alongM, 0.1)
            assertEquals(m.alongM, assertIs<RouteGuide.State.OnRoute>(guide.update(m.at, 6.0)).alongM, 12.0)
        }
    }

    @Test fun satellitesKeepTheRiderInPlaceWhereTheNetworkDidNot() {
        val before = errors { false }
        val after = errors { true }
        println("REPLAY network only: worst ${before.max().toInt()} m, average ${before.average().toInt()} m; with satellites: worst ${after.max().toInt()} m, average ${"%.1f".format(after.average())} m")
        assertTrue(before.max() > 100, "the replay no longer shows the fault it was made for")
        assertTrue(after.max() < 15, "worst ${after.max()} m")
    }

    @Test fun aTunnelFallsBackAndRecovers() {
        val e = errors { it !in 240_000..270_000 }
        assertTrue(e.drop(280).max() < 15, "still wrong after the satellites came back")
    }

    @Test fun networkOnlyStandsInWhileSatellitesAreSilent() {
        val c = FixChooser()
        assertTrue(c.accept(false, 0))
        assertTrue(c.accept(true, 1_000))
        assertTrue(!c.accept(false, 8_000))
        assertTrue(c.accept(false, 9_500))
        assertTrue(c.accept(true, 10_000))
        assertTrue(!c.accept(false, 10_500))
    }

    @Test fun farOffIsNoticedEvenWithARoughFix() {
        val g = RouteGuide(route)
        g.update(route.pointAt(10.0), 5.0)
        val away = LatLon(21.0, 105.7925) // ~780 m west, as at 08:38 on the ride
        repeat(2) { g.update(away, 50.0) }
        assertIs<RouteGuide.State.OffRoute>(g.update(away, 50.0))
    }

    @Test fun roughFixesBesideTheRouteCountInTheEnd() {
        val g = RouteGuide(route)
        val beside = LatLon(21.001, 105.7994) // ~60 m west: within twice the error of each single fix
        repeat(9) { assertIs<RouteGuide.State.OnRoute>(g.update(beside, 45.0)) }
        assertIs<RouteGuide.State.OffRoute>(g.update(beside, 45.0))
    }

    @Test fun theBandMayGlideOnlyAsFarAsTheRoadIsStraight() {
        val plan = HeadingPlan(route)
        assertEquals(6_000, TilePlanner.glideMs(plan, RouteSpot(route, 50.0), 8.0))
        assertTrue(TilePlanner.glideMs(plan, RouteSpot(route, 280.0), 8.0) in 1_000..3_000, "a corner at 300 m")
    }

    @Test fun theBandKnowsTheWayRoundTheNextCorner() {
        val plan = HeadingPlan(route)
        val way = TilePlanner.way(plan, RouteSpot(route, 280.0), 8.0, 183, 1)
        assertEquals(2, way.legs.size)
        val at = { m: Double -> way.points[((m * 10) / way.stepDm).toInt() - way.first] }
        assertEquals(plan.headingAt(250.0) * 5, at(280.0).deg)
        assertEquals(plan.headingAt(340.0) * 5, at(340.0).deg)
        assertTrue(way.first * way.stepDm <= way.alongDm && (way.first + way.points.size - 1) * way.stepDm >= way.alongDm + 700)
        TilePlanner.way(plan, RouteSpot(route, route.lengthM), 8.0, 183, 1).let { assertTrue(it.points.isNotEmpty() && it.legs.isNotEmpty()) }
    }

    @Test fun stoppingAtACornerDoesNotTurnTheMapBack() {
        val moving = TilePlanner.turnPoint(null, 298.0, 3.2)
        assertEquals(301.2, moving, 0.01)
        assertEquals(moving, TilePlanner.turnPoint(moving, 297.0, 0.0))
        assertEquals(250.0, TilePlanner.turnPoint(moving, 250.0, 0.0), "really gone back")
    }

    @Test fun rerouteKeepsOnlyThePointsStillToCome() {
        val stops = listOf(route.pointAt(600.0), route.pointAt(2_000.0))
        assertEquals(stops, route.stopsAhead(stops, route.pointAt(100.0), 100.0))
        assertEquals(stops.drop(1), route.stopsAhead(stops, route.pointAt(900.0), 900.0))
    }
}
