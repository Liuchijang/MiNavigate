package com.minavigate.protocol

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * World-pixel coordinates (256 px tiles at zoom 0). Zoom is carried as zoom×10 so fractional
 * zooms like 16.5 stay integers on the wire. Int is enough up to zoom 22 (256·2^22 < 2^31).
 */
object WebMercator {
    private const val MAX_LAT = 85.05112878

    fun worldSize(zoom10: Int): Double = 256.0 * 2.0.pow(zoom10 / 10.0)

    fun toPixel(lat: Double, lon: Double, zoom10: Int): Pair<Int, Int> =
        toPixelExact(lat, lon, zoom10).let { (x, y) -> x.roundToInt() to y.roundToInt() }

    /** Unrounded, so turning the point onto a [MapSpace] grid rounds once instead of twice. */
    fun toPixelExact(lat: Double, lon: Double, zoom10: Int): Pair<Double, Double> {
        val size = worldSize(zoom10)
        val la = lat.coerceIn(-MAX_LAT, MAX_LAT) * PI / 180
        val x = (lon + 180.0) / 360.0 * size
        val y = (1 - ln(tan(la) + 1 / cos(la)) / PI) / 2 * size
        return x to y
    }

    fun toLatLon(x: Double, y: Double, zoom10: Int): Pair<Double, Double> {
        val size = worldSize(zoom10)
        val lon = x / size * 360.0 - 180.0
        val n = PI - 2 * PI * y / size
        val lat = 180.0 / PI * atan(0.5 * (exp(n) - exp(-n)))
        return lat to lon
    }

    fun metersPerPixel(lat: Double, zoom10: Int): Double =
        40_075_016.686 * cos(lat * PI / 180) / worldSize(zoom10)
}
