package com.minavigate.protocol

/**
 * Adaptive palette by median cut, for map snapshots whose anti-aliased roads and labels have hundreds of shades.
 * Same approach as G Navigation's watch tiles (docs/research §10.2): a few colours chosen from the image keep
 * labels readable while the PNG stays at 2-4 bits per pixel.
 */
object MedianCut {
    class Result(val palette: IntArray, val indices: ByteArray)

    fun quantize(argb: IntArray, maxColors: Int): Result {
        require(maxColors in 1..256)
        val counts = HashMap<Int, Int>()
        for (p in argb) { val rgb = p and 0xFFFFFF; counts[rgb] = (counts[rgb] ?: 0) + 1 }
        val colors = counts.keys.toIntArray()

        var boxes = mutableListOf(colors)
        while (boxes.size < maxColors) {
            // Split the box whose widest channel spans the most, weighted by how many pixels it covers.
            val (i, box) = boxes.withIndex().filter { it.value.size > 1 }
                .maxByOrNull { (_, b) -> widest(b).second.toLong() * b.sumOf { counts.getValue(it) } } ?: break
            val (shift, _) = widest(box)
            val sorted = box.sortedBy { (it shr shift) and 0xFF }
            // Median by pixel count, so a big flat area (land) does not share a box with a thin road colour.
            val total = sorted.sumOf { counts.getValue(it) }
            var acc = 0
            var cut = 1
            for ((k, c) in sorted.withIndex()) { acc += counts.getValue(c); if (acc * 2 >= total) { cut = (k + 1).coerceIn(1, sorted.size - 1); break } }
            boxes = boxes.toMutableList().apply {
                removeAt(i)
                add(sorted.subList(0, cut).toIntArray())
                add(sorted.subList(cut, sorted.size).toIntArray())
            }
        }

        val palette = IntArray(boxes.size)
        val slot = HashMap<Int, Int>(colors.size * 2)
        boxes.forEachIndexed { bi, b ->
            var r = 0L; var g = 0L; var bl = 0L; var n = 0L
            for (c in b) {
                val w = counts.getValue(c).toLong()
                r += ((c shr 16) and 0xFF) * w; g += ((c shr 8) and 0xFF) * w; bl += (c and 0xFF) * w; n += w
                slot[c] = bi
            }
            palette[bi] = ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (bl / n).toInt()
        }
        return Result(palette, ByteArray(argb.size) { slot.getValue(argb[it] and 0xFFFFFF).toByte() })
    }

    /** Bit shift of the channel with the largest range in [box], and that range. */
    private fun widest(box: IntArray): Pair<Int, Int> {
        var best = 16 to -1
        for (shift in intArrayOf(16, 8, 0)) {
            var lo = 255; var hi = 0
            for (c in box) { val v = (c shr shift) and 0xFF; if (v < lo) lo = v; if (v > hi) hi = v }
            if (hi - lo > best.second) best = shift to (hi - lo)
        }
        return best
    }
}
