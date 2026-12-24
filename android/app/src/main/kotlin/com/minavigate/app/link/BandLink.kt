package com.minavigate.app.link

import com.minavigate.protocol.BandMessage
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface LinkState {
    data object Idle : LinkState
    data class Connecting(val step: String) : LinkState
    data class Ready(val nodeName: String) : LinkState
    data class Failed(val reason: String) : LinkState
}

interface BandLink {
    val name: String
    val state: StateFlow<LinkState>
    val incoming: SharedFlow<BandMessage>

    /** Discovers the band, obtains permission and registers the listener. Safe to call repeatedly. */
    suspend fun start()

    suspend fun stop()

    /**
     * Sends one message and suspends until the transport accepted it. Sends are serialised so
     * chunk order is preserved and throughput numbers reflect the real link.
     */
    suspend fun send(msg: BandMessage): Result<Unit>
}
