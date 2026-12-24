package com.minavigate.protocol

import kotlin.math.abs

/**
 * Decides between a full [NavKey] and a small [NavDelta]. Deltas are only valid while the band
 * still holds a recent keyframe; a lost keyframe is repaired by the next forced key.
 */
class NavFramer(private val clock: () -> Long = System::currentTimeMillis) {
    private var lastKey: NavKey? = null
    private var lastKeyAt = 0L
    private var sessionStartAt = -1L
    private var nextKey = 0
    private var told: Nav? = null
    private var toldAt = 0L

    data class Nav(
        val maneuver: Maneuver,
        val distanceM: Int,
        val street: String,
        val remainingM: Int,
        val remainingS: Int,
        val speedDms: Int = 0,
    )

    fun reset() {
        lastKey = null
        told = null
        sessionStartAt = -1L
    }

    /**
     * Whether the band, counting down by itself since the last frame, still shows what [nav] says. From 100 m on it shows tens of metres;
     * nearer every second counts.
     */
    fun known(nav: Nav): Boolean {
        val t = told ?: return false
        val s = (clock() - toldAt) / 1000.0
        if (s > COUNTS_S || t.speedDms == 0 || nav.speedDms == 0 || nav.distanceM < NEAR_M) return false
        if (nav.maneuver != t.maneuver || nav.street != t.street || (nav.remainingS + 30) / 60 != (t.remainingS + 30) / 60) return false
        val gone = t.speedDms / 10.0 * s
        return abs(t.distanceM - gone - nav.distanceM) <= OFF_M && abs(t.remainingM - gone - nav.remainingM) <= OFF_M
    }

    fun frame(nav: Nav): BandMessage {
        val now = clock()
        told = nav
        toldAt = now
        if (sessionStartAt < 0) sessionStartAt = now
        val key = lastKey
        if (key != null && now - lastKeyAt < maxKeyAgeMs(now)) {
            val changed = buildMap {
                if (nav.maneuver != key.maneuver) put("m", nav.maneuver.code.toString())
                if (nav.street != key.street) put("st", nav.street)
            }
            if (Codec.asciiEscape(changed.toString()).length <= MAX_DELTA_CHARS) {
                return NavDelta(key.key, nav.distanceM, nav.remainingM, nav.remainingS, changed, nav.speedDms)
            }
        }
        return keyframe(nav, now)
    }

    private fun keyframe(nav: Nav, now: Long): NavKey {
        val k = NavKey(nextKey, nav.maneuver, nav.distanceM, nav.street, nav.remainingM, nav.remainingS, nav.speedDms)
        nextKey = (nextKey + 1) % KEY_WRAP
        lastKey = k
        lastKeyAt = now
        return k
    }

    // Early in a session the band may have missed the first key, so refresh it more often.
    private fun maxKeyAgeMs(now: Long) =
        if (now - sessionStartAt >= WARMUP_MS) STEADY_KEY_AGE_MS else WARMUP_KEY_AGE_MS

    companion object {
        const val WARMUP_MS = 20_000L
        const val WARMUP_KEY_AGE_MS = 2_500L
        const val STEADY_KEY_AGE_MS = 20_000L
        /** Shorter than COUNT_MAX_MS in index.ux. */
        private const val COUNTS_S = 5.0
        private const val NEAR_M = 110
        private const val OFF_M = 5.0
        const val MAX_DELTA_CHARS = 160
        const val KEY_WRAP = 10_000
    }
}
