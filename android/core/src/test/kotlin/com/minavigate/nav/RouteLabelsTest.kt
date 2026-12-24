package com.minavigate.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RouteLabelsTest {
    private val a = LatLon(21.0, 105.8)
    private fun route(km: Double, s: Double?, corners: Int = 0): Route {
        val steps = corners + 1
        // Staircase: alternating north and east, so every step is a turn.
        val pts = (1..steps).runningFold(a) { p, i -> val d = km / steps / 111.2; if (i % 2 == 1) LatLon(p.lat + d, p.lon) else LatLon(p.lat, p.lon + d) }
        return Route(pts, durationS = s)
    }

    @Test fun eachRouteSaysWhatItIsGoodFor() {
        assertEquals(listOf("Fastest", "Shortest", "Fewest turns"), RouteLabels.of(listOf(route(5.0, 600.0, 4), route(4.0, 700.0, 3), route(6.0, 800.0))))
        assertEquals(listOf("Fastest", "Alternative"), RouteLabels.of(listOf(route(4.0, 600.0), route(5.0, 600.0, 2))))
        assertEquals(emptyList(), RouteLabels.of(emptyList()))
    }

    @Test fun mainStreetIsTheLongestInTotal() {
        val pts = listOf(a, LatLon(21.002, 105.8), LatLon(21.005, 105.8), LatLon(21.007, 105.8))
        assertEquals("Phố A", Route(pts, listOf("Phố A", "Phố B", "Phố A")).mainStreet())
        assertNull(Route(pts).mainStreet())
    }
}
