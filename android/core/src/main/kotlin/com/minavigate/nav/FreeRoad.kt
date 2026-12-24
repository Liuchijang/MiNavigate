package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import com.minavigate.protocol.TileKey
import com.minavigate.protocol.Way
import com.minavigate.protocol.WebMercator
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A stand-in for the road ahead where there is no route (off it without a network, Google Maps mode): straight on from the last fix. The band
 * rides along it as along a real one, so it turns its map by itself at once, and new tiles are needed only when the rider keeps to a new
 * direction. Naming another set of tiles at every 15 degrees took 1.5 s per turn, some 5 turns a minute (ride of 2026-12-24).
 *
 * Each new line leaves from where the band has the rider by now and bends over to the fix, so that a fix does not make the map jump.
 */
class FreeRoad(private val zoom10: Int, start: MapSpace) {
    /** World pixels, and the way that is up. */
    data class Pose(val x: Double, val y: Double, val deg: Double)

    /** Through ([x], [y]) at [atM] towards [dirDeg]; at [fromM] still [offX], [offY] beside it and turned to [fromDeg], both gone [blendM] later. */
    private data class Line(
        val atM: Double, val x: Double, val y: Double, val dirDeg: Double, val pxPerM: Double, val toDeg: Double,
        val fromM: Double, val offX: Double, val offY: Double, val fromDeg: Double, val blendM: Double,
    ) {
        fun pose(m: Double): Pose {
            val left = if (blendM <= 0) 0.0 else (1 - (m - fromM) / blendM).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
            val d = (m - atM) * pxPerM
            // Evenly until the next fix is due: quick turns with rests between them look like stutter.
            val turn = if (blendM <= 0) 0.0 else (1 - (m - fromM) / (blendM / BLEND_S * TURN_S)).coerceIn(0.0, 1.0)
            return Pose(x + d * sin(rad(dirDeg)) + offX * left, y - d * cos(rad(dirDeg)) + offY * left, toDeg + Geo.turnDeg(toDeg, fromDeg) * turn)
        }
    }

    /** The tiles in use, and those to turn to once the band has them. */
    var space = start
        private set
    var candidate: MapSpace? = null
        private set
    private var candidateSince = 0L
    private var spaceFromM = 0.0
    private var next: Pair<MapSpace, Double>? = null

    private var line: Line? = null
    // Far from any route's metres: joining and leaving a route is then a jump for the band, not a ride there.
    private var baseM = START_M
    private var baseAt = 0L
    private var mps = 0.0
    private var upDeg = start.headingDeg
    private val recent = ArrayDeque<Double>()

    val moving: Boolean get() = mps > 0

    fun alongAt(now: Long): Double = baseM + mps * (now - baseAt).coerceIn(0, HORIZON_MS) / 1000.0

    fun pose(alongM: Double): Pose? = line?.pose(alongM)

    /**
     * A new fix, moved on to [now] by the caller. Returns whether the band has to hear of it; if not, the band's own guess is good enough and
     * the line stays as it was sent. [force] takes it over anyway.
     */
    fun fix(at: LatLon, bearingDeg: Double?, speedMps: Double, now: Long, force: Boolean = false): Boolean {
        if (bearingDeg != null) { recent.addLast(bearingDeg); if (recent.size > SETTLED) recent.removeFirst() }
        val dir = bearingDeg ?: line?.dirDeg ?: upDeg
        if (bearingDeg != null && abs(Geo.turnDeg(upDeg, bearingDeg)) > (if (speedMps < SLOW_MPS) SLOW_JITTER_DEG else JITTER_DEG)) upDeg = bearingDeg
        // Upright is what the band draws fastest.
        val nearest = next?.first ?: space
        if (abs(Geo.turnDeg(nearest.headingDeg, bearingDeg ?: upDeg)) <= UPRIGHT_DEG) upDeg = nearest.headingDeg

        val (x, y) = WebMercator.toPixelExact(at.lat, at.lon, zoom10)
        val px = 1 / WebMercator.metersPerPixel(at.lat, zoom10)
        val here = alongAt(now)
        val was = line?.pose(here)
        if (was == null) {
            line = Line(here, x, y, dir, px, upDeg, here, 0.0, 0.0, upDeg, 0.0)
            baseAt = now; mps = speedMps
            return true
        }
        val dx = (x - was.x) / px
        val dy = (y - was.y) / px
        val same = hypot(dx, dy) < NEAR_M && abs(Geo.turnDeg(line!!.toDeg, upDeg)) < 1 && abs(Geo.turnDeg(line!!.dirDeg, dir)) < JITTER_DEG &&
            abs(speedMps - mps) < NEAR_MPS && (speedMps == 0.0) == (mps == 0.0)
        if (same && !force) return false
        val ahead = dx * sin(rad(dir)) - dy * cos(rad(dir))
        val offX = -(dx - ahead * sin(rad(dir))) * px
        val offY = -(dy + ahead * cos(rad(dir))) * px
        val jump = hypot(dx, dy) > JUMP_M
        val to = if (jump) here + JUMP_AHEAD_M else here + ahead
        line = if (jump || speedMps == 0.0) Line(to, x, y, dir, px, upDeg, here, 0.0, 0.0, upDeg, 0.0)
        else Line(to, x, y, dir, px, upDeg, here, offX, offY, was.deg, maxOf(BLEND_MIN_M, speedMps * BLEND_S))
        baseM = to; baseAt = now; mps = speedMps
        return true
    }

    /** Which tiles to turn to, if any; [version] is that of the tiles drawn now. [ready] says whether the band has a screen of them. True when a turn was set. */
    fun turn(now: Long, version: Int, ready: (MapSpace, Pose) -> Boolean): Boolean {
        val here = alongAt(now)
        next?.let { (s, from) -> if (here < from) return false; space = s; spaceFromM = from; next = null }
        val b = recent.lastOrNull()
        val off = if (b == null) 0.0 else abs(Geo.turnDeg(space.headingDeg, b))
        // While the rider is still turning, tiles for where they point now would be wrong again a second later.
        val steady = b != null && recent.size >= 2 && abs(Geo.turnDeg(recent[recent.size - 2], b)) <= STEADY_DEG
        val straight = b != null && recent.size == SETTLED && recent.all { abs(Geo.turnDeg(it, b)) <= STRAIGHT_DEG }
        val c = candidate
        val heading = when {
            off > FAR_DEG && steady || off > UPRIGHT_DEG && straight ->
                if (c != null && c.version == version && abs(Geo.turnDeg(c.headingDeg, b!!)) <= FAR_DEG / 2) c.heading5 else MapSpace.step(b!!)
            c != null && c.version == version && off > UPRIGHT_DEG -> c.heading5
            else -> space.heading5
        }
        val want = MapSpace(heading, version).takeIf { it != space }
        if (want != c) { candidate = want; candidateSince = now }
        if (want == null) return false
        val from = here + mps * LEAD_S
        if (!ready(want, pose(from) ?: return false) && now - candidateSince < MAX_WAIT_MS) return false
        next = want to from
        candidate = null
        if (abs(Geo.turnDeg(want.headingDeg, b ?: upDeg)) <= UPRIGHT_DEG) upDeg = want.headingDeg
        return true
    }

    fun way(now: Long): Way? {
        val l = line ?: return null
        val here = alongAt(now)
        val end = here + maxOf(MIN_AHEAD_M, mps * HORIZON_MS / 1000)
        val first = floor((here - BACK_M) / STEP_M).toInt()
        val points = (first..ceil(end / STEP_M).toInt()).map { k ->
            val p = l.pose(k * STEP_M)
            Way.Point(p.x.roundToInt(), p.y.roundToInt(), Math.floorMod(p.deg.roundToInt(), 360))
        }
        return Way((here * 10).roundToInt(), (mps * 10).roundToInt(), (STEP_M * 10).roundToInt(), first, points,
            listOfNotNull(space to spaceFromM, next).map { (s, m) -> Way.Leg((m * 10).roundToInt(), s.id) })
    }

    /** What the band should hold, most urgent first: what shows now, the map to turn to, then straight on. */
    fun tiles(now: Long, version: Int): List<TileKey> {
        val out = LinkedHashSet<TileKey>()
        val here = alongAt(now)
        fun add(s: MapSpace, m: Double, clear: Boolean) {
            if (s.version != version) return
            val p = pose(m) ?: return
            val (u, v) = s.toGrid(p.x, p.y)
            val lean = -HeadingPlan.lean(Geo.turnDeg(s.headingDeg, p.deg))
            val more = TilePlanner.screen(s, u, v, if (clear || lean != 0.0) BandScreen.BAND_9.clear else BandScreen.BAND_9, lean)
            if (out.isEmpty() || (out + more).size <= MAX_TILES) out += more
        }
        add(space, here, clear = true)
        val to = next?.first ?: candidate
        if (to != null) for (s in listOf(LEAD_S, LEAD_S * 2)) add(to, here + mps * s, clear = true)
        for (s in 0..AHEAD_S step 2) add(to ?: space, here + mps * s, clear = false)
        return out.toList()
    }

    companion object {
        private fun rad(deg: Double) = Math.toRadians(deg)

        private const val START_M = 500_000.0
        private const val STEP_M = 4.0
        private const val BACK_M = 12.0
        private const val MIN_AHEAD_M = 20.0
        /** The band goes on this long without news. Nobody knows where the road goes, so not for long. */
        const val HORIZON_MS = 4_000L
        /** Seconds until a wrong guess is made good. */
        private const val BLEND_S = 0.8
        private const val TURN_S = 1.0
        private const val BLEND_MIN_M = 2.0
        private const val NEAR_M = 1.5
        private const val NEAR_MPS = 1.0
        /** Further off is a jump; WAY_JUMP_DM in index.ux is 36 m. */
        private const val JUMP_M = 30.0
        private const val JUMP_AHEAD_M = 100.0
        private const val JITTER_DEG = 5.0
        private const val SLOW_MPS = 2.5
        private const val SLOW_JITTER_DEG = 15.0
        /** Within this the map stays upright; tiles come in steps of 5 degrees. */
        private const val UPRIGHT_DEG = 8.0
        private const val FAR_DEG = 25.0
        private const val STEADY_DEG = 10.0
        private const val STRAIGHT_DEG = 6.0
        private const val SETTLED = 3
        /** Between naming the next tiles and the change: the band decodes them one by one, 250 ms apart. */
        private const val LEAD_S = 1.5
        private const val MAX_WAIT_MS = 4_000L
        private const val AHEAD_S = 12
        private const val MAX_TILES = 16
    }
}
