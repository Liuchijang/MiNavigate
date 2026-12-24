package com.minavigate.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodecTest {
    private fun roundTrip(msg: BandMessage) = assertEquals(msg, Codec.decode(Codec.encode(msg)))

    @Test
    fun objectMessagesRoundTrip() {
        roundTrip(Hello("0.1.0"))
        roundTrip(Hello("0.1.0", "vi", MapMode.NORMAL))
        roundTrip(Ping(7, 1_734_000_000_000))
        roundTrip(Probe(3, "x".repeat(100)))
        roundTrip(NavKey(17, Maneuver.RIGHT, 180, "Trần Phú", 4210, 1380))
        roundTrip(HelloAck("0.1.0", 1, 192, 490, listOf("tile", "vec")))
        roundTrip(Pong(7, 1_734_000_000_000))
        roundTrip(ProbeAck(3))
        roundTrip(Receipt("a.b.c", true, 38, listOf("a.b.c", "a.b.d")))
        roundTrip(BandLog("hello"))
        roundTrip(Haptic(4, 2, long = true))
        roundTrip(NavEnd)
    }

    @Test
    fun frameMessagesRoundTrip() {
        roundTrip(NavDelta(17, 165, 4195, 1376, mapOf("st" to "Lê Lợi", "m" to null)))
        roundTrip(Pos("i.1", 1_672_345, -987_654, 250, 42, 3, -27))
        roundTrip(ShowText)
        roundTrip(MapPatch(7, "i.1", -1200, 340, 49, 24, "iVBORw0KGgo="))
        roundTrip(DropTiles(listOf("i.1.a.-b", "i.1.a.c")))
        roundTrip(TileChunk("4l.x.y", 0, 3, "iVBORw0KGgo="))
    }

    @Test
    fun positionFrameIsCompact() {
        val text = Codec.encode(Pos("i.1", 1_672_345, 987_654, 250, 42))
        assertEquals("""[2,"i.1",1672345,987654,250,42,0,0,1700]""", text)
    }

    @Test
    fun outputIsAsciiSoLengthEqualsUtf8Bytes() {
        val text = Codec.encode(NavKey(1, Maneuver.LEFT, 50, "Đường Nguyễn Thị Minh Khai", 900, 300))
        assertTrue(text.all { it.code < 0x80 })
        assertEquals(text.length, text.toByteArray(Charsets.UTF_8).size)
    }

    @Test
    fun rejectsOversizedMessage() {
        assertFailsWith<MessageTooLargeException> { Codec.encode(Probe(1, "x".repeat(Protocol.MAX_MESSAGE_BYTES))) }
    }

    @Test
    fun fullTileChunkFitsBudget() {
        val text = Codec.encode(TileChunk("zz.zzzzz.zzzzz", 99, 99, "A".repeat(Protocol.TILE_CHUNK_CHARS)))
        assertTrue(text.length <= Protocol.MAX_MESSAGE_BYTES)
    }

    @Test
    fun lenientUnwrapsDataEnvelope() {
        assertEquals(Pong(1, 5), Codec.decodeLenient("""{"data":{"t":"po","s":1,"ts":5}}"""))
        assertEquals(Pong(1, 5), Codec.decodeLenient("""{"data":"{\"t\":\"po\",\"s\":1,\"ts\":5}"}"""))
        assertNull(Codec.decodeLenient("""{"data":42}"""))
    }

    @Test
    fun garbageDecodesToNull() {
        assertNull(Codec.decode("not json"))
        assertNull(Codec.decode("""{"t":"unknown"}"""))
        assertNull(Codec.decode("[99,1]"))
        assertNull(Codec.decode("""{"t":"nav"}"""))
    }

    @Test fun aWaySurvivesTheWireInSmallNumbers() {
        val way = Way(1234, 80, 40, 29, List(30) { Way.Point(54_321_000 + it * 9, 29_876_000 - it * 3, (350 + it) % 360) }, listOf(Way.Leg(0, "0.1"), Way.Leg(1500, "i.1")))
        assertEquals(way, Codec.decode(Codec.encode(way)))
        assertTrue(Codec.encode(way).length < 350, "${Codec.encode(way).length}")
    }
}
