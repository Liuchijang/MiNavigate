package com.minavigate.miwear

// Minimal protobuf writer/reader, ported from BandNotes (MIT, MiWearProtobuf.swift). Enough for the
// handful of Xiaomi wear messages used here; avoids pulling in a protobuf runtime.

import java.io.ByteArrayOutputStream

class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun bytes(): ByteArray = out.toByteArray()

    private fun varint(v: Long) {
        var x = v
        while (x and 0x7FL.inv() != 0L) { out.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 }
        out.write(x.toInt())
    }

    private fun tag(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())

    fun uint(field: Int, value: Long) = apply { tag(field, 0); varint(value) }

    /** Xiaomi expects some fields as IEEE float (wire type 5); encoding them as varint breaks auth. */
    fun float(field: Int, value: Float) = apply {
        tag(field, 5)
        val b = value.toRawBits()
        for (i in 0 until 4) out.write(b ushr (8 * i) and 0xFF)
    }

    fun bytes(field: Int, value: ByteArray) = apply { tag(field, 2); varint(value.size.toLong()); out.write(value) }

    fun string(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))

    fun message(field: Int, build: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(build).bytes())
}

class ProtoField(val number: Int, val wire: Int, val varint: Long? = null, val bytes: ByteArray? = null, val fixed32: Int? = null)

object ProtoReader {
    /** Returns null for anything that is not well-formed protobuf; decryption probing relies on this. */
    fun parse(data: ByteArray): List<ProtoField>? {
        val fields = ArrayList<ProtoField>()
        var i = 0
        fun readVarint(): Long? {
            var result = 0L
            var shift = 0
            while (i < data.size) {
                val b = data[i++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift >= 64) return null
            }
            return null
        }
        while (i < data.size) {
            val tag = readVarint() ?: return null
            val num = (tag ushr 3).toInt()
            val wire = (tag and 7).toInt()
            if (num <= 0) return null
            when (wire) {
                0 -> fields += ProtoField(num, 0, varint = readVarint() ?: return null)
                1 -> { if (i + 8 > data.size) return null; i += 8; fields += ProtoField(num, 1) }
                2 -> {
                    val len = readVarint()?.toInt() ?: return null
                    if (len < 0 || i + len > data.size) return null
                    fields += ProtoField(num, 2, bytes = data.copyOfRange(i, i + len))
                    i += len
                }
                5 -> {
                    if (i + 4 > data.size) return null
                    var v = 0
                    for (k in 0 until 4) v = v or ((data[i + k].toInt() and 0xFF) shl (8 * k))
                    i += 4
                    fields += ProtoField(num, 5, fixed32 = v)
                }
                else -> return null
            }
        }
        return fields
    }
}

internal fun List<ProtoField>.bytesOf(n: Int) = firstOrNull { it.number == n }?.bytes
internal fun List<ProtoField>.varintOf(n: Int) = firstOrNull { it.number == n }?.varint
internal fun ByteArray.fields() = ProtoReader.parse(this)
