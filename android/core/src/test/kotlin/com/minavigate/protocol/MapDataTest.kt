package com.minavigate.protocol

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapDataTest {
    @Test
    fun mercatorRoundTripsHanoi() {
        val (x, y) = WebMercator.toPixel(21.0285, 105.8542, 165)
        val (lat, lon) = WebMercator.toLatLon(x.toDouble(), y.toDouble(), 165)
        assertTrue(abs(lat - 21.0285) < 1e-4 && abs(lon - 105.8542) < 1e-4)
    }

    @Test
    fun mercatorOriginAndCentre() {
        assertEquals(128 to 128, WebMercator.toPixel(0.0, 0.0, 0))
        assertEquals(0, WebMercator.toPixel(10.0, -180.0, 100).first)
    }

    @Test
    fun headingPointsUpInItsSpace() {
        for (h in listOf(0, 9, 18, 40, 71)) {
            val s = MapSpace(h, 1)
            val a = Math.toRadians(h * 5.0)
            // 100 px travelled along the heading (world y grows south).
            val (u, v) = s.toGrid(100 * kotlin.math.sin(a), -100 * kotlin.math.cos(a))
            assertEquals(0.0, u, 1e-6)
            assertEquals(-100.0, v, 1e-6)
            val (x, y) = s.toWorld(12.0, -34.0)
            val back = s.toGrid(x, y)
            assertEquals(12.0, back.first, 1e-6); assertEquals(-34.0, back.second, 1e-6)
        }
        assertEquals(0, MapSpace.step(359.0)); assertEquals(71, MapSpace.step(-5.0))
    }

    @Test
    fun tileKeyHandlesNegativeAndIdNamesTheSpace() {
        val s = MapSpace(18, 3)
        val k = TileKey.containing(s, -1.0, 500.0)
        assertEquals(TileKey(s, -1, 2), k)
        assertTrue(k.id.startsWith(s.id + "."))
    }

    @Test
    fun chunkerReassembles() {
        val bytes = Random(1).nextBytes(10_000)
        val chunks = TileChunker.split("t", bytes)
        assertTrue(chunks.size > 1)
        val asm = TileAssembler()
        chunks.dropLast(1).shuffled(Random(2)).forEach { assertNull(asm.accept(it)) }
        assertContentEquals(bytes, asm.accept(chunks.last()))
    }

    @Test
    fun indexedPngDecodesWithImageIoAtEveryDepth() {
        for (colours in listOf(2, 4, 16, 200)) {
            val w = 37; val h = 11 // odd width exercises partial bytes per row
            val palette = IntArray(colours) { it * 0x010203 + 0x102030 }
            val idx = ByteArray(w * h) { ((it * 7) % colours).toByte() }
            val img = ImageIO.read(ByteArrayInputStream(IndexedPng.encode(w, h, idx, palette)))
            for (i in idx.indices) {
                assertEquals(palette[idx[i].toInt() and 0xFF], img.getRGB(i % w, i / w) and 0xFFFFFF, "colours=$colours px=$i")
            }
        }
    }

    @Test
    fun quantizerPicksNearest() {
        val q = PaletteQuantizer(intArrayOf(0x000000, 0xFFFFFF, 0xFF0000))
        assertContentEquals(byteArrayOf(0, 1, 2), q.quantize(intArrayOf(0xFF101010.toInt(), 0xFFEEEEEE.toInt(), 0xFFE01010.toInt())))
    }
}
