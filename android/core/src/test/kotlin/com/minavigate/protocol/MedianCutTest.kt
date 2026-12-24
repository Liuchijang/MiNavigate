package com.minavigate.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MedianCutTest {
    @Test fun keepsDistinctFlatColoursExactly() {
        val img = IntArray(100) { if (it < 50) 0xFFF2F0EB.toInt() else 0xFF1A73E8.toInt() }
        val r = MedianCut.quantize(img, 4)
        assertEquals(setOf(0xF2F0EB, 0x1A73E8), r.palette.toSet())
        assertEquals(r.palette[r.indices[0].toInt()], 0xF2F0EB)
        assertEquals(r.palette[r.indices[99].toInt()], 0x1A73E8)
    }

    @Test fun boundsPaletteAndKeepsAThinAccentApart() {
        // Mostly land with a gradient of greys (anti-aliasing) and a few pixels of route blue.
        val img = IntArray(10_000) { i ->
            when {
                i < 40 -> 0xFF1A73E8.toInt()
                i % 7 == 0 -> 0xFF000000.toInt() or ((i % 200 + 40) * 0x010101)
                else -> 0xFFF2F0EB.toInt()
            }
        }
        val r = MedianCut.quantize(img, 8)
        assertTrue(r.palette.size <= 8)
        val blue = r.palette[r.indices[0].toInt()]
        // The accent survives as a bluish colour instead of being averaged into the greys.
        assertTrue((blue and 0xFF) > ((blue shr 16) and 0xFF) + 60, "route colour %06x".format(blue))
        val png = IndexedPng.encode(100, 100, r.indices, r.palette)
        assertTrue(png.size < 10_000)
    }
}
