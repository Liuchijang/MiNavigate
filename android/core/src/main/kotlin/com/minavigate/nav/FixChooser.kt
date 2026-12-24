package com.minavigate.nav

/**
 * Which position reports to follow. HyperOS's fused provider answers with network positions: on the ride of 2026-12-23
 * all 306 logged ones were 25-550 m wide with speed 0, often the same place for a minute, and the satellites were never
 * switched on. So satellites lead, and anything else only stands in while they are silent.
 */
class FixChooser(private val silentMs: Long = SILENT_MS) {
    private var gpsAt: Long? = null

    /** Whether to use a report made at [atMs]; [satellite] when it comes from the GPS provider. */
    fun accept(satellite: Boolean, atMs: Long): Boolean {
        if (satellite) { gpsAt = maxOf(atMs, gpsAt ?: atMs); return true }
        val last = gpsAt ?: return true
        return atMs - last > silentMs
    }

    companion object {
        /** Under a bridge satellites drop out for a few seconds; jumping to a network position there is worse than waiting. */
        const val SILENT_MS = 8_000L

        /** Lower is better: metres the place may be off, [accuracyM] plus what a rider covers in [ageMs]. */
        fun doubtM(accuracyM: Double, ageMs: Long): Double = accuracyM + ageMs / 1000.0 * 10
    }
}
