package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Which way is up along a route. The band turns the map so that the road always runs straight up ([roadDeg], [leanDeg]); the route is
 * cut into legs whose tiles are drawn for one heading each, so that street names never lean far. Knowing the legs in advance
 * is what makes corners smooth: the tiles for the next heading are on the band before the rider gets there.
 */
class HeadingPlan(private val route: Route) {
    data class Leg(val fromM: Double, val heading5: Int)

    val legs: List<Leg>

    init {
        val n = (route.lengthM / SAMPLE_M).toInt().coerceAtLeast(1)
        val bearings = DoubleArray(n) { i ->
            val at = i * SAMPLE_M
            val a = route.pointAt(at)
            val b = route.pointAt(at + CHORD_M)
            if (Geo.distanceM(a, b) < 1.0) route.bearingAt(at) else Geo.bearingDeg(a, b)
        }
        // A new leg starts where the road has left the current heading and stays away; one odd sample is a wiggle.
        val starts = ArrayList<Int>().apply { add(0) }
        var mean = Mean().apply { add(bearings[0]) }
        // On a long straight the map must stand upright: leaning a few degrees all the way takes the band twice as long per step.
        val straights = HashMap<Int, Double>()
        straightAt(bearings, 0)?.let { straights[0] = it }
        for (i in 1 until n) {
            val away = (i..minOf(i + SUSTAIN, n - 1)).all { abs(Geo.turnDeg(mean.deg, bearings[it])) > TOLERANCE_DEG }
            val straight = straightAt(bearings, i)?.takeIf { abs(Geo.turnDeg((straights[starts.last()]?.let(MapSpace::step) ?: MapSpace.step(mean.deg)) * 5.0, it)) > STRAIGHT_OFF_DEG }
            if (away || straight != null) {
                starts += i
                mean = Mean()
                (straight ?: straightAt(bearings, i))?.let { straights[i] = it }
            }
            mean.add(bearings[i])
        }
        // Rounded corners give a few very short legs; fold each into the next so the map turns once, not in jerks.
        val kept = ArrayList<Leg>()
        var from = 0
        for ((k, s) in starts.withIndex()) {
            val end = starts.getOrElse(k + 1) { n }
            if (end - s < MIN_LEG && end < n && !isStreet(bearings, s, end)) continue
            val m = Mean().apply { for (i in s until end) add(bearings[i]) }
            val h = MapSpace.step(straights[s] ?: m.deg)
            if (kept.lastOrNull()?.heading5 != h) kept += Leg(from * SAMPLE_M, h)
            from = end
        }
        // The new tiles take over once the road runs their way, or as nearly as it ever does: a change of tiles stops the band for most of a
        // second when it falls into the turn (2026-12-24). Until then the old names lean, for a moment even on their side (user's choice).
        legs = kept.mapIndexed { i, leg ->
            if (i == 0) return@mapIndexed leg
            val b = leg.heading5 * 5.0
            val to = minOf((kept.getOrNull(i + 1)?.fromM ?: route.lengthM) - 1, leg.fromM + SETTLE_M)
            val spots = generateSequence(leg.fromM) { it + 1 }.takeWhile { it <= to }.map { it to abs(Geo.turnDeg(roadDeg(it), b)) }.toList()
            leg.copy(fromM = (spots.firstOrNull { it.second <= SETTLED_DEG } ?: spots.minByOrNull { it.second })?.first ?: leg.fromM)
        }
    }

    /** The way of the road where it runs straight for [STRAIGHT] samples from [i] on. */
    private fun straightAt(bearings: DoubleArray, i: Int): Double? {
        if (i + STRAIGHT > bearings.size) return null
        val deg = Mean().apply { for (k in i until i + STRAIGHT) add(bearings[k]) }.deg
        return deg.takeIf { (i until i + STRAIGHT).all { k -> abs(Geo.turnDeg(deg, bearings[k])) <= STRAIGHT_DEG } }
    }

    /** The way the road runs at [alongM], smoothly round corners: a right angle takes 15 m. */
    fun roadDeg(alongM: Double): Double = Mean().apply {
        // Routers draw roads with small kinks.
        for (k in -SMOOTH..SMOOTH) {
            val a = route.pointAt(alongM + k - BACK_M)
            val b = route.pointAt(alongM + k + AHEAD_M)
            add(if (Geo.distanceM(a, b) < 1.0) route.bearingAt(alongM) else Geo.bearingDeg(a, b))
        }
    }.deg

    /** How far the band turns the map drawn for [heading5] while the rider is at [alongM], clockwise. Small angles it leaves out (`leanFor` in index.ux). */
    fun leanDeg(heading5: Int, alongM: Double): Double = -lean(Geo.turnDeg(heading5 * 5.0, roadDeg(alongM)))

    /**
     * Whether the short leg from [s] to [end] is a street between two corners, not a piece of a rounded one: the road turns sharply both into
     * and out of it. At every corner the map must turn (user, 2026-12-24): a left and a right 23 m apart did not.
     */
    private fun isStreet(bearings: DoubleArray, s: Int, end: Int): Boolean {
        if (end - s < MIN_STREET || s < 2 || end + 2 > bearings.size) return false
        fun mean(from: Int, to: Int) = Mean().apply { for (i in from until to) add(bearings[i]) }.deg
        // Without its ends, where the chord reaches round the corner.
        val own = mean(s + 1, end - 1)
        // The road itself, not the leg before: a corner's own sample may be a leg.
        val before = mean(maxOf(0, s - MIN_LEG), s - 1)
        val after = mean(end + 1, minOf(end + MIN_LEG, bearings.size))
        return abs(Geo.turnDeg(before, own)) > CORNER_DEG && abs(Geo.turnDeg(own, after)) > CORNER_DEG
    }

    fun headingAt(alongM: Double): Int = legs[indexAt(alongM)].heading5

    /** Where the map turns next after [alongM], or null on the last leg. */
    fun nextTurnM(alongM: Double): Double? = legs.getOrNull(indexAt(alongM) + 1)?.fromM

    /** Start of the next leg after [alongM] that heads [heading5]. */
    fun nextLegM(heading5: Int, alongM: Double): Double? = legs.firstOrNull { it.fromM > alongM && it.heading5 == heading5 }?.fromM

    private fun indexAt(alongM: Double): Int =
        legs.binarySearch { it.fromM.compareTo(alongM) }.let { if (it >= 0) it else -it - 2 }.coerceAtLeast(0)

    /** Mean direction; plain averaging breaks at north (359° and 1°). */
    private class Mean {
        private var x = 0.0
        private var y = 0.0
        fun add(deg: Double) { x += cos(Math.toRadians(deg)); y += sin(Math.toRadians(deg)) }
        val deg: Double get() = (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    companion object {
        /** A road within 3 degrees of the map's heading leaves it upright, which the band draws fastest; from 9 on it follows exactly. */
        fun lean(offDeg: Double): Double = abs(offDeg).let { a -> (if (a >= 9) a else maxOf(0.0, (a - 3) * 1.5)) * if (offDeg < 0) -1 else 1 }

        private const val SAMPLE_M = 5.0
        private const val CHORD_M = 8.0
        private const val TOLERANCE_DEG = 25.0
        /** 60 m, bending no more than this, and this far off the map's heading (steps are 5 degrees, so 2.5 are usual). */
        private const val STRAIGHT = 12
        private const val STRAIGHT_DEG = 2.5
        private const val STRAIGHT_OFF_DEG = 3.5
        private const val BACK_M = 6.0
        private const val AHEAD_M = 9.0
        private const val SMOOTH = 3
        private const val SETTLE_M = 30.0
        private const val SETTLED_DEG = 3.0
        /** Samples the new direction must last (15 m). */
        private const val SUSTAIN = 3
        /** Shortest street between two corners that the map turns for (20 m), and what counts as a corner. */
        private const val MIN_STREET = 4
        private const val CORNER_DEG = 60.0
        /** Shortest leg worth a turn of its own (25 m). */
        private const val MIN_LEG = 5
    }
}

/**
 * Up direction without a route (Google Maps mode, off route), from GPS bearings. Coarse 15° steps with hysteresis:
 * every step needs its own tiles, and GPS bearing wanders by several degrees on a straight road.
 */
class HeadingHold {
    private var held: Int? = null

    /** 5° step to show; keeps the last one while [bearingDeg] is unknown (standing still). North before any. */
    fun update(bearingDeg: Float?): Int {
        val h = held
        if (bearingDeg != null && (h == null || abs(Geo.turnDeg(h * 5.0, bearingDeg.toDouble())) > SWITCH_DEG)) {
            held = Math.floorMod(Math.round(bearingDeg / 15f), 24) * 3
        }
        return held ?: 0
    }

    /** Continue from what the route showed when leaving it. */
    fun set(heading5: Int) { held = heading5 }

    private companion object {
        const val SWITCH_DEG = 12.0
    }
}
