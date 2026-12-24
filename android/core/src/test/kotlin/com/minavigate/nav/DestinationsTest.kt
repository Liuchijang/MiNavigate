package com.minavigate.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DestinationsTest {
    @Test fun geoUri() {
        assertEquals(LatLon(21.0285, 105.8542), Destinations.parse("geo:21.0285,105.8542?z=16"))
        assertEquals("Hồ Gươm", Destinations.nameIn("geo:0,0?q=21.0285,105.8542(Hồ Gươm)"))
        assertEquals(LatLon(21.0285, 105.8542), Destinations.parse("geo:0,0?q=21.0285,105.8542(Hồ Gươm)"))
    }

    @Test fun mapsPlaceUrlPrefersThePinOverTheViewport() {
        val url = "https://www.google.com/maps/place/H%E1%BB%93+G%C6%B0%C6%A1m/@21.0287,105.8500,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d21.0288!4d105.8524"
        assertEquals(LatLon(21.0288, 105.8524), Destinations.parse(url))
        assertEquals("Hồ Gươm", Destinations.nameIn(url))
    }

    @Test fun navigationAndQueryForms() {
        assertEquals(LatLon(21.0, 105.5), Destinations.parse("google.navigation:q=21.0,105.5&mode=l"))
        assertEquals(LatLon(10.77, 106.7), Destinations.parse("https://maps.google.com/?daddr=10.77,106.7"))
        assertEquals(LatLon(10.77, 106.7), Destinations.parse("https://www.google.com/maps/dir/?api=1&destination=10.77,106.7"))
    }

    @Test fun shareTextWithShortLink() {
        val text = "Bún chả Hương Liên\nhttps://maps.app.goo.gl/AbCdEf123"
        assertNull(Destinations.parse(text))
        assertEquals("https://maps.app.goo.gl/AbCdEf123", Destinations.shortLinkIn(text))
        assertEquals("Bún chả Hương Liên", Destinations.nameIn(text))
    }

    @Test fun rejectsNonsense() {
        assertNull(Destinations.parse("geo:0,0"))
        assertNull(Destinations.parse("see you @ 7,30"))
    }
}
