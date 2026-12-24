package com.minavigate.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RouteTrailTest {
    // 1 km north, then 500 m east.
    private val route = Route(listOf(LatLon(21.0, 105.8), LatLon(21.009, 105.8), LatLon(21.009, 105.805)))
    private val plan = HeadingPlan(route)
    private val z = 175

    @Test fun restOfRouteStartsAtTheRider() {
        val rest = route.pointsFrom(500.0)
        assertEquals(3, rest.size)
        assertTrue(Geo.distanceM(rest[0], route.pointAt(500.0)) < 0.01)
        assertEquals(route.points, route.pointsFrom(0.0))
        assertEquals(2, route.pointsFrom(route.lengthM + 5).size)
    }

    @Test fun lineStartsAtTheRider() {
        val spot = RouteSpot(route, 100.0)
        val here = TilePlanner.ahead(plan, spot, 10f, z, 1).first()
        assertEquals(100.0, RouteTrail.startOf(here, plan, spot))
    }

    @Test fun tilesForAfterTheCornerStartAtTheCorner() {
        val corner = plan.legs[1].fromM
        val east = TilePlanner.ahead(plan, RouteSpot(route, corner - 100), 10f, z, 1).first { it.space.heading5 != 0 }
        assertEquals(corner, RouteTrail.startOf(east, plan, RouteSpot(route, corner - 100)))
    }
}
