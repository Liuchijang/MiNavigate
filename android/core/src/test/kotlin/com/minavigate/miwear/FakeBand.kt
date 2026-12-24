package com.minavigate.miwear

import kotlinx.coroutines.channels.Channel as KChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.random.Random

/**
 * Plays the band side of the protocol from the documented behaviour, so the whole session can be
 * exercised on the JVM. Delivers bytes in random small pieces to stress frame reassembly.
 */
class FakeBand(
    private val authKey: ByteArray,
    override val kind: TransportKind = TransportKind.SPP,
    private val dropEveryNthFrame: Int = 0,
    private val replyToThirdParty: Boolean = true,
    private val opensSessions: Boolean = true,
    private val honoursUninstall: Boolean = true,
    /** What happens when the first package part arrives. */
    private val onPackage: OnPackage = OnPackage.TAKE,
) : MiWearTransport {
    /** HANG: no more answers, link gone after a while. CUT: link gone at once, as when HyperOS takes the band. */
    enum class OnPackage { TAKE, HANG, CUT }
    private var hungAt = 0L

    private val out = KChannel<ByteArray>(KChannel.UNLIMITED)
    override val incoming: Flow<ByteArray> = out.receiveAsFlow()
    private val reader = FrameReader()
    private val rnd = Random(42)
    private var seq = 0
    private var rxFrames = 0

    private var phoneNonce = ByteArray(0)
    private var watchNonce = ByteArray(0)
    private var keys: SessionKeys? = null
    var deviceTypeSeen = -1
    val installed = mutableListOf<String>()
    private var pendingPkg = ""
    private val parts = sortedMapOf<Int, ByteArray>()
    var launched = ""
    var phoneStatus = -1L
    val received = mutableListOf<ByteArray>()

    override suspend fun close() { out.close() }

    override suspend fun write(bytes: ByteArray) {
        if (bytes.size >= 3 && bytes[0] == 0xBA.toByte() && bytes[1] == 0xDC.toByte()) {
            // V1 version reply: version 2 => switch to the A5A5 protocol.
            send(byteArrayOf(0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(), 0, 0xC0.toByte(), 4, 0, 0, 0, 0, 2, 0xEF.toByte()))
            return
        }
        for (f in reader.feed(bytes)) handle(f)
    }

    private fun send(b: ByteArray) {
        var i = 0
        while (i < b.size) {
            val n = minOf(b.size - i, 1 + rnd.nextInt(9))
            out.trySend(b.copyOfRange(i, i + n))
            i += n
        }
    }

    private fun sendProto(proto: ByteArray, encrypted: Boolean) {
        val k = keys
        val payload = if (encrypted && k != null) MiWearCrypto.aesCtr(proto, k.decKey, k.decKey) else proto
        send(FrameCodec.data(seq, Channel.PROTOBUF, if (encrypted) Opcode.ENCRYPTED else Opcode.PLAIN, payload))
        seq = (seq + 1) and 0xFF
    }

    private fun handle(f: Frame) {
        when (f.type) {
            FrameType.SESSION_CONFIG -> if (opensSessions) {
                send(FrameCodec.ack(f.seq))
                send(FrameCodec.encode(FrameType.SESSION_CONFIG, 0, byteArrayOf(0x02, 0x03, 0x02, 0x00, 0x04, 0x00)))
            }
            FrameType.DATA -> {
                rxFrames++
                if (f.channel == Channel.MASS && onPackage == OnPackage.CUT) { out.close(); return }
                if (f.channel == Channel.MASS && onPackage == OnPackage.HANG) {
                    val now = System.nanoTime() / 1_000_000
                    if (hungAt == 0L) hungAt = now else if (now - hungAt > 300) out.close()
                    return
                }
                // Simulate a lost frame: no ack, the phone must retransmit.
                if (dropEveryNthFrame > 0 && rxFrames % dropEveryNthFrame == 0) return
                send(FrameCodec.ack(f.seq))
                when (f.channel) {
                    Channel.PROTOBUF -> onProto(f)
                    Channel.MASS -> onMass(f.payload)
                }
            }
            else -> {}
        }
    }

    private fun onProto(f: Frame) {
        val k = keys
        val pt = if (f.opcode == Opcode.ENCRYPTED && k != null) MiWearCrypto.aesCtr(f.payload, k.encKey, k.encKey) else f.payload
        val p = Packets.parse(pt) ?: return
        when (p.type to p.subtype) {
            1L to 26L -> {
                phoneNonce = p.fields.bytesOf(3)!!.fields()!!.bytesOf(30)!!.fields()!!.bytesOf(1)!!
                watchNonce = MiWearCrypto.randomBytes(16)
                val kk = MiWearCrypto.deriveSessionKeys(authKey, phoneNonce, watchNonce)
                keys = kk
                val hmac = MiWearCrypto.hmacSha256(kk.decKey, watchNonce + phoneNonce)
                sendProto(ProtoWriter().uint(1, 1).uint(2, 26).message(3) { message(31) { bytes(1, watchNonce); bytes(2, hmac) } }.bytes(), false)
            }
            1L to 27L -> {
                val s3 = p.fields.bytesOf(3)!!.fields()!!.bytesOf(32)!!.fields()!!
                val ok = s3.bytesOf(1)!!.contentEquals(MiWearCrypto.hmacSha256(keys!!.encKey, phoneNonce + watchNonce))
                val info = MiWearCrypto.ccmDecrypt(s3.bytesOf(2)!!, keys!!.encKey, keys!!.encNonce, 0)
                deviceTypeSeen = info?.fields()?.varintOf(1)?.toInt() ?: -1
                sendProto(ProtoWriter().uint(1, 1).uint(2, 27).message(3) { message(33) { uint(1, if (ok && info != null) 1 else 7) } }.bytes(), false)
            }
            2L to 2L -> sendProto(ProtoWriter().uint(1, 2).uint(2, 2).message(4) { string(1, "miwear.watch.n66gl"); string(2, "3.1.42") }.bytes(), true)
            20L to 0L -> if (replyToThirdParty) sendProto(appList(), true)
            20L to 1L -> {
                pendingPkg = p.fields.bytesOf(22)!!.fields()!!.bytesOf(2)!!.fields()!!.bytesOf(1)!!.toString(Charsets.UTF_8)
                sendProto(ProtoWriter().uint(1, 20).uint(2, 1).message(22) { message(3) { uint(1, 0) } }.bytes(), true)
            }
            20L to 3L -> if (honoursUninstall) {
                installed -= p.fields.bytesOf(22)!!.fields()!!.bytesOf(5)!!.fields()!!.bytesOf(1)!!.toString(Charsets.UTF_8)
            }
            20L to 4L -> {
                launched = p.fields.bytesOf(22)!!.fields()!!.bytesOf(6)!!.fields()!!.bytesOf(2)!!.toString(Charsets.UTF_8)
                // The opened app asks whether its phone side is there (20/6).
                sendProto(ProtoWriter().uint(1, 20).uint(2, 6).message(22) { message(5) { string(1, launched); bytes(2, ByteArray(20) { 7 }) } }.bytes(), true)
            }
            20L to 7L -> phoneStatus = p.fields.bytesOf(22)!!.fields()!!.bytesOf(8)!!.fields()!!.varintOf(2) ?: -1
            // Plays a quick app that answers each message with "echo:" + payload.
            20L to 8L -> {
                val m = p.fields.bytesOf(22)!!.fields()!!.bytesOf(9)!!.fields()!!
                val ref = m.bytesOf(1)!!
                val payload = m.bytesOf(2) ?: ByteArray(0)
                received += payload
                sendProto(ProtoWriter().uint(1, 20).uint(2, 9).message(22) { message(9) { bytes(1, ref); bytes(2, "echo:".toByteArray() + payload) } }.bytes(), true)
            }
            22L to 0L -> sendProto(ProtoWriter().uint(1, 22).uint(2, 0).message(24) { message(2) { uint(2, 0); uint(4, 0); uint(5, 2048) } }.bytes(), true)
        }
    }

    private fun appList() = ProtoWriter().uint(1, 20).uint(2, 0).message(22) {
        message(1) { installed.forEach { pkg -> message(1) { string(1, pkg); bytes(2, ByteArray(20) { 7 }); uint(3, 1); string(5, pkg) } } }
    }.bytes()

    private fun onMass(payload: ByteArray) {
        val total = (payload[0].toInt() and 0xFF) or ((payload[1].toInt() and 0xFF) shl 8)
        val idx = (payload[2].toInt() and 0xFF) or ((payload[3].toInt() and 0xFF) shl 8)
        parts[idx] = payload.copyOfRange(4, payload.size)
        if (parts.size < total) return
        val stream = parts.values.fold(ByteArray(0)) { a, b -> a + b }
        parts.clear()
        val md5 = stream.copyOfRange(2, 18)
        val size = (0 until 4).sumOf { (stream[18 + it].toInt() and 0xFF) shl (8 * it) }
        val file = stream.copyOfRange(22, stream.size - 4)
        val crc = (0 until 4).sumOf { (stream[stream.size - 4 + it].toLong() and 0xFF) shl (8 * it) }
        val ok = stream[1].toInt() == 0x40 && size == file.size && md5.contentEquals(MiWearCrypto.md5(file)) &&
            crc == MiWearCrypto.crc32(stream.copyOfRange(0, stream.size - 4)) && hasManifest(file)
        if (ok) installed += pendingPkg
        sendProto(ProtoWriter().uint(1, 20).uint(2, 2).message(22) { message(4) { uint(1, if (ok) 0 else 1); string(2, pendingPkg) } }.bytes(), true)
    }

    private fun hasManifest(rpk: ByteArray) = ZipInputStream(ByteArrayInputStream(rpk)).use { z ->
        generateSequence { z.nextEntry }.any { it.name == "manifest.json" }
    }
}
