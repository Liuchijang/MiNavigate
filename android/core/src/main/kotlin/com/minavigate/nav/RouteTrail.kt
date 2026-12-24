package com.minavigate.nav

import com.minavigate.protocol.TileKey

/**
 * Where the route line in a band tile starts. The line is part of the tile and tiles are sent once; road driven
 * later is covered by [TrailEraser].
 */
object RouteTrail {
    fun startOf(key: TileKey, plan: HeadingPlan, spot: RouteSpot): Double =
        // Tiles for after a corner are first seen at that corner: draw them without the road leading up to it.
        if (key.space.heading5 == plan.headingAt(spot.alongM)) spot.alongM
        else plan.nextLegM(key.space.heading5, spot.alongM) ?: spot.alongM
}
