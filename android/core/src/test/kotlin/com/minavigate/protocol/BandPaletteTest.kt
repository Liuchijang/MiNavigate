package com.minavigate.protocol

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class BandPaletteTest {
    private fun roundTrip(mode: MapMode, vararg rgb: Int): List<Int> {
        val px = IntArray(16 * 16) { 0xFF000000.toInt() or rgb[it % rgb.size] }
        val img = ImageIO.read(ByteArrayInputStream(BandPalette.encode(16, 16, px, mode)))
        return rgb.indices.map { img.getRGB(it, 0) and 0xFFFFFF }
    }

    @Test fun routeAndTurnColoursStayExact() {
        assertEquals(listOf(0x000000, 0xFFFFFF, 0xFFA000, 0xD71921), roundTrip(MapMode.DARK, 0x000000, 0xFFFFFF, 0xFFA000, 0xD71921))
        assertEquals(listOf(0xF5F5F5, 0x1A73E8, 0x1557B0, 0xFFA000), roundTrip(MapMode.NORMAL, 0xF5F5F5, 0x1A73E8, 0x1557B0, 0xFFA000))
    }

    @Test fun aRoadLooksTheSameWhateverElseIsInThePicture() {
        // A patch laid over a tile must not show as a rectangle.
        assertEquals(roundTrip(MapMode.DARK, 0x484D55)[0], roundTrip(MapMode.DARK, 0x484D55, 0xFFFFFF, 0xFFA000, 0x5C626B, 0x2B2B2B)[0])
    }
}
