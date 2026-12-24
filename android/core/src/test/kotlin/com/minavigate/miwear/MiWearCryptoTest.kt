package com.minavigate.miwear

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun h(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

/** Expected values generated independently with Python's `cryptography` (AESCCM / AES-CTR / HMAC). */
class MiWearCryptoTest {
    private val key = ByteArray(16) { it.toByte() }
    private val pt = "hello miwear protocol!".toByteArray()

    @Test
    fun crcCheckValues() {
        assertEquals(0xBB3D, MiWearCrypto.crc16Arc("123456789".toByteArray()))
        assertEquals(0xCBF43926L, MiWearCrypto.crc32("123456789".toByteArray()))
    }

    @Test
    fun ccmMatchesReference() {
        val ct = MiWearCrypto.ccmEncrypt(pt, key, h("aabbccdd"), 5)
        assertContentEquals(h("fb023be1160340246ecc4dd0a383fba5d8eb1faff33c24c7ea35"), ct)
        assertContentEquals(pt, MiWearCrypto.ccmDecrypt(ct, key, h("aabbccdd"), 5))
    }

    @Test
    fun ccmRejectsTamperingAndWrongCounter() {
        val ct = MiWearCrypto.ccmEncrypt(pt, key, h("aabbccdd"), 5)
        assertNull(MiWearCrypto.ccmDecrypt(ct.copyOf().also { it[3] = (it[3] + 1).toByte() }, key, h("aabbccdd"), 5))
        assertNull(MiWearCrypto.ccmDecrypt(ct, key, h("aabbccdd"), 6))
    }

    @Test
    fun ctrWithIvEqualKeyMatchesReference() {
        assertContentEquals(h("62f167d92e4e9d2c86a6f52ae6239835760c8ffb0a39"), MiWearCrypto.aesCtr(pt, key, key))
    }

    @Test
    fun hkdfMatchesReference() {
        val k = MiWearCrypto.deriveSessionKeys(ByteArray(16) { 0x11 }, ByteArray(16) { 0x22 }, ByteArray(16) { 0x33 })
        val okm = h("17ec07aff31e1fb42eb0a8930a64494b2d4e8798e486733127812cc83da9da581de3d522a82e04ce")
        assertContentEquals(okm.copyOfRange(0, 16), k.decKey)
        assertContentEquals(okm.copyOfRange(16, 32), k.encKey)
        assertContentEquals(okm.copyOfRange(32, 36), k.decNonce)
        assertContentEquals(okm.copyOfRange(36, 40), k.encNonce)
    }

    @Test
    fun frameRoundTripWithGarbageAndSplitDelivery() {
        val f1 = FrameCodec.data(7, Channel.PROTOBUF, Opcode.PLAIN, byteArrayOf(1, 2, 3))
        val f2 = FrameCodec.ack(7)
        val stream = byteArrayOf(0x00, 0x11) + f1 + byteArrayOf(0xA5.toByte()) + f2
        val r = FrameReader()
        val out = stream.toList().chunked(3).flatMap { r.feed(it.toByteArray()) }
        assertEquals(listOf(FrameType.DATA, FrameType.ACK), out.map { it.type })
        assertContentEquals(byteArrayOf(1, 2, 3), out[0].payload)
    }

    @Test
    fun badCrcFrameIsSkipped() {
        val bad = FrameCodec.data(1, 1, 1, byteArrayOf(9, 9)).also { it[6] = (it[6] + 1).toByte() }
        val good = FrameCodec.ack(2)
        assertEquals(listOf(2), FrameReader().feed(bad + good).map { it.seq })
    }

    @Test
    fun v1VersionReplyIsFound() {
        val reply = byteArrayOf(0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(), 0, 0xC0.toByte(), 4, 0, 0, 0, 0, 2, 0xEF.toByte())
        assertEquals(2, FrameCodec.findV1Version(byteArrayOf(0x55) + reply))
    }

    @Test
    fun protoFloatUsesWireType5() {
        val f = ProtoReader.parse(Packets.authDeviceInfo(0, 34f, "X", "VN"))!!
        assertEquals(0L, f.first { it.number == 1 }.varint, "device type 0 must still be serialized")
        val api = f.first { it.number == 2 }
        assertEquals(5, api.wire)
        assertEquals(34f, Float.fromBits(api.fixed32!!))
    }

    @Test
    fun massStreamLayoutAndFragments() {
        val file = ByteArray(5000) { (it * 7).toByte() }
        val md5 = MiWearCrypto.md5(file)
        val s = RpkInstall.buildStream(file, md5)
        assertEquals(2 + 16 + 4 + 5000 + 4, s.size)
        assertEquals(0x40, s[1].toInt())
        val parts = RpkInstall.fragment(s, 2044)
        assertEquals(3, parts.size)
        parts.forEachIndexed { i, p ->
            assertEquals(3, (p[0].toInt() and 0xFF) or ((p[1].toInt() and 0xFF) shl 8))
            assertEquals(i + 1, (p[2].toInt() and 0xFF) or ((p[3].toInt() and 0xFF) shl 8))
        }
        assertContentEquals(s, parts.flatMap { it.drop(4) }.toByteArray())
    }
}
