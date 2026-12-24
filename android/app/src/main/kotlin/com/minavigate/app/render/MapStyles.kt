package com.minavigate.app.render

import com.minavigate.app.net.Http
import com.minavigate.protocol.MapMode
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * The map looks, all recoloured from OpenFreeMap's "liberty" style. On the phone both modes follow Google Maps' colours:
 * pale land with blue-grey roads, or navy land (user, 2026-12-22). The band's light map is the same; its dark one
 * is black with only grey roads, white street names and all water, as in G Navigation (user, 2026-12-24). [forBand] also drops what only
 * adds noise at that size. The liberty JSON is cached on disk so the map still styles offline.
 */
class MapStyles(private val cacheDir: File, private val log: (String) -> Unit) {
    private val lock = Any()
    private var liberty: String? = null

    /** The band's route line goes between the map and its street names, so those are drawn apart, on nothing. */
    enum class Text { WITH, WITHOUT, ONLY }

    private data class Look(val mode: MapMode, val forBand: Boolean, val text: Text, val detailed: Boolean)
    /** Asked for twice per sheet of band tiles; working one out means parsing and rewriting all of liberty. */
    private val made = ConcurrentHashMap<Look, String>()

    /** Blocking (network on first use). */
    fun json(mode: MapMode, forBand: Boolean, text: Text = Text.WITH, detailed: Boolean = true): String {
        val look = Look(mode, forBand, text, detailed)
        return made[look] ?: make(look).also { made[look] = it }
    }

    private fun make(look: Look): String {
        val (mode, forBand, text, detailed) = look
        val base = JSONObject(libertyJson())
        val layers = base.getJSONArray("layers")
        val out = JSONArray()
        for (i in 0 until layers.length()) {
            val l = layers.getJSONObject(i)
            if (dropped(l, forBand)) continue
            if ((!detailed || forBand && mode == MapMode.DARK) && isDetail(l.getString("id"))) continue
            val isText = l.optJSONObject("layout")?.has("text-field") == true
            if (text == Text.WITHOUT && isText || text == Text.ONLY && !isText) continue
            // Pavements beside a big road land on top of it when zoomed out.
            if (l.getString("id").contains("path")) l.put("minzoom", 15.5)
            useLocalNames(l)
            when {
                forBand && mode == MapMode.DARK -> { if (!shownDark(l)) continue; darken(l) }
                else -> recolour(l, if (mode == MapMode.DARK) GOOGLE_DARK else GOOGLE_LIGHT)
            }
            // Liberty swaps flat buildings for 3D ones at zoom 14; ours stay underneath, for the 2D view and the band.
            if (l.getString("id") == "building") l.remove("maxzoom")
            if (forBand) simplify(l)
            out.put(l)
        }
        base.put("layers", out)
        return base.toString()
    }

    /** What doubles the size of a band tile (measured 2026-12-23). */
    private fun isDetail(id: String) = id == "building" || id.startsWith("poi") || id.contains("path") || id.contains("pedestrian")

    /** Small things that would be dirt or cost bytes on a 192 px screen: dashes of footpaths, pictures of places. */
    private fun simplify(l: JSONObject) {
        val id = l.getString("id")
        if (id.contains("path") || id.contains("pedestrian")) l.optJSONObject("paint")?.remove("line-dasharray")
        if (id.startsWith("poi")) l.optJSONObject("layout")?.run { remove("icon-image"); put("text-size", 10); put("text-anchor", "center"); remove("text-offset") }
    }

    private fun libertyJson(): String {
        synchronized(lock) { liberty }?.let { return it }
        val file = File(cacheDir, "styles/liberty.json")
        val text = try {
            Http.get(LIBERTY_URL, "map style").also { file.parentFile?.mkdirs(); file.writeText(it) }
        } catch (e: IOException) {
            log("Map style download failed (${e.message}); using the cached copy")
            file.takeIf { it.isFile }?.readText() ?: throw e
        }
        synchronized(lock) { liberty = text }
        return text
    }

    private fun dropped(l: JSONObject, forBand: Boolean): Boolean {
        val id = l.getString("id")
        val type = l.getString("type")
        if (type == "raster" || (forBand && type == "fill-extrusion")) return true
        // Only the most important places, as on Google's map. Rail ticks run along the big roads and read as damage
        // to the route line.
        if (id.startsWith("poi") && (id !in PHONE_POIS)) return true
        // District borders are dashes along the middle of big roads.
        if (id.contains("shield") || id.contains("rail") || id == "boundary_3") return true
        if (forBand && (id.contains("aerodrome") || id.contains("airport"))) return true
        // City and district names land on the route.
        if (forBand && (id.startsWith("label_") || id.startsWith("place"))) return true
        if (forBand && id == "highway-name-path") return true
        if (forBand && l.optJSONObject("paint")?.has("fill-pattern") == true) return true
        return false
    }

    /** Liberty prefers English ("Hai Ba Trung Street"); street signs and the spoken turns are Vietnamese. */
    private fun useLocalNames(l: JSONObject) {
        val layout = l.optJSONObject("layout") ?: return
        if (layout.optString("text-field").contains("name")) layout.put("text-field", JSONArray(listOf("get", "name")))
    }

    private class Palette(
        val land: String, val town: String, val green: String, val water: String, val special: String, val building: String,
        val motorway: String, val major: String, val mid: String, val minor: String, val path: String, val boundary: String,
        val label: String, val place: String, val waterLabel: String, val halo: String,
    )

    private fun recolour(l: JSONObject, p: Palette) {
        val id = l.getString("id")
        val paint = l.optJSONObject("paint") ?: JSONObject().also { l.put("paint", it) }
        when (l.getString("type")) {
            "background" -> paint.put("background-color", p.land)
            "fill-extrusion" -> { paint.put("fill-extrusion-color", p.building); paint.put("fill-extrusion-opacity", 0.55) }
            "fill" -> {
                paint.remove("fill-pattern")
                paint.remove("fill-outline-color")
                paint.put("fill-opacity", 1)
                paint.put("fill-color", when {
                    id == "water" -> p.water
                    id == "building" -> p.building
                    id == "landuse_residential" -> p.town
                    id == "road_area_pattern" -> p.path
                    id.contains("hospital") || id.contains("school") || id.contains("sand") || id.startsWith("aeroway") -> p.special
                    else -> p.green
                })
            }
            "line" -> paint.put("line-color", when {
                id.contains("casing") -> p.land
                id.startsWith("waterway") -> p.water
                id.contains("path") || id.contains("pedestrian") -> p.path
                id.contains("motorway") -> p.motorway
                id.contains("trunk_primary") -> p.major
                id.contains("secondary_tertiary") || id.endsWith("_link") -> p.mid
                id.startsWith("boundary") -> p.boundary
                id.startsWith("park") -> p.green
                id.startsWith("aeroway") -> p.special
                else -> p.minor
            })
            "symbol" -> if (l.optJSONObject("layout")?.has("text-field") == true && !id.startsWith("poi")) {
                paint.put("text-color", when {
                    id.startsWith("water") -> p.waterLabel
                    id.startsWith("label") -> p.place
                    else -> p.label
                })
                paint.put("text-halo-color", p.halo)
                paint.put("text-halo-width", 1.5)
                paint.remove("text-halo-blur")
            } else if (id.startsWith("poi")) {
                paint.put("text-color", p.label)
                paint.put("text-halo-color", p.halo)
            }
        }
    }

    /** Of the ground only water, and not what runs under the streets. */
    private fun shownDark(l: JSONObject): Boolean = if (l.getString("type") == "fill") l.getString("id") == "water" else l.getString("id") != "waterway_tunnel"

    private fun darken(l: JSONObject) {
        val id = l.getString("id")
        val paint = l.optJSONObject("paint") ?: JSONObject().also { l.put("paint", it) }
        when (l.getString("type")) {
            "background" -> paint.put("background-color", BLACK)
            "fill" -> {
                paint.remove("fill-pattern")
                paint.remove("fill-outline-color")
                paint.put("fill-color", WATER)
                paint.put("fill-opacity", 1)
            }
            "line" -> paint.put("line-color", when {
                id.contains("casing") -> BLACK
                id.startsWith("waterway") -> WATER
                id.contains("motorway") || id.contains("trunk_primary") -> ROAD_MAJOR
                id.contains("secondary_tertiary") -> ROAD_MID
                id.startsWith("boundary") -> BOUNDARY
                id.startsWith("park") -> BLACK
                id.startsWith("aeroway") -> ROAD_MINOR
                else -> ROAD_MINOR
            })
            "symbol" -> {
                if (l.optJSONObject("layout")?.has("text-field") == true) {
                    paint.put("text-color", if (id.startsWith("water")) LABEL_WATER else LABEL)
                    paint.put("text-halo-color", BLACK)
                    paint.put("text-halo-width", 2)
                    if (id.contains("highway-name")) l.getJSONObject("layout").put("text-font", JSONArray(listOf("Noto Sans Bold")))
                    paint.remove("text-halo-blur")
                }
            }
        }
    }

    companion object {
        const val LIBERTY_URL = "https://tiles.openfreemap.org/styles/liberty"
        const val ATTRIBUTION = "© OpenStreetMap contributors · OpenMapTiles · OpenFreeMap"
        private val PHONE_POIS = setOf("poi_r1", "poi_transit")
        private val GOOGLE_LIGHT = Palette(
            land = "#F5F5F5", town = "#EFF0F2", green = "#C9EBD3", water = "#90DAEE", special = "#F3EBE6", building = "#E1E5EA",
            motorway = "#8FA5C0", major = "#AEBFD2", mid = "#BFCCDA", minor = "#D0D9E3", path = "#E8ECF0", boundary = "#B5BDC7",
            label = "#4F5B69", place = "#2F3A46", waterLabel = "#2B7C92", halo = "#FFFFFF",
        )
        private val GOOGLE_DARK = Palette(
            land = "#1B2531", town = "#1E2936", green = "#1B3B38", water = "#0C1722", special = "#26303D", building = "#2B3746",
            motorway = "#6A7F98", major = "#55687E", mid = "#475A6F", minor = "#3A4959", path = "#263240", boundary = "#4A5968",
            label = "#C3CEDA", place = "#E4EAF0", waterLabel = "#6FA3B8", halo = "#1B2531",
        )
        private const val BLACK = "#000000"
        private const val WATER = "#1B4F78"
        private const val ROAD_MAJOR = "#5C626B"
        private const val ROAD_MID = "#484D55"
        private const val ROAD_MINOR = "#30343A"
        private const val BOUNDARY = "#30343A"
        private const val LABEL = "#FFFFFF"
        private const val LABEL_WATER = "#7FB2D6"
    }
}
