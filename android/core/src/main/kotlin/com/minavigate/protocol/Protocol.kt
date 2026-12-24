package com.minavigate.protocol

object Protocol {
    const val VERSION = 2

    /**
     * Per-message cap through Mi Fitness interconnect, as reported by prior projects.
     * Unverified — re-measure in Phase 0 and record in decisions.md.
     */
    const val MAX_MESSAGE_BYTES = 4096

    /** Base64 chars per tile chunk (a multiple of 4). Big chunks pay: 58 KB/s at 2 KB, 92 KB/s at 3.8 KB (2026-12-21). Leaves headroom under [MAX_MESSAGE_BYTES] for the envelope. */
    const val TILE_CHUNK_CHARS = 3600

    /** Square tiles on a [MapSpace] grid. */
    const val TILE_SIZE_PX = 240
}

/** Compact turn codes; the band maps each to an icon and a vibration pattern. */
enum class Maneuver(val code: Int) {
    CONTINUE(0),
    SLIGHT_LEFT(1), LEFT(2), SHARP_LEFT(3),
    SLIGHT_RIGHT(4), RIGHT(5), SHARP_RIGHT(6),
    U_TURN(7), ROUNDABOUT(8), ARRIVE(9), DEPART(10),
    U_TURN_RIGHT(11),
    /** Off the route, a new one is being looked for. */
    REROUTE(12);

    companion object {
        fun of(code: Int): Maneuver = entries.firstOrNull { it.code == code } ?: CONTINUE
    }
}

/**
 * Both styles are raster tiles drawn on the phone: Vela's canvas did not show on Band 9 (2026-12-21), while
 * PNG tiles did. DARK is a simplified style on black for AMOLED.
 */
enum class MapMode(val wire: String) {
    NORMAL("normal"), DARK("dark");

    companion object {
        fun of(wire: String): MapMode = entries.firstOrNull { it.wire == wire } ?: NORMAL
    }
}
