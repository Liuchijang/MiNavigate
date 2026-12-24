package com.minavigate.protocol

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Palette PNG encoder (colour type 3, bit depth 8). Android's Bitmap.compress only writes
 * truecolour PNGs; a map tile with a handful of style colours is several times smaller indexed.
 */
object IndexedPng {
    fun encode(width: Int, height: Int, indices: ByteArray, palette: IntArray): ByteArray {
        require(indices.size == width * height) { "indices must be width*height" }
        require(palette.size in 1..256) { "palette must have 1..256 colours" }
        // Never fewer bits: the band took 130 ms to show a 192x392 picture of 4 bits and 72 of 8, for 8 % more bytes (2026-12-24).
        val depth = 8
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))

        chunk(data, "IHDR", ByteArrayOutputStream().also {
            DataOutputStream(it).apply {
                writeInt(width); writeInt(height)
                writeByte(depth); writeByte(3); writeByte(0); writeByte(0); writeByte(0)
            }
        }.toByteArray())

        chunk(data, "PLTE", ByteArray(palette.size * 3).also { p ->
            palette.forEachIndexed { i, rgb ->
                p[i * 3] = (rgb shr 16).toByte(); p[i * 3 + 1] = (rgb shr 8).toByte(); p[i * 3 + 2] = rgb.toByte()
            }
        })

        val raw = ByteArray((width + 1) * height)
        // The first byte of a row stays 0 = filter "None".
        for (y in 0 until height) indices.copyInto(raw, y * (width + 1) + 1, y * width, (y + 1) * width)
        chunk(data, "IDAT", deflate(raw))
        chunk(data, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun deflate(raw: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        d.setInput(raw)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun chunk(out: DataOutputStream, type: String, body: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        out.writeInt(body.size)
        out.write(typeBytes)
        out.write(body)
        out.writeInt(CRC32().apply { update(typeBytes); update(body) }.value.toInt())
    }
}

/** Maps ARGB pixels to the nearest colour of a fixed style palette (map styles use few colours). */
class PaletteQuantizer(private val palette: IntArray) {
    private val cache = HashMap<Int, Byte>()

    fun quantize(argb: IntArray): ByteArray = ByteArray(argb.size) { i ->
        val rgb = argb[i] and 0xFFFFFF
        cache.getOrPut(rgb) { nearest(rgb).toByte() }
    }

    private fun nearest(rgb: Int): Int {
        val r = rgb shr 16 and 0xFF; val g = rgb shr 8 and 0xFF; val b = rgb and 0xFF
        var best = 0
        var bestD = Int.MAX_VALUE
        palette.forEachIndexed { i, p ->
            val dr = r - (p shr 16 and 0xFF); val dg = g - (p shr 8 and 0xFF); val db = b - (p and 0xFF)
            // Weighted RGB distance: cheap and close enough to perceptual for map style colours.
            val d = 2 * dr * dr + 4 * dg * dg + 3 * db * db
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }
}
