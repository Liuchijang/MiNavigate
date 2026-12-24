package com.minavigate.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SilentBandTest {
    private val band = SilentBand(listOf("tile", "patch"))
    private fun tile(id: String, i: Int = 0, n: Int = 1) = band.answer(TileChunk(id, i, n, "x"))

    @Test fun aTileCountsOnceAllItsPartsWereDelivered() {
        assertNull(tile("1.1.0.0", 0, 2))
        assertEquals(listOf("1.1.0.0"), assertIs<Receipt>(tile("1.1.0.0", 1, 2)).kept)
    }

    @Test fun keepsTheBandsBooks() {
        tile("a"); tile("b")
        assertNull(band.answer(DropTiles(listOf("a"))))
        assertEquals(listOf("b", "c"), assertIs<Receipt>(tile("c")).kept)
        repeat(40) { tile("t$it") }
        assertEquals(38, assertIs<Receipt>(tile("t39")).kept.size)
        band.restart()
        assertEquals(listOf("d"), assertIs<Receipt>(tile("d")).kept)
    }

    @Test fun answersHelloAndPatchesOnly() {
        assertEquals(listOf("tile", "patch"), assertIs<HelloAck>(band.answer(Hello("1"))).caps)
        val patch = MapPatch(7, "1.1", 0, 0, 1, 1, "x")
        assertEquals(patch.receiptId, assertIs<Receipt>(band.answer(patch)).id)
        assertNull(band.answer(NavEnd))
    }
}
