package com.minavigate.nav

import com.minavigate.protocol.Maneuver
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OwnRoutingTest {
    private fun encode6(points: List<LatLon>): String = buildString {
        var pLat = 0L
        var pLon = 0L
        fun put(v: Long) {
            var x = if (v < 0) (v shl 1).inv() else v shl 1
            while (x >= 0x20) { append(((0x20 or (x and 0x1F).toInt()) + 63).toChar()); x = x shr 5 }
            append((x + 63).toInt().toChar())
        }
        for (p in points) {
            val lat = (p.lat * 1e6).roundToLong(); val lon = (p.lon * 1e6).roundToLong()
            put(lat - pLat); put(lon - pLon); pLat = lat; pLon = lon
        }
    }

    // East ~300 m along Phố A, left into Phố B for ~200 m north, then a roundabout.
    private val a = LatLon(21.0300, 105.8000)
    private val b = LatLon(21.0300, 105.8029)
    private val c = LatLon(21.0318, 105.8029)
    private val d = LatLon(21.0320, 105.8031)
    private val e = LatLon(21.0336, 105.8031)

    private fun response(): String = """
        {"trip":{"summary":{"length":0.7,"time":120.0},"legs":[{"shape":"${encode6(listOf(a, b, c, d, e))}","maneuvers":[
          {"type":1,"street_names":["Phố A"],"begin_shape_index":0,"end_shape_index":1},
          {"type":15,"street_names":["Phố B"],"begin_shape_index":1,"end_shape_index":2},
          {"type":26,"street_names":["Vòng xoay C"],"begin_shape_index":2,"end_shape_index":3,"roundabout_exit_count":2},
          {"type":27,"street_names":["Phố D"],"begin_shape_index":3,"end_shape_index":4},
          {"type":4,"begin_shape_index":4,"end_shape_index":4}
        ]}]}}
    """.trimIndent()

    @Test fun polylineRoundTrips() {
        val pts = listOf(a, b, LatLon(-33.86882, 151.20929))
        assertEquals(pts, Valhalla.decodePolyline6(encode6(pts)))
    }

    @Test fun parsesTurnsStreetsAndRoundaboutExit() {
        val r = Valhalla.parse(response())
        assertEquals(5, r.points.size)
        assertEquals(listOf(Maneuver.LEFT, Maneuver.ROUNDABOUT, Maneuver.ARRIVE), r.maneuvers.map { it.maneuver })
        assertEquals("Phố B", r.maneuvers[0].street)
        assertEquals("Phố D", r.maneuvers[1].street, "roundabout names the street it leads to")
        assertEquals(2, r.maneuvers[1].exit)
        assertEquals(listOf("Phố A", "Phố B", "Vòng xoay C", "Phố D"), r.streets)
        assertEquals(120.0, r.durationS)
    }

    @Test fun alternatesFollowTheBestRoute() {
        val one = response()
        val trip = one.substringAfter("{\"trip\":").substringBeforeLast("}")
        assertEquals(1, Valhalla.parseAll(one).size)
        val both = Valhalla.parseAll("""{"trip":$trip,"alternates":[{"trip":${trip.replace("120.0", "150.0")}}]}""")
        assertEquals(listOf(120.0, 150.0), both.map { it.durationS })
        assertTrue("\"alternates\":2" in Valhalla.request(a, b, Vehicle.CAR, alternates = 2))
    }

    @Test fun errorResponseThrows() {
        val e = runCatching { Valhalla.parse("""{"error_code":442,"error":"No path could be found"}""") }.exceptionOrNull()
        assertTrue(e?.message.orEmpty().contains("No path"))
    }

    @Test fun requestAvoidsExpresswaysOnAMotorbike() {
        val body = Valhalla.request(a, e, Vehicle.MOTORCYCLE, headingDeg = 90.0)
        assertTrue(""""use_highways":0.0""" in body, body)
        assertTrue(""""heading":90""" in body, body)
        assertTrue(""""costing":"motorcycle"""" in body)
    }

    @Test fun guideAnnouncesTheNextTurnThenArrives() {
        val g = RouteGuide(Valhalla.parse(response()))
        val s = g.update(LatLon(21.0300, 105.8010))
        assertIs<RouteGuide.State.OnRoute>(s)
        assertEquals(Maneuver.LEFT, s.turn.maneuver)
        assertEquals("Phố B", s.turn.street)
        assertTrue(s.turn.distanceM in 180..220, "${s.turn.distanceM}")
        assertTrue(s.turn.remainingS in 1..120)
        g.update(LatLon(21.0310, 105.8029))
        g.update(LatLon(21.0320, 105.8031))
        assertIs<RouteGuide.State.Arrived>(g.update(LatLon(21.0335, 105.8031)))
    }

    @Test fun offRouteNeedsSeveralGoodFixes() {
        val g = RouteGuide(Valhalla.parse(response()))
        g.update(LatLon(21.0300, 105.8010))
        val away = LatLon(21.0310, 105.8010) // ~110 m north of Phố A
        assertIs<RouteGuide.State.OnRoute>(g.update(away))
        assertIs<RouteGuide.State.OnRoute>(g.update(away, accuracyM = 80.0), "a poor fix does not count")
        assertIs<RouteGuide.State.OnRoute>(g.update(away))
        val off = g.update(away)
        assertIs<RouteGuide.State.OffRoute>(off)
        assertEquals(Maneuver.LEFT, off.turn.maneuver, "keeps the last good instruction")
    }

    /** Before the satellites answered: 47 m beside the road at 67 m accuracy (ride of 2026-12-24). */
    @Test fun offByLessThanTheFixIsWrongIsNotOffRoute() {
        val beside = LatLon(21.03042, 105.8010) // ~47 m north of Phố A
        val g = RouteGuide(Valhalla.parse(response()))
        repeat(60) { assertIs<RouteGuide.State.OnRoute>(g.update(beside, accuracyM = 67.0)) }
        val sharper = RouteGuide(Valhalla.parse(response()))
        assertTrue((1..10).map { sharper.update(beside, accuracyM = 40.0) }.last() is RouteGuide.State.OffRoute)
    }

    @Test fun sameRouteIsNotAskedForAgainFromTheSamePlace() {
        val yard = LatLon(21.0305, 105.8010) // ~55 m from the nearest road
        val g = RouteGuide(Valhalla.parse(response()), askedFrom = yard)
        repeat(30) { assertIs<RouteGuide.State.OnRoute>(g.update(yard, accuracyM = 5.0)) }
        val on = LatLon(21.0309, 105.8010)
        assertTrue((1..3).map { g.update(on, accuracyM = 5.0) }.last() is RouteGuide.State.OffRoute, "riding on the wrong way still counts")
    }

    @Test fun nearEndOnlyOnTheLastMetres() {
        val g = RouteGuide(Valhalla.parse(response()))
        g.update(LatLon(21.0300, 105.8010))
        assertTrue(!g.nearEnd)
        g.update(LatLon(21.0310, 105.8029))
        g.update(LatLon(21.0320, 105.8031))
        g.update(LatLon(21.0330, 105.8031))
        assertTrue(g.nearEnd)
    }
}
