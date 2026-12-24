package com.minavigate.nav

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedTripsTest {
    private val base = "https://www.google.com/maps/dir"

    @Test fun placesDraggedPointsAndVehicleFromThePathForm() {
        val t = SharedTrips.parse("$base/21.03,105.85/H%E1%BB%93+T%C3%A2y/S%C3%A2n+bay/@21.1,105.8,12z/data=!3m1!4b1!4m20!4m19!1m5!3m4!1m2!1d105.84!2d21.04!3s0x1:0x2!1m5!1m1!1s0x3:0x4!2m2!1d105.82!2d21.06!1m5!1m1!1s0x5:0x6!2m2!1d105.80!2d21.21!3e9?entry=tts")!!
        assertEquals(LatLon(21.21, 105.80), t.to, "the last stop, not the middle of the map")
        assertEquals("Sân bay", t.name)
        assertEquals(listOf(LatLon(21.04, 105.84), LatLon(21.06, 105.82)), t.via)
        assertEquals(Vehicle.MOTORCYCLE, t.vehicle)
    }

    @Test fun plainCoordinatesNeedNoData() {
        assertEquals(LatLon(21.2, 105.8), SharedTrips.parse("$base/21.0,105.8/21.1,105.9/21.2,105.8")!!.to)
        assertEquals(listOf(LatLon(21.1, 105.9)), SharedTrips.parse("$base//21.1,105.9/21.2,105.8/@21,105,12z")!!.via)
        assertNull(SharedTrips.parse("$base//Ch%E1%BB%A3+X/@21,105,12z")!!.to, "a name alone has to be searched for")
    }

    @Test fun classicFormWithTokens() {
        fun token(lat: Int, lon: Int) = byteArrayOf(0x15) + le(lat) + byteArrayOf(0x1d) + le(lon) + byteArrayOf(0x29, 1, 2, 3)
        val g = listOf(token(21_030_000, 105_850_000), token(21_040_000, 105_840_000), token(-6_200_000, 106_800_000)).joinToString("%3B") { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        val t = SharedTrips.parse("https://www.google.com/maps?geocode=$g&saddr=A&daddr=B+to:C+D&dirflg=w")!!
        assertEquals(LatLon(-6.2, 106.8), t.to)
        assertEquals("C D", t.name)
        assertEquals(listOf(LatLon(21.04, 105.84)), t.via)
        assertEquals(Vehicle.FOOT, t.vehicle)
    }

    private fun le(v: Int) = ByteArray(4) { (v shr (8 * it)).toByte() }

    @Test fun documentedForm() {
        val t = SharedTrips.parse("$base/?api=1&destination=10.77,106.7&waypoints=10.75,106.6%7C10.76,106.65&travelmode=two-wheeler")!!
        assertEquals(LatLon(10.77, 106.7), t.to)
        assertEquals(2, t.via.size)
        assertEquals(Vehicle.MOTORCYCLE, t.vehicle)
    }

    @Test fun placesAreNotDirections() {
        assertNull(SharedTrips.parse("https://www.google.com/maps/place/X/@21.0,105.8,17z/data=!3d21.0!4d105.8"))
        assertNull(SharedTrips.parse("geo:21.0,105.8"))
    }

    @Test fun streetNamedInTheText() {
        assertEquals("Đường Láng", SharedTrips.viaStreet("Chỉ đường đến X\n15 phút (5 km) qua Đường Láng\nhttps://maps.app.goo.gl/a"))
        assertEquals("Đường Láng", SharedTrips.viaStreet("via Đường Láng"))
        assertNull(SharedTrips.viaStreet("Bún chả Hương Liên\nhttps://maps.app.goo.gl/a"))
    }

    @Test fun viaPointsReachTheRouterWithoutAlternates() {
        val body = Valhalla.request(LatLon(21.0, 105.8), LatLon(21.2, 105.8), Vehicle.CAR, alternates = 2, via = listOf(LatLon(21.1, 105.9)))
        assertTrue(""""lat":21.1,"lon":105.9,"type":"via"""" in body, body)
        assertTrue("alternates" !in body)
    }
}
