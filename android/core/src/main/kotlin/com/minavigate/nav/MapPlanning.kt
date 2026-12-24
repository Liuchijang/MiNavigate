package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import com.minavigate.protocol.Way
import com.minavigate.protocol.Protocol
import com.minavigate.protocol.TileKey
import com.minavigate.protocol.WebMercator
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The band's screen. The map fills all of it; the turn panel covers it, half transparent, below [clearHeight]. The
 * rider sits just above the panel so most of the map shows the road ahead. index.ux uses the same numbers.
 */
data class BandScreen(val width: Int = 192, val mapHeight: Int = 490, val clearHeight: Int = 354, val anchorX: Int = 96, val anchorY: Int = 303) {
    /** Only the part above the panel: what must be there before the map may turn. */
    val clear: BandScreen get() = copy(mapHeight = clearHeight)

    /** What a rider needs while the band is out of reach: some 70 m ahead, at zoom 18.3, down to the panel. */
    val near: BandScreen get() = copy(mapHeight = NEAR_PX + clearHeight - anchorY, anchorY = NEAR_PX)

    companion object {
        val BAND_9 = BandScreen()
        private const val NEAR_PX = 160
    }
}

/** A position on a route. Carries the route so a reroute can never mix one route's metres with another's shape. */
data class RouteSpot(val route: Route, val alongM: Double)

object TilePlanner {
    /** Tiles the band app keeps (MAX_TILES in index.ux). Files on flash; only visible ones are decoded into RAM. */
    const val BAND_CACHE = 32

    /**
     * Most tiles prepared at once. Filling the whole cache dropped tiles that were wanted again a moment later: at
     * 20 m/s a third of all tiles went out twice (simulated 2026-12-22).
     */
    private const val MAX_AHEAD = 24
    private const val LOOKAHEAD_S = 40

    /** Tiles the drive reaches within this time go out at once; the others one per [CALM_GAP_MS], as the band's map stutters while it takes tiles in. */
    const val SOON_S = 8
    const val CALM_GAP_MS = 1_000L
    private const val STEP_S = 2

    /** Prefetch as if at least this fast, so standing at a light still prepares the turn behind it. */
    private const val MIN_SPEED_MPS = 6.0

    /** Tiles covering the screen with the rider at grid pixel ([u], [v]) and the map turned by [leanDeg], nearest to the rider first. */
    fun screen(space: MapSpace, u: Double, v: Double, screen: BandScreen = BandScreen.BAND_9, leanDeg: Double = 0.0): List<TileKey> {
        if (leanDeg != 0.0) return leaning(space, u, v, screen, leanDeg)
        val t = Protocol.TILE_SIZE_PX
        fun tile(p: Double) = floor(p / t).toInt()
        val left = u - screen.anchorX
        val top = v - screen.anchorY
        val keys = ArrayList<TileKey>()
        for (tv in tile(top)..tile(top + screen.mapHeight - 1)) {
            for (tu in tile(left)..tile(left + screen.width - 1)) keys += TileKey(space, tu, tv)
        }
        return keys.sortedBy { hypot((it.tu + 0.5) * t - u, (it.tv + 0.5) * t - v) }
    }

    private fun leaning(space: MapSpace, u: Double, v: Double, screen: BandScreen, leanDeg: Double): List<TileKey> {
        val t = Protocol.TILE_SIZE_PX
        val c = cos(Math.toRadians(leanDeg))
        val s = sin(Math.toRadians(leanDeg))
        // The middle of the screen on the grid, and half its size there.
        val mx = screen.width / 2.0 - screen.anchorX
        val my = screen.mapHeight / 2.0 - screen.anchorY
        val gu = u + mx * c + my * s
        val gv = v - mx * s + my * c
        val hu = (screen.width * abs(c) + screen.mapHeight * abs(s)) / 2
        val hv = (screen.width * abs(s) + screen.mapHeight * abs(c)) / 2
        val half = t / 2.0 * (abs(c) + abs(s))
        val keys = ArrayList<TileKey>()
        for (tv in floor((gv - hv) / t).toInt()..floor((gv + hv) / t).toInt()) for (tu in floor((gu - hu) / t).toInt()..floor((gu + hu) / t).toInt()) {
            // The tile's middle on the screen, from the screen's middle.
            val x = (tu + 0.5) * t - gu
            val y = (tv + 0.5) * t - gv
            if (abs(x * c - y * s) < screen.width / 2.0 + half && abs(x * s + y * c) < screen.mapHeight / 2.0 + half) keys += TileKey(space, tu, tv)
        }
        return keys.sortedBy { hypot((it.tu + 0.5) * t - u, (it.tv + 0.5) * t - v) }
    }

    /**
     * What the band should hold, most urgent first: the drive ahead is played forward and every screen it will
     * show is collected, including the turned one after each corner.
     */
    fun ahead(plan: HeadingPlan, spot: RouteSpot, speedMps: Float, zoom10: Int, version: Int, screen: BandScreen = BandScreen.BAND_9, lookaheadS: Int = LOOKAHEAD_S): List<TileKey> {
        val out = LinkedHashSet<TileKey>()
        val step = maxOf(speedMps.toDouble(), MIN_SPEED_MPS) * STEP_S
        for (i in 0..lookaheadS / STEP_S) {
            val along = spot.alongM + i * step
            if (i > 0 && along > spot.route.lengthM) break
            val p = spot.route.pointAt(along)
            val h = plan.headingAt(along)
            // Turned, the map shows little new under the panel.
            val lean = plan.leanDeg(h, along)
            if (!addScreen(out, MapSpace(h, version), p, zoom10, if (lean == 0.0) screen else screen.clear, lean)) break
        }
        return out.toList()
    }

    /** The same without a route: straight on along [space]'s heading while moving. */
    fun straight(space: MapSpace, at: LatLon, speedMps: Float, zoom10: Int, screen: BandScreen = BandScreen.BAND_9): List<TileKey> {
        val out = LinkedHashSet<TileKey>()
        val (u, v) = grid(space, at, zoom10)
        out += screen(space, u, v, screen)
        if (speedMps < 1f) return out.toList()
        val pxPerS = speedMps / WebMercator.metersPerPixel(at.lat, zoom10)
        // Without a route the rider may turn any time, so do not fill the cache with one direction.
        for (s in STEP_S..LOOKAHEAD_S / 2 step STEP_S) {
            val next = screen(space, u, v - pxPerS * s, screen)
            if ((out + next).size > BAND_CACHE / 2) break
            out += next
        }
        return out.toList()
    }

    /**
     * How long the band may move the map on by itself at [mps]: until the road turns, ends or bends [GLIDE_OFF_M] away from
     * the straight line it glides along. Covers the seconds in which HyperOS holds the band's channel.
     */
    fun glideMs(plan: HeadingPlan, spot: RouteSpot, mps: Double): Int {
        val a = spot.route.pointAt(spot.alongM)
        val b = spot.route.pointAt(spot.alongM + mps / 2) // the same half second the speed on the grid is taken from
        var ms = 0
        while (ms < GLIDE_MAX_MS) {
            val s = (ms + 500) / 1000.0
            val along = spot.alongM + mps * s
            if (along > spot.route.lengthM || plan.headingAt(along) != plan.headingAt(spot.alongM)) break
            if (Geo.distanceM(Geo.interpolate(a, b, s * 2), spot.route.pointAt(along)) > GLIDE_OFF_M) break
            ms += 500
        }
        return maxOf(ms, GLIDE_MIN_MS)
    }

    /** Speed on [space]'s grid at [alongM]; half a second of road, as a whole one would cut corners. */
    fun gridSpeed(route: Route, space: MapSpace, alongM: Double, mps: Double, zoom10: Int): Pair<Double, Double> {
        val (u, v) = grid(space, route.pointAt(alongM), zoom10)
        val (nu, nv) = grid(space, route.pointAt(alongM + mps / 2), zoom10)
        return (nu - u) * 2 to (nv - v) * 2
    }

    /** The road from a little behind [spot] to where the rider may be before the band hears from us again, as the band rides it by itself; [spareS] seconds more to say it less often. */
    fun way(plan: HeadingPlan, spot: RouteSpot, mps: Double, zoom10: Int, version: Int, spareS: Double = 0.0): Way {
        val end = minOf(spot.route.lengthM, spot.alongM + maxOf(WAY_MIN_M, mps * WAY_S) + maxOf(mps, SPARE_MPS) * spareS)
        val first = floor(maxOf(0.0, spot.alongM - WAY_BACK_M) / WAY_STEP_M).toInt()
        val points = (first..ceil(end / WAY_STEP_M).toInt()).map { k ->
            val m = k * WAY_STEP_M
            val at = spot.route.pointAt(m)
            val (x, y) = WebMercator.toPixelExact(at.lat, at.lon, zoom10)
            Way.Point(x.roundToInt(), y.roundToInt(), plan.roadDeg(m).roundToInt() % 360)
        }
        val legs = plan.legs.filterIndexed { i, leg -> leg.fromM <= end && (plan.legs.getOrNull(i + 1)?.fromM ?: Double.MAX_VALUE) > first * WAY_STEP_M }
        return Way((spot.alongM * 10).roundToInt(), (mps * 10).roundToInt(), (WAY_STEP_M * 10).roundToInt(), first, points,
            legs.map { Way.Leg((it.fromM * 10).roundToInt(), MapSpace(it.heading5, version).id) })
    }

    private const val WAY_STEP_M = 4.0
    private const val WAY_BACK_M = 12.0
    private const val WAY_MIN_M = 60.0
    /** A standing rider may set off. */
    private const val SPARE_MPS = 3.0
    /** The longest cut-offs of the ride of 2026-12-23 that were not a hung dial lasted some 7 s; and the next heading is decoded 5 s ahead. */
    private const val WAY_S = 9.0

    /** Metres along the route whose heading the map shows: [leadM] ahead of the rider, and not back again for less than [BACK_M]. */
    fun turnPoint(before: Double?, alongM: Double, leadM: Double): Double {
        val now = alongM + leadM
        return if (before != null && now < before && before - alongM < BACK_M) before else now
    }

    private const val BACK_M = 25.0
    private const val GLIDE_MIN_MS = 1_000
    /** The band was out of reach for up to 6 s at a time (ride of 2026-12-23). */
    private const val GLIDE_MAX_MS = 6_000
    private const val GLIDE_OFF_M = 8.0

    fun grid(space: MapSpace, at: LatLon, zoom10: Int): Pair<Double, Double> {
        val (x, y) = WebMercator.toPixelExact(at.lat, at.lon, zoom10)
        return space.toGrid(x, y)
    }

    private fun addScreen(out: LinkedHashSet<TileKey>, space: MapSpace, at: LatLon, zoom10: Int, screen: BandScreen, leanDeg: Double): Boolean {
        val (u, v) = grid(space, at, zoom10)
        for (k in screen(space, u, v, screen, leanDeg)) {
            if (k !in out && out.size >= MAX_AHEAD) return false
            out += k
        }
        return true
    }
}

/** Runs along a route at constant speed; stands in for GPS in the Lab demo. */
class SimulatedRunner(val route: Route, private val speedMps: Double = 3.0) {
    fun alongAt(elapsedS: Double): Double = (elapsedS * speedMps) % route.lengthM

    companion object {
        /** A loop around Hoan Kiem Lake, Hanoi (~1.7 km), hand-drawn for demos. */
        val HOAN_KIEM = Route(
            listOf(
                LatLon(21.03380, 105.85150), LatLon(21.03360, 105.85380), LatLon(21.02900, 105.85420),
                LatLon(21.02700, 105.85300), LatLon(21.02750, 105.85080), LatLon(21.03100, 105.85050),
                LatLon(21.03380, 105.85150),
            ),
            listOf("Hang Khay", "Dinh Tien Hoang", "Trang Tien", "Hang Bai", "Le Thai To", "Hang Trong"),
        )
    }
}
