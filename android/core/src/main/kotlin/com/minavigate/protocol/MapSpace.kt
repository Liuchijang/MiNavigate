package com.minavigate.protocol

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A heading-up pixel grid: world pixels turned so that [heading5] (5° steps, clockwise from north) points up the
 * screen. The phone draws tiles on this grid already turned, so the band only slides images and never has to
 * rotate one, and street names stay readable in every direction. [version] changes with the route or map style;
 * tiles of different spaces never mix on screen.
 */
data class MapSpace(val heading5: Int, val version: Int) {
    val id: String get() = "${heading5.toString(36)}.${version.toString(36)}"
    val headingDeg: Double get() = heading5 * 5.0

    private val c = cos(headingDeg * PI / 180)
    private val s = sin(headingDeg * PI / 180)

    /** World pixel -> grid: u grows to the right of the direction of travel, v grows backwards. */
    fun toGrid(x: Double, y: Double): Pair<Double, Double> = (x * c + y * s) to (-x * s + y * c)

    fun toWorld(u: Double, v: Double): Pair<Double, Double> = (u * c - v * s) to (u * s + v * c)

    companion object {
        const val STEPS = 72

        /** Nearest 5° step to [deg]. */
        fun step(deg: Double): Int = Math.floorMod((deg / 5).roundToInt(), STEPS)
    }
}

/** Tile on the [Protocol.TILE_SIZE_PX] grid of [space]; the id is what the band caches by. */
data class TileKey(val space: MapSpace, val tu: Int, val tv: Int) {
    val id: String get() = "${space.id}.${tu.toString(36)}.${tv.toString(36)}"

    companion object {
        fun containing(space: MapSpace, u: Double, v: Double) =
            TileKey(space, floor(u / Protocol.TILE_SIZE_PX).toInt(), floor(v / Protocol.TILE_SIZE_PX).toInt())
    }
}
