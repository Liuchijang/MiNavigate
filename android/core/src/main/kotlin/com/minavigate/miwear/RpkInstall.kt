package com.minavigate.miwear

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class RpkMeta(val packageName: String, val name: String, val versionCode: Long, val hasCertificate: Boolean)

object RpkInstall {
    /** Reads manifest.json from the .rpk (a zip). The band silently ignores versionCode 0. */
    fun meta(rpk: ByteArray): RpkMeta? {
        var manifest: ByteArray? = null
        var cert = false
        ZipInputStream(ByteArrayInputStream(rpk)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                when (e.name.lowercase()) {
                    "manifest.json" -> manifest = z.readBytes()
                    "meta-inf/cert" -> cert = true
                }
            }
        }
        val json = runCatching { Json.parseToJsonElement(manifest?.toString(Charsets.UTF_8) ?: return null) as? JsonObject }
            .getOrNull() ?: return null
        val pkg = json["package"]?.jsonPrimitive?.content ?: return null
        val vc = json["versionCode"]?.jsonPrimitive?.let { it.intOrNull?.toLong() ?: it.content.toLongOrNull() } ?: 1
        return RpkMeta(pkg, json["name"]?.jsonPrimitive?.content ?: pkg, vc.coerceAtLeast(1), cert)
    }

    /**
     * Upload stream, sent as ONE block: 00 | type | md5(16) | size(u32 LE) | file[resume..] | crc32(u32 LE).
     * Splitting the file into several blocks makes the band fail the MD5/length check.
     */
    fun buildStream(file: ByteArray, md5: ByteArray, resume: Int = 0, type: Long = Packets.UPLOAD_TYPE_RPK): ByteArray {
        val slice = if (resume in 1 until file.size) file.copyOfRange(resume, file.size) else file
        val head = ByteArray(22)
        head[0] = 0x00; head[1] = type.toByte()
        md5.copyInto(head, 2)
        val size = file.size
        for (i in 0 until 4) head[18 + i] = (size ushr (8 * i)).toByte()
        val body = head + slice
        val crc = MiWearCrypto.crc32(body)
        return body + ByteArray(4) { (crc ushr (8 * it)).toByte() }
    }

    /** Splits [stream] into parts prefixed with total(u16 LE) and a 1-based index(u16 LE). */
    fun fragment(stream: ByteArray, partSize: Int): List<ByteArray> {
        val step = partSize.coerceAtLeast(64)
        val total = (stream.size + step - 1) / step
        return List(total) { i ->
            val from = i * step
            val to = minOf(from + step, stream.size)
            val idx = i + 1
            byteArrayOf(total.toByte(), (total ushr 8).toByte(), idx.toByte(), (idx ushr 8).toByte()) + stream.copyOfRange(from, to)
        }
    }
}
