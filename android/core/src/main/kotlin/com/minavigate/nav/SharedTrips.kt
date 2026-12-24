package com.minavigate.nav

import java.net.URLDecoder
import java.util.Base64

/**
 * What a shared Google Maps *directions* link says about the trip. Google puts the stops, the points a route was dragged
 * through and the way of travel into the link, never the line itself, so [via] is all that can be followed of its route.
 * [to] is null when the link only names the place ([name]); it then has to be searched for.
 */
data class SharedTrip(val to: LatLon?, val name: String?, val via: List<LatLon> = emptyList(), val vehicle: Vehicle? = null)

/** Reads the three forms of a directions link: `/maps/dir/A/B/data=...`, `?saddr=&daddr=&geocode=` and `?api=1&destination=`. */
object SharedTrips {
    private val coords = Regex("""^\s*(-?\d{1,3}(?:\.\d+)?),\s*\+?(-?\d{1,3}(?:\.\d+)?)\s*$""")

    /** Null when [url] is not a directions link. */
    fun parse(url: String): SharedTrip? {
        val path = url.substringBefore('?').substringBefore('#')
        val query = queryOf(url)
        return when {
            query["destination"] != null -> fromApi(query)
            query["daddr"] != null -> fromClassic(query)
            "/maps/dir/" in path -> fromPath(path.substringAfter("/maps/dir/"))
            else -> null
        }
    }

    /** The street in "via X" / "qua X" of the shared text: the only hint at which of Google's routes was on screen. */
    fun viaStreet(text: String): String? =
        text.lineSequence().firstNotNullOfOrNull { Regex("""(?i)(?:^|[\s(,])(?:via|qua)\s+([^()\n]+?)\s*(?:$|\(|https?://)""").find(it.trim())?.groupValues?.get(1) }
            ?.trim(' ', '.', ',')?.takeIf { it.length in 2..80 }

    private fun fromApi(q: Map<String, String>): SharedTrip {
        val to = q.getValue("destination")
        return SharedTrip(coordsOf(to), nameOf(to), q["waypoints"]?.split('|').orEmpty().mapNotNull(::coordsOf), when (q["travelmode"]) {
            "driving" -> Vehicle.CAR
            "two-wheeler" -> Vehicle.MOTORCYCLE
            "bicycling" -> Vehicle.BICYCLE
            "walking" -> Vehicle.FOOT
            else -> null
        })
    }

    private fun fromClassic(q: Map<String, String>): SharedTrip {
        val stops = q.getValue("daddr").split(Regex("""\s+to:\s*"""))
        // One token per place, the start first; it holds the coordinates of places given by name.
        val tokens = q["geocode"]?.split(';').orEmpty().let { if (it.size == stops.size + 1) it.drop(1) else if (it.size == stops.size) it else emptyList() }
        val at = stops.mapIndexed { i, s -> coordsOf(s) ?: tokens.getOrNull(i)?.let(::geocodeToken) }
        val flags = q["dirflg"].orEmpty()
        return SharedTrip(at.last(), nameOf(stops.last()), at.dropLast(1).filterNotNull(), when {
            'w' in flags -> Vehicle.FOOT
            'b' in flags -> Vehicle.BICYCLE
            'l' in flags -> Vehicle.MOTORCYCLE // as in google.navigation's mode=l
            'd' in flags -> Vehicle.CAR
            else -> null
        })
    }

    private fun fromPath(rest: String): SharedTrip? {
        val parts = rest.split('/')
        val places = parts.takeWhile { !it.startsWith("@") && !it.startsWith("data=") && !it.startsWith("am=") }.dropLastWhile { it.isEmpty() }.map(::decode)
        if (places.size < 2) return null
        val directions = parts.firstOrNull { it.startsWith("data=") }?.let { DataNode.parse(decode(it.removePrefix("data="))) }?.child(4, 4)
        val stops = directions?.all(1).orEmpty()
        val via = ArrayList<LatLon>()
        var to: LatLon? = null
        places.forEachIndexed { i, place ->
            val stop = stops.getOrNull(i)
            val at = coordsOf(place) ?: stop?.child(2)?.point()
            if (i == places.lastIndex) to = at else if (i > 0 && at != null) via += at
            // Points the route was dragged through hang on the stop they come after.
            stop?.all(3).orEmpty().forEach { n -> n.child(1)?.point()?.let(via::add) }
        }
        return SharedTrip(to, nameOf(places.last()), via, when (directions?.value(3)) {
            "0" -> Vehicle.CAR
            "1" -> Vehicle.BICYCLE
            "2" -> Vehicle.FOOT
            "9" -> Vehicle.MOTORCYCLE
            else -> null
        })
    }

    /** Fixed 32-bit fields 2 and 3 of a small protobuf: latitude and longitude in millionths of a degree. */
    private fun geocodeToken(token: String): LatLon? {
        val b = runCatching { Base64.getUrlDecoder().decode(token.trim().trimEnd('=')) }.getOrNull() ?: return null
        if (b.size < 10 || b[0].toInt() != 0x15 || b[5].toInt() != 0x1d) return null
        fun int(at: Int) = (0..3).sumOf { (b[at + it].toInt() and 0xff) shl (8 * it) }
        return valid(int(1) / 1e6, int(6) / 1e6)
    }

    private fun queryOf(url: String): Map<String, String> =
        url.substringAfter('?', "").substringBefore('#').split('&').filter { '=' in it }.associate { it.substringBefore('=') to decode(it.substringAfter('=')) }

    private fun decode(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    private fun coordsOf(s: String): LatLon? = coords.find(s)?.let { valid(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
    private fun nameOf(s: String): String? = s.trim().takeIf { it.isNotEmpty() && coordsOf(it) == null }
    private fun valid(lat: Double, lon: Double) = LatLon(lat, lon).takeIf { lat in -90.0..90.0 && lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0) }

    /** Google's `!<field><type><value>` text; type m is a message made of the next <value> elements, nested ones included. */
    private class DataNode(val field: Int, val value: String, val children: List<DataNode>) {
        fun all(f: Int) = children.filter { it.field == f }
        fun value(f: Int) = all(f).firstOrNull()?.value
        fun child(vararg path: Int): DataNode? = path.fold(this as DataNode?) { n, f -> n?.all(f)?.firstOrNull() }
        /** Longitude comes first. */
        fun point(): LatLon? = value(2)?.toDoubleOrNull()?.let { lat -> value(1)?.toDoubleOrNull()?.let { lon -> valid(lat, lon) } }

        companion object {
            private val element = Regex("""^(\d+)([a-z])(.*)$""")

            fun parse(data: String): DataNode {
                val items = data.split('!').mapNotNull { element.find(it)?.destructured }
                var i = 0
                fun read(end: Int): List<DataNode> {
                    val out = ArrayList<DataNode>()
                    while (i < end) {
                        val (field, type, value) = items[i++]
                        out += DataNode(field.toIntOrNull() ?: 0, value, if (type == "m") read(minOf(end, i + (value.toIntOrNull() ?: 0))) else emptyList())
                    }
                    return out
                }
                return DataNode(0, "", read(items.size))
            }
        }
    }
}

/** Of [stops], those still to come for a rider at [from], [alongM] into this route: not driven past, and not a detour back. */
fun Route.stopsAhead(stops: List<LatLon>, from: LatLon, alongM: Double): List<LatLon> = stops.filter { s ->
    val nearest = points.indices.minBy { Geo.distanceM(points[it], s) }
    cumulativeM[nearest] > alongM && Geo.distanceM(from, points.last()) > Geo.distanceM(s, points.last())
}

/** Metres of this route on streets called [name], however accented or abbreviated in front. */
fun Route.metresOn(name: String): Double {
    val want = MapsGuidance.fold(name).trim()
    return streets.indices.sumOf { i ->
        val s = MapsGuidance.fold(streets[i]).trim()
        if (s.length > 2 && (s in want || want in s)) cumulativeM[i + 1] - cumulativeM[i] else 0.0
    }
}
