package com.minavigate.nav

import com.minavigate.protocol.Maneuver
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** How the rider travels; G Navigation defaults to motorcycle, the common vehicle in Vietnam. */
enum class Vehicle(val costing: String) {
    MOTORCYCLE("motorcycle"), CAR("auto"), BICYCLE("bicycle"), FOOT("pedestrian")
}

/**
 * Valhalla /route request and response (the routing engine G Navigation also uses). Turns come from Valhalla's
 * maneuvers, not from geometry, so lane-level wiggles never become turns and roundabouts carry their exit.
 */
object Valhalla {
    private val json = Json { ignoreUnknownKeys = true }

    fun request(from: LatLon, to: LatLon, vehicle: Vehicle, headingDeg: Double? = null, alternates: Int = 0, via: List<LatLon> = emptyList(), language: String = "vi-VN"): String =
        buildJsonObject {
            put("locations", buildJsonArray {
                add(buildJsonObject {
                    put("lat", from.lat); put("lon", from.lon)
                    // Start in the direction already travelled, so a reroute does not begin with a U-turn.
                    if (headingDeg != null) { put("heading", headingDeg.toInt()); put("heading_tolerance", 60) }
                })
                // "via" keeps the route in one leg: these are points to pass, not places to stop at.
                for (p in via) add(buildJsonObject { put("lat", p.lat); put("lon", p.lon); put("type", "via") })
                add(buildJsonObject { put("lat", to.lat); put("lon", to.lon) })
            })
            put("costing", vehicle.costing)
            // Valhalla has no alternates for a route with points in between.
            if (alternates > 0 && via.isEmpty()) put("alternates", alternates)
            // Motorbikes may not use Vietnamese expressways; G Navigation also avoids them by default.
            if (vehicle == Vehicle.MOTORCYCLE) putJsonObject("costing_options") { putJsonObject("motorcycle") { put("use_highways", 0.0) } }
            putJsonObject("directions_options") { put("units", "kilometers"); put("language", language) }
        }.toString()

    fun parse(body: String): Route = parseAll(body).first()

    /** The best route first, then any alternates Valhalla found. */
    fun parseAll(body: String): List<Route> {
        val root = json.parseToJsonElement(body).jsonObject
        root["error"]?.let { error("Routing failed: ${it.jsonPrimitive.contentOrNull}") }
        val others = root["alternates"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject["trip"]?.jsonObject }
        return (listOf(root.getValue("trip").jsonObject) + others).map(::parseTrip)
    }

    private fun parseTrip(trip: JsonObject): Route {
        val leg = trip.getValue("legs").jsonArray.first().jsonObject
        val points = decodePolyline6(leg.getValue("shape").jsonPrimitive.content)
        val maneuvers = leg.getValue("maneuvers").jsonArray.map { it.jsonObject }

        val streets = MutableList(points.size - 1) { "" }
        val turns = ArrayList<PlannedTurn>()
        maneuvers.forEachIndexed { i, m ->
            val begin = m.getValue("begin_shape_index").jsonPrimitive.int.coerceIn(0, points.size - 1)
            val end = (m["end_shape_index"]?.jsonPrimitive?.intOrNull ?: begin).coerceIn(begin, points.size - 1)
            val name = streetOf(m)
            for (s in begin until end) streets[s] = name
            val type = m.getValue("type").jsonPrimitive.int
            if (type == TYPE_ROUNDABOUT_EXIT) return@forEachIndexed
            val maneuver = maneuverOf(type) ?: return@forEachIndexed
            // A roundabout is announced with the street it leads to, which Valhalla names on the exit maneuver.
            val street = if (maneuver == Maneuver.ROUNDABOUT) maneuvers.getOrNull(i + 1)?.let(::streetOf) ?: name else name
            turns += PlannedTurn(begin, maneuver, street, m["roundabout_exit_count"]?.jsonPrimitive?.intOrNull)
        }
        val time = trip["summary"]?.jsonObject?.get("time")?.jsonPrimitive?.double
        return Route(points, streets, turns, time)
    }

    private fun streetOf(m: JsonObject): String =
        m["street_names"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
            ?: m["begin_street_names"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
            ?: ""

    private const val TYPE_ROUNDABOUT_EXIT = 27

    /** Valhalla maneuver type -> band turn code; null for types that are not a turn to announce. */
    fun maneuverOf(type: Int): Maneuver? = when (type) {
        1, 2, 3 -> Maneuver.DEPART
        4, 5, 6 -> Maneuver.ARRIVE
        9, 18, 20, 23, 37 -> Maneuver.SLIGHT_RIGHT
        10 -> Maneuver.RIGHT
        11 -> Maneuver.SHARP_RIGHT
        12 -> Maneuver.U_TURN_RIGHT
        13 -> Maneuver.U_TURN
        14 -> Maneuver.SHARP_LEFT
        15 -> Maneuver.LEFT
        16, 19, 21, 24, 38 -> Maneuver.SLIGHT_LEFT
        26 -> Maneuver.ROUNDABOUT
        else -> null // becomes/continue/stay straight/merge/ferry: keep going, nothing to announce
    }

    /** Google/Valhalla encoded polyline with 6 decimal places. */
    fun decodePolyline6(s: String): List<LatLon> {
        val out = ArrayList<LatLon>()
        var i = 0
        var lat = 0L
        var lon = 0L
        fun next(): Long {
            var shift = 0
            var result = 0L
            while (true) {
                val b = s[i++].code - 63
                result = result or ((b and 0x1F).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        }
        while (i < s.length) {
            lat += next()
            lon += next()
            out += LatLon(lat / 1e6, lon / 1e6)
        }
        return out
    }
}
