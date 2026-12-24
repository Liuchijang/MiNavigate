package com.minavigate.nav

import com.minavigate.protocol.BandMessage
import com.minavigate.protocol.Way
import com.minavigate.protocol.WayOn

/**
 * Sends the road ahead once in a long piece and then only where on it the rider is. The same 20 points went out every 2 s, even while
 * standing, and with the turn texts made up 37 % of a ride's bytes (2026-12-24); bytes are what makes the band restart (decisions.md).
 * The band draws the same either way: the short message is used only when it holds every point and map the full one would name.
 */
class WayFramer {
    private var held: Way? = null
    private var heldAt = 0L

    /** The band may have lost what it held. */
    fun reset() { held = null }

    /** [fresh] is what the band needs now, [long] the same with road to spare. */
    fun frame(fresh: Way, now: Long, long: () -> Way): BandMessage {
        if (held?.let { now - heldAt < FULL_EVERY_MS && covers(it, fresh) } == true) return WayOn(fresh.alongDm, fresh.speedDms)
        return long().also { held = it; heldAt = now }
    }

    private fun covers(a: Way, b: Way): Boolean {
        val skip = b.first - a.first
        if (a.stepDm != b.stepDm || skip < 0 || skip + b.points.size > a.points.size) return false
        if (a.points.subList(skip, skip + b.points.size) != b.points) return false
        val at = a.legs.indexOf(b.legs.first())
        if (at < 0 || at + b.legs.size > a.legs.size || a.legs.subList(at, at + b.legs.size) != b.legs) return false
        // A map the full message would not have named yet must not begin on this stretch.
        val next = a.legs.getOrNull(at + b.legs.size) ?: return true
        return next.fromDm > (b.first + b.points.size - 1) * b.stepDm
    }

    companion object {
        /** A band app that was restarted unnoticed has no road for this long at most. */
        const val FULL_EVERY_MS = 15_000L
        const val SPARE_S = 15.0
    }
}
