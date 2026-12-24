package com.minavigate.nav

import com.minavigate.protocol.Maneuver
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavTest {
    // An L-shaped route: ~111 m north, then ~104 m east (right turn).
    private val l = Route(
        listOf(LatLon(21.0, 105.0), LatLon(21.001, 105.0), LatLon(21.001, 105.001)),
        listOf("North St", "East St"),
    )

    @Test
    fun geometryBasics() {
        assertTrue(abs(Geo.distanceM(LatLon(21.0, 105.0), LatLon(21.001, 105.0)) - 111.2) < 0.5)
        assertTrue(abs(Geo.bearingDeg(LatLon(21.0, 105.0), LatLon(21.0, 105.001)) - 90) < 0.1)
        assertEquals(90.0, Geo.turnDeg(0.0, 90.0), 1e-9)
        assertEquals(-90.0, Geo.turnDeg(0.0, 270.0), 1e-9)
        assertEquals(20.0, Geo.turnDeg(350.0, 10.0), 1e-9)
    }

    @Test
    fun maneuversDerivedFromGeometry() {
        assertEquals(listOf(Maneuver.RIGHT, Maneuver.ARRIVE), l.maneuvers.map { it.maneuver })
        assertEquals("East St", l.maneuvers[0].street)
        assertEquals(Maneuver.CONTINUE, Route.classify(10.0))
        assertEquals(Maneuver.SLIGHT_LEFT, Route.classify(-30.0))
        assertEquals(Maneuver.U_TURN, Route.classify(175.0))
    }

    /** South, across the middle of a divided street and back north, or round to the east, [gapM] between the two turns. */
    private fun twoTurns(gapM: Double, first: Maneuver, second: Maneuver, back: Boolean, side: Int = 1): List<Maneuver> {
        fun p(x: Double, y: Double) = LatLon(21.0 + y / 111_195, 105.0 + side * x / 103_800)
        val r = Route(listOf(p(0.0, 200.0), p(0.0, 0.0), p(gapM, 0.0), p(gapM, if (back) 200.0 else -200.0)), null,
            listOf(PlannedTurn(1, first, "A"), PlannedTurn(2, second, "B")))
        return r.maneuvers.map { it.maneuver }
    }

    @Test fun turningBackOverADividedStreetIsAUTurn() {
        val l = Maneuver.LEFT; val r = Maneuver.RIGHT
        assertEquals(listOf(Maneuver.U_TURN, l, Maneuver.ARRIVE), twoTurns(40.0, Maneuver.SLIGHT_LEFT, l, back = true))
        assertEquals(listOf(Maneuver.U_TURN_RIGHT, r, Maneuver.ARRIVE), twoTurns(40.0, r, r, back = true, side = -1))
        assertEquals(listOf(l, l, Maneuver.ARRIVE), twoTurns(90.0, l, l, back = true), "round a block")
        assertEquals(listOf(l, r, Maneuver.ARRIVE), twoTurns(40.0, l, r, back = false), "a jog is not one")
    }

    @Test
    fun followerSnapsAndCountsDown() {
        val f = RouteFollower(l)
        val p = f.update(LatLon(21.0005, 105.00005)) // ~55 m north, ~5 m east of the line
        assertFalse(p.offRoute)
        assertTrue(abs(p.alongM - 55.6) < 2, "along=${p.alongM}")
        assertEquals(Maneuver.RIGHT, p.next.maneuver)
        assertTrue(abs(p.distanceToNextM - 55.6) < 2)
        assertEquals("North St", p.street)

        val after = f.update(LatLon(21.001, 105.0005))
        assertEquals(Maneuver.ARRIVE, after.next.maneuver)
        assertEquals("East St", after.street)
    }

    @Test
    fun offRouteKeepsLastGoodPosition() {
        val f = RouteFollower(l)
        f.update(LatLon(21.0005, 105.0))
        val p = f.update(LatLon(21.0005, 105.002)) // ~200 m east
        assertTrue(p.offRoute)
        assertTrue(abs(p.alongM - 55.6) < 2)
    }

    @Test
    fun loopDoesNotJumpToLaterLap() {
        val loop = SimulatedRunner.HOAN_KIEM
        val f = RouteFollower(loop)
        // Start and end share a point; at the start we must match along=0, not the end of the loop.
        val p = f.update(loop.points.first())
        assertTrue(p.alongM < 5, "along=${p.alongM}")
    }

}
