package com.minavigate.miwear

// Frame codec ported from BandNotes (MIT, MiWearFrameCodec.swift); resync drops 1 byte, not 2,
// so a stray 0xA5 right before a real frame cannot swallow its magic. The SPP version probe and the
// session-config values follow Gadgetbridge's documented behaviour for Band 9 (SPP "V2").

enum class FrameType(val code: Int) {
    NACK(0), ACK(1), SESSION_CONFIG(2), DATA(3);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

object Channel {
    const val PROTOBUF = 1
    const val MASS = 2
}

object Opcode {
    const val PLAIN = 1
    const val ENCRYPTED = 2
}

class Frame(val type: FrameType, val seq: Int, val body: ByteArray) {
    val channel get() = if (type == FrameType.DATA && body.size >= 2) body[0].toInt() and 0x0F else -1
    val opcode get() = if (type == FrameType.DATA && body.size >= 2) body[1].toInt() and 0xFF else -1
    val payload get() = if (type == FrameType.DATA && body.size >= 2) body.copyOfRange(2, body.size) else ByteArray(0)
    override fun toString() = "Frame($type seq=$seq ${body.size}B)"
}

object FrameCodec {
    const val MAX_BODY = 0xFC00

    fun encode(type: FrameType, seq: Int, body: ByteArray): ByteArray {
        val crc = if (body.isEmpty()) 0 else MiWearCrypto.crc16Arc(body)
        val out = ByteArray(8 + body.size)
        out[0] = 0xA5.toByte(); out[1] = 0xA5.toByte()
        out[2] = type.code.toByte(); out[3] = seq.toByte()
        out[4] = body.size.toByte(); out[5] = (body.size ushr 8).toByte()
        out[6] = crc.toByte(); out[7] = (crc ushr 8).toByte()
        body.copyInto(out, 8)
        return out
    }

    fun ack(seq: Int) = encode(FrameType.ACK, seq, ByteArray(0))

    fun data(seq: Int, channel: Int, opcode: Int, payload: ByteArray) =
        encode(FrameType.DATA, seq, byteArrayOf(channel.toByte(), opcode.toByte()) + payload)

    /**
     * START_REQ with TLVs (key, len u16 LE, value). Values are the ones the official app sends over
     * SPP (version 1.0.0, max frame 64512, window 32, timeout 10 s).
     */
    val sessionStartRequest: ByteArray = byteArrayOf(
        0x01,
        0x01, 0x03, 0x00, 0x01, 0x00, 0x00,
        0x02, 0x02, 0x00, 0x00, 0xFC.toByte(),
        0x03, 0x02, 0x00, 0x20, 0x00,
        0x04, 0x02, 0x00, 0x10, 0x27,
    )

    /** Old ("V1") version request; a reply whose first payload byte is >= 2 means the band speaks V2. */
    val v1VersionRequest: ByteArray = byteArrayOf(
        0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(), 0x00, 0xC0.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00, 0xEF.toByte(),
    )

    /** Finds a V1 frame in [buf] and returns its payload's first byte (the protocol version), or null. */
    fun findV1Version(buf: ByteArray): Int? {
        for (i in 0..buf.size - 11) {
            if (buf[i] == 0xBA.toByte() && buf[i + 1] == 0xDC.toByte() && buf[i + 2] == 0xFE.toByte()) {
                val len = (buf[i + 5].toInt() and 0xFF) or ((buf[i + 6].toInt() and 0xFF) shl 8)
                val payloadLen = len - 3
                if (payloadLen >= 1 && i + 10 + payloadLen < buf.size) return buf[i + 10].toInt() and 0xFF
            }
        }
        return null
    }
}

/** Reassembles A5A5 frames from an arbitrary byte stream; resynchronises on bad CRC or garbage. */
class FrameReader {
    private var buf = ByteArray(0)

    fun reset() { buf = ByteArray(0) }

    fun feed(bytes: ByteArray): List<Frame> {
        buf += bytes
        val out = ArrayList<Frame>()
        while (buf.size >= 8) {
            val m = indexOfMagic()
            if (m < 0) {
                buf = if (buf.last() == 0xA5.toByte()) byteArrayOf(0xA5.toByte()) else ByteArray(0)
                break
            }
            if (m > 0) buf = buf.copyOfRange(m, buf.size)
            if (buf.size < 8) break
            val type = FrameType.of(buf[2].toInt() and 0x0F)
            val seq = buf[3].toInt() and 0xFF
            val len = (buf[4].toInt() and 0xFF) or ((buf[5].toInt() and 0xFF) shl 8)
            val crc = (buf[6].toInt() and 0xFF) or ((buf[7].toInt() and 0xFF) shl 8)
            if (type == null || len > FrameCodec.MAX_BODY) { buf = buf.copyOfRange(1, buf.size); continue }
            if (buf.size < 8 + len) break
            val body = buf.copyOfRange(8, 8 + len)
            if (len > 0 && MiWearCrypto.crc16Arc(body) != crc) { buf = buf.copyOfRange(1, buf.size); continue }
            buf = buf.copyOfRange(8 + len, buf.size)
            out += Frame(type, seq, body)
        }
        return out
    }

    private fun indexOfMagic(): Int {
        for (i in 0 until buf.size - 1) if (buf[i] == 0xA5.toByte() && buf[i + 1] == 0xA5.toByte()) return i
        return -1
    }
}
