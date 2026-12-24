package com.minavigate.nav

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Counts the message bytes the band has taken since it last restarted, and says when the map has to stop. The band
 * restarts by itself after 3-4.5 MB of messages and nothing but a restart resets that (2026-12-22, decisions.md).
 * What is left after the map stops is for turns and vibrations, which are tiny.
 */
class BandBudget(startBytes: Long = 0, private val save: (Long) -> Unit = {}) {
    private val _used = MutableStateFlow(startBytes)
    val used = _used.asStateFlow()

    private val _mapAllowed = MutableStateFlow(startBytes < MAP_LIMIT_BYTES)
    val mapAllowed = _mapAllowed.asStateFlow()

    private var savedAt = startBytes

    @Synchronized fun add(bytes: Int) {
        _used.value += bytes
        _mapAllowed.value = _used.value < MAP_LIMIT_BYTES
        // Not for every message: several go out each second.
        if (_used.value - savedAt >= SAVE_EVERY_BYTES || !_mapAllowed.value) store()
    }

    /** The band was restarted. We cannot see that ourselves: a closed band app looks the same from here. */
    @Synchronized fun reset() {
        _used.value = 0
        _mapAllowed.value = true
        store()
    }

    private fun store() {
        savedAt = _used.value
        save(savedAt)
    }

    /** Whether the map may show more than roads; the rest of the budget then lasts twice as far. */
    val detailed: Boolean get() = _used.value < DETAIL_LIMIT_BYTES

    companion object {
        const val DETAIL_LIMIT_BYTES = 1_500_000L
        /** The earliest restart measured was at about 3 MB. */
        const val MAP_LIMIT_BYTES = 2_500_000L
        /** What is lost each time the app is closed: at 20 KB the count fell 7-15 KB short per ride (2026-12-23). */
        const val SAVE_EVERY_BYTES = 4_000L
    }
}
