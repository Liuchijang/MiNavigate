package com.minavigate.protocol

/**
 * Stands in for a band that cannot answer. Through Mi Fitness messages reach the band app but its replies do not come back
 * (2026-12-23), and the map waits for a receipt per tile. Mi Fitness confirms a message once the band's Bluetooth stack has
 * taken it, so the receipts are written here from what was sent, keeping the same books as the band app does.
 */
class SilentBand(private val caps: List<String>) {
    private val parts = HashMap<String, Int>()
    private val kept = LinkedHashSet<String>()

    /** The band app may have restarted and lost its tiles; sending one it still has costs little. */
    @Synchronized fun restart() { parts.clear(); kept.clear() }

    /** What the band app would answer to [m], now that it was delivered; null when it stays silent. */
    @Synchronized fun answer(m: BandMessage): BandMessage? = when (m) {
        is Hello -> HelloAck("unheard", Protocol.VERSION, 192, 490, caps)
        is DropTiles -> { kept -= m.ids.toSet(); null }
        is TileChunk -> {
            val got = (parts[m.id] ?: 0) + 1
            if (got < m.count) { parts[m.id] = got; null }
            else {
                parts -= m.id
                kept += m.id
                if (kept.size > MAX_TILES) kept -= kept.first()
                Receipt(m.id, true, -1, kept.toList())
            }
        }
        is MapPatch -> Receipt(m.receiptId, true, -1, kept.toList())
        else -> null
    }

    private companion object {
        /** MAX_TILES in index.ux. */
        const val MAX_TILES = 38
    }
}
