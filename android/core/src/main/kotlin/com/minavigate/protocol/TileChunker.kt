package com.minavigate.protocol

import java.util.Base64

object TileChunker {
    fun split(id: String, bytes: ByteArray, chunkChars: Int = Protocol.TILE_CHUNK_CHARS): List<TileChunk> {
        val b64 = Base64.getEncoder().encodeToString(bytes)
        val parts = b64.chunked(chunkChars)
        return parts.mapIndexed { i, part -> TileChunk(id, i, parts.size, part) }
    }
}

/** Phone-side mirror of the band's reassembly; used in tests and by the loopback fake band. */
class TileAssembler {
    private val pending = HashMap<String, Array<String?>>()

    /** Returns the full image once every chunk of [chunk.id] has arrived, else null. */
    fun accept(chunk: TileChunk): ByteArray? {
        val parts = pending.getOrPut(chunk.id) { arrayOfNulls(chunk.count) }
        if (chunk.index !in parts.indices) return null
        parts[chunk.index] = chunk.data
        if (parts.any { it == null }) return null
        pending.remove(chunk.id)
        return Base64.getDecoder().decode(parts.joinToString(""))
    }
}
