package com.minavigate.nav

import kotlin.math.min

/**
 * Moves the shown rider along the route smoothly between fixes, frame by frame. The arrow and the end of the route
 * line are both drawn from this one number, so the line cannot trail behind the arrow.
 */
class RiderGlide {
    private var shown: Double? = null

    /** [targetM] is where the rider should be by now, [speedMps] how fast that target is moving. */
    fun step(dtS: Double, targetM: Double, speedMps: Double): Double {
        val s = shown
        val next = when {
            s == null || targetM - s > JUMP_M || s - targetM > BACK_M -> targetM
            else -> {
                val moved = s + speedMps * dtS
                // Braking puts the target a little behind; standing still looks better than reversing.
                (moved + (targetM - moved) * min(1.0, dtS / SETTLE_S)).coerceAtLeast(s)
            }
        }
        shown = next
        return next
    }

    private companion object {
        const val JUMP_M = 100.0
        const val BACK_M = 25.0
        /** An error between fix and prediction fades over about this long. */
        const val SETTLE_S = 0.4
    }
}
