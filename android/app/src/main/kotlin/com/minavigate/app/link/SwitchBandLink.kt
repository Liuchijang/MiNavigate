package com.minavigate.app.link

import android.os.SystemClock
import com.minavigate.protocol.BandMessage
import com.minavigate.protocol.Codec
import java.util.TreeMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One link for the app over two ways to the band: through Mi Fitness when [viaMiFitness] says so and it works, else directly. */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchBandLink(
    private val direct: DirectBandLink,
    private val mi: XmsBandLink,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val viaMiFitness: () -> Boolean,
) : BandLink {
    private val active = MutableStateFlow<BandLink>(direct)
    override val name get() = active.value.name
    override val state = active.flatMapLatest { it.state }.stateIn(scope, SharingStarted.Eagerly, LinkState.Idle)
    override val incoming = merge(direct.incoming, mi.incoming).shareIn(scope, SharingStarted.Eagerly)

    private val lock = Mutex()
    private var watch: Job? = null

    override suspend fun start(): Unit = lock.withLock {
        if (viaMiFitness()) {
            // Already on our own channel because Mi Fitness gave up on this ride: stay there.
            if (active.value === direct && direct.state.value is LinkState.Ready) return
            direct.stop()
            active.value = mi
            mi.start()
            val s = mi.state.value
            if (s is LinkState.Ready) { watchMiFitness(); return }
            log("Mi Fitness link not usable (${(s as? LinkState.Failed)?.reason ?: "no answer"}); connecting directly")
        }
        useDirect()
    }

    private suspend fun useDirect() {
        mi.stop()
        active.value = direct
        direct.start()
    }

    /** Mi Fitness can be killed or lose the band in the middle of a ride; our own channel then takes over until it ends. */
    private fun watchMiFitness() {
        watch?.cancel()
        watch = scope.launch {
            mi.state.collectLatest { s ->
                if (s is LinkState.Ready) return@collectLatest
                delay(GIVE_UP_MS)
                log("Mi Fitness link away for ${GIVE_UP_MS / 1000} s; connecting directly")
                // In its own coroutine: stopping the link changes the state this one is listening to.
                scope.launch { lock.withLock { if (active.value === mi) useDirect() } }
                watch?.cancel()
            }
        }
    }

    override suspend fun stop() {
        watch?.cancel()
        lock.withLock { mi.stop(); direct.stop() }
    }

    private companion object {
        /** HyperOS had the band back 8 s after it was lost (2026-12-23). */
        const val GIVE_UP_MS = 20_000L
    }

    override suspend fun send(msg: BandMessage) = active.value.send(msg).onSuccess { tally.sent(msg) }

    /** What the bytes go to, once a minute in the ride log: they are what makes the band restart. */
    private val tally = object {
        private val kinds = TreeMap<String, IntArray>()
        private var since = 0L
        @Synchronized fun sent(msg: BandMessage) {
            val now = SystemClock.elapsedRealtime()
            if (kinds.isEmpty()) since = now
            kinds.getOrPut(msg.javaClass.simpleName) { IntArray(2) }.let { it[0]++; it[1] += Codec.encode(msg).length }
            if (now - since < 60_000) return
            log("sent in ${(now - since) / 1000} s: " + kinds.entries.joinToString { (k, v) -> "$k x${v[0]} ${v[1]} B" })
            kinds.clear()
        }
    }
}
