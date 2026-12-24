package com.minavigate.nav

import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * A recorded ride to test with: when the rider moved, what the phone took for their position, and when the band was
 * lost. Made from a ride log, so it knows metres along the route but no places; it is played on any route long enough.
 */
class RideReplay(lines: Sequence<String>) {
    /** A position as logged on the ride (a network one, see [FixChooser]). */
    data class Seen(val atMs: Long, val accuracyM: Double, val alongM: Double, val offM: Double)
    data class Drop(val atMs: Long, val downMs: Long)
    data class Moment(val at: LatLon, val alongM: Double, val speedMps: Double, val bearingDeg: Double)

    val seen: List<Seen>
    val drops: List<Drop>

    init {
        val rows = lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { it.trim().split(' ') }.toList()
        seen = rows.filter { it[1] == "fix" }.map { Seen(it[0].toLong(), it[2].toDouble(), it[3].toDouble(), it[4].toDouble()) }
        drops = rows.filter { it[1] == "drop" }.map { Drop(it[0].toLong(), it[2].toLong()) }
    }

    val durationMs: Long get() = seen.last().atMs

    /** Places in the order they were reached: when each was first reported, never going back. */
    private val reached: List<Seen> = seen.fold(ArrayList()) { out, s -> if (out.isEmpty() || s.alongM > out.last().alongM) out += s; out }

    /**
     * Metres along the route and speed at [ms]. Not logged, so assumed: each place was reached when first reported, riding at
     * [CRUISE_MPS] after standing at the one before, or faster when the time would not do. That gives a city's stop and go.
     */
    fun alongAt(ms: Long): Pair<Double, Double> {
        val next = reached.indexOfFirst { it.atMs > ms }
        if (next < 0) return reached.last().alongM to 0.0
        if (next == 0) return reached.first().alongM to 0.0
        val a = reached[next - 1]
        val b = reached[next]
        val gone = b.alongM - a.alongM
        val from = maxOf(a.atMs, b.atMs - (gone / CRUISE_MPS * 1000).toLong())
        if (ms < from) return a.alongM to 0.0
        val mps = gone / ((b.atMs - from) / 1000.0)
        return a.alongM + mps * (ms - from) / 1000 to mps
    }

    /** What satellites report at [ms]: the true place, up to [noiseM] off. The same every time it is asked. */
    fun at(ms: Long, route: Route, noiseM: Double = 5.0): Moment {
        val (along, mps) = alongAt(ms)
        val p = route.pointAt(along)
        val r = Random(ms / 1000)
        val angle = r.nextDouble(2 * Math.PI)
        val off = r.nextDouble(noiseM)
        val dLat = off * cos(angle) / 111_195
        val dLon = off * sin(angle) / (111_195 * cos(Math.toRadians(p.lat)))
        return Moment(LatLon(p.lat + dLat, p.lon + dLon), along, mps, route.bearingAt(along))
    }

    /** Only [fromS] to [toS] seconds, starting at 0 s and 0 m again. */
    fun part(fromS: Int, toS: Int): RideReplay {
        val r = fromS * 1000L..toS * 1000L
        val m0 = alongAt(r.first).first
        val start = "0 fix 5 0 0"
        // Where the rider is at the end, as the place they were heading for may lie past it: without this they stood still
        // for a whole minute (2026-12-23).
        val end = "${r.last - r.first} fix 5 ${alongAt(r.last).first - m0} 0"
        return RideReplay(sequenceOf(start) + seen.filter { it.atMs in r }.map { "${it.atMs - r.first} fix ${it.accuracyM} ${(it.alongM - m0).coerceAtLeast(0.0)} ${it.offM}" } + end +
            drops.filter { it.atMs in r }.map { "${it.atMs - r.first} drop ${it.downMs}" })
    }

    companion object {
        const val CRUISE_MPS = 8.0

        /** From [fromM] to [toM] metres without a stop or a lost connection. */
        fun steady(fromM: Int, toM: Int): RideReplay =
            RideReplay(sequenceOf("0 fix 5 $fromM 0", "${((toM - fromM) / CRUISE_MPS * 1000).toLong()} fix 5 $toM 0"))

        /** Eight minutes of 2026-12-23: 60 lost connections, no satellites. */
        fun recorded(): RideReplay =
            RideReplay(RideReplay::class.java.getResourceAsStream("/replay/ride-2026-12-23.txt")!!.bufferedReader().readLines().asSequence())
    }
}
