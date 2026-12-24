package com.minavigate.app.map

import android.os.SystemClock
import com.minavigate.app.RideLog

/** How steadily positions reach the band, twice a minute in the ride log. Frozen: silent for longer than the band may glide. */
internal class FeedLog(private val tag: String) {
    private var count = 0
    private var lastAt = 0L
    private var worstMs = 0L
    private var frozenMs = 0L
    private var coveredMs = Long.MAX_VALUE
    private var since = SystemClock.elapsedRealtime()

    /** [goesOnMs]: how long the band rides on by itself after this one; a standing rider needs no news. */
    fun sent(goesOnMs: Long) {
        val now = SystemClock.elapsedRealtime()
        if (lastAt != 0L) { worstMs = maxOf(worstMs, now - lastAt); frozenMs += (now - lastAt - coveredMs).coerceAtLeast(0) }
        lastAt = now
        coveredMs = goesOnMs
        count++
        if (now - since < 30_000) return
        RideLog.d(tag, "band feed: $count positions in ${(now - since) / 1000} s, longest silence $worstMs ms, frozen $frozenMs ms")
        count = 0; worstMs = 0; frozenMs = 0; since = now
    }
}
