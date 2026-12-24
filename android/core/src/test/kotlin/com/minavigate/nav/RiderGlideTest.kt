package com.minavigate.nav

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RiderGlideTest {
    private val dt = 1 / 30.0

    @Test fun keepsUpWithASteadyRiderWithoutLag() {
        val g = RiderGlide()
        for (i in 0..300) {
            val target = 10.0 * i * dt
            assertTrue(abs(g.step(dt, target, 10.0) - target) < 0.01)
        }
    }

    @Test fun aLateFixIsCaughtUpSmoothly() {
        val g = RiderGlide()
        g.step(dt, 0.0, 10.0)
        var last = 0.0
        var target = 5.0
        repeat(60) {
            target += 10 * dt
            val now = g.step(dt, target, 10.0)
            assertTrue(now - last < 1.0, "jump of ${now - last} m")
            last = now
        }
        assertEquals(target, last, 0.1)
    }

    @Test fun neverReversesForASmallCorrectionButFollowsABigOne() {
        val g = RiderGlide()
        assertEquals(100.0, g.step(dt, 100.0, 0.0))
        assertEquals(100.0, g.step(dt, 95.0, 0.0))
        assertEquals(20.0, g.step(dt, 20.0, 0.0))
        assertEquals(500.0, g.step(dt, 500.0, 0.0))
    }

    @Test fun aPieceOfTheRouteKeepsItsCorners() {
        val r = Route(listOf(LatLon(21.0, 105.8), LatLon(21.009, 105.8), LatLon(21.009, 105.805)))
        val corner = r.cumulativeM[1]
        val piece = r.pointsBetween(corner - 50, corner + 50)
        assertEquals(3, piece.size)
        assertEquals(r.points[1], piece[1])
        assertEquals(2, r.pointsBetween(10.0, 20.0).size)
        assertEquals(2, r.pointsBetween(r.lengthM, r.lengthM + 50).size)
    }
}
