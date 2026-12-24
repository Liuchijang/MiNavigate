package com.minavigate.app.nav

import com.minavigate.app.net.Http
import com.minavigate.app.tr
import com.minavigate.nav.Destination
import com.minavigate.nav.Destinations
import com.minavigate.nav.LatLon
import com.minavigate.nav.Route
import com.minavigate.nav.SharedTrips
import com.minavigate.nav.Valhalla
import com.minavigate.nav.Vehicle
import com.minavigate.nav.metresOn
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

private const val PURPOSE = "personal navigation"

/**
 * Routes from the public Valhalla server run by FOSSGIS on OpenStreetMap data (no key; fair use, so one request
 * per route or reroute, never per fix). Blocking; call off the main thread.
 */
object RoutingClient {
    const val URL = "https://valhalla1.openstreetmap.de/route"

    /** [via]: the points of [Destination.via] still to come. */
    fun route(from: LatLon, to: Destination, via: List<LatLon>, vehicle: Vehicle, headingDeg: Double? = null): Route =
        if (to.viaStreet == null || via.isNotEmpty()) Valhalla.parse(post(Valhalla.request(from, to.at, vehicle, headingDeg, via = via)))
        else Valhalla.parseAll(post(Valhalla.request(from, to.at, vehicle, headingDeg, alternates = 2))).let { wantedFirst(it, to).first() }

    /** Up to three routes to choose from, best first; one when it has to pass given points. */
    fun choices(from: LatLon, to: Destination, vehicle: Vehicle): List<Route> =
        wantedFirst(Valhalla.parseAll(post(Valhalla.request(from, to.at, vehicle, alternates = 2, via = to.via))), to)

    /** The route along the street Google Maps named comes first. */
    private fun wantedFirst(routes: List<Route>, to: Destination) = to.viaStreet?.let { s -> routes.sortedByDescending { it.metresOn(s) } } ?: routes

    // Valhalla explains failures (no path, too far) in the body of a 4xx.
    private fun post(body: String): String = Http.post(URL, body, PURPOSE)
}

/** Place search on OpenStreetMap through Photon (komoot), biased towards where the rider is. Blocking. */
object PlaceSearch {
    fun search(query: String, near: LatLon?, limit: Int = 8): List<Destination> {
        val q = URLEncoder.encode(query, "UTF-8")
        val bias = near?.let { "&lat=${it.lat}&lon=${it.lon}" } ?: ""
        val body = Http.get("https://photon.komoot.io/api/?q=$q&limit=$limit$bias", PURPOSE)
        val features = JSONObject(body).getJSONArray("features")
        return (0 until features.length()).mapNotNull { i ->
            val f = features.getJSONObject(i)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val p = f.getJSONObject("properties")
            val name = p.optString("name").ifEmpty { listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotEmpty() }.joinToString(" ") }
            if (name.isEmpty()) return@mapNotNull null
            val where = listOf(p.optString("street"), p.optString("district"), p.optString("city")).filter { it.isNotEmpty() && it != name }.distinct()
            Destination(if (where.isEmpty()) name else "$name · ${where.joinToString(", ")}", LatLon(c.getDouble(1), c.getDouble(0)))
        }
    }
}

/** Turns shared text (a geo: URI, a Maps URL, or Maps' "Share" text with a short link) into a destination. */
object SharedPlaces {
    /** [near] helps to find a place the link only names. The second value is the link's way of travel, if it has one. */
    fun resolve(text: String, near: LatLon?): Pair<Destination, Vehicle?>? {
        val link = Regex("""(?:https?://|google\.navigation:|geo:)\S+""").find(text)?.value
        val full = Destinations.shortLinkIn(text)?.let(::redirectOf) ?: link
        // Directions first: read as a place, their link gives the middle of the map on screen.
        val trip = full?.let(SharedTrips::parse) ?: return place(text)?.let { it to null }
        val at = trip.to ?: trip.name?.let { PlaceSearch.search(it, near, limit = 1).firstOrNull()?.at } ?: return null
        val name = trip.name ?: tr("Shared route", "Tuyến được chia sẻ")
        val note = if (trip.via.isEmpty()) "" else " · " + tr("through ${trip.via.size} points from Google Maps", "qua ${trip.via.size} điểm của Google Maps")
        return Destination(name + note, at, trip.via, SharedTrips.viaStreet(text)) to trip.vehicle
    }

    private fun place(text: String): Destination? {
        Destinations.parse(text)?.let { return Destination(Destinations.nameIn(text) ?: tr("Shared place", "Địa điểm được chia sẻ"), it) }
        val short = Destinations.shortLinkIn(text) ?: return null
        // Expand without following: the Location header already carries the full Maps URL with coordinates.
        val full = redirectOf(short) ?: return null
        val at = Destinations.parse(full) ?: return null
        return Destination(Destinations.nameIn(text) ?: Destinations.nameIn(full) ?: tr("Shared place", "Địa điểm được chia sẻ"), at)
    }

    private fun redirectOf(url: String): String? {
        var u = url
        repeat(4) {
            val next = Http.redirect(u, PURPOSE) ?: return u
            if (SharedTrips.parse(next) != null || Destinations.parse(next) != null) return next
            u = next
        }
        return u
    }
}
