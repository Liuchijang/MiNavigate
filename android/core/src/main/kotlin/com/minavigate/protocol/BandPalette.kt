package com.minavigate.protocol

/**
 * The band map's fixed colours: those of its style (MapStyles), the route, and a grey or two for smooth edges.
 * A palette chosen per tile spent its colours on edge shades, which cost a third more bytes, and gave a road slightly
 * different greys in neighbouring tiles (2026-12-22). A new style colour must be added here, or it snaps to the nearest one.
 */
object BandPalette {
    private val DARK = intArrayOf(
        0x000000, 0x30343A, 0x484D55, 0x5C626B, 0x9A9FA6, 0xFFFFFF, 0xFFA000, 0xD71921,
        0x1B4F78, 0x7FB2D6,
    )
    private val LIGHT = intArrayOf(
        0xF5F5F5, 0xC9EBD3, 0x90DAEE, 0xE1E5EA, 0xF3EBE6, 0x8FA5C0, 0xAEBFD2, 0xBFCCDA, 0xD0D9E3, 0x4F5B69,
        0xFFFFFF, 0x1A73E8, 0x1557B0, 0xFFA000, 0xD71921, 0x000000,
    )

    /** [argb] as a PNG with only the colours it uses. */
    fun encode(width: Int, height: Int, argb: IntArray, mode: MapMode): ByteArray {
        val palette = if (mode == MapMode.DARK) DARK else LIGHT
        val indices = PaletteQuantizer(palette).quantize(argb)
        val slot = IntArray(palette.size) { -1 }
        val used = ArrayList<Int>()
        for (i in indices.indices) {
            val c = indices[i].toInt()
            if (slot[c] < 0) { slot[c] = used.size; used += palette[c] }
            indices[i] = slot[c].toByte()
        }
        return IndexedPng.encode(width, height, indices, used.toIntArray())
    }
}
