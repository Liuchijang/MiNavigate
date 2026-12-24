package com.minavigate.app.lab

import android.os.SystemClock
import com.minavigate.app.BuildConfig
import com.minavigate.app.Language
import com.minavigate.app.link.BandLink
import com.minavigate.protocol.BandMessage
import com.minavigate.protocol.Codec
import com.minavigate.protocol.Hello
import com.minavigate.protocol.HelloAck
import com.minavigate.protocol.MapMode
import com.minavigate.protocol.Ping
import com.minavigate.protocol.Pong
import com.minavigate.protocol.Probe
import com.minavigate.protocol.ProbeAck
import com.minavigate.protocol.TileChunk
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Measures what the real band link can do: latency, throughput, and how much the band takes before it restarts. */
class LinkTests(
    private val link: BandLink,
    private val mode: StateFlow<MapMode>,
    /** Runs one named action at a time, and only with the band connected. */
    private val task: (String, suspend () -> Unit) -> Unit,
    private val log: (String) -> Unit,
) {
    fun hello() = task("Hello") {
        val t0 = SystemClock.elapsedRealtime()
        val ack = request<HelloAck>(Hello(BuildConfig.VERSION_NAME, Language.current.value.code, mode.value), 8_000) { true }
        if (ack == null) log("No HelloAck within 8 s (is the band app open?)")
        else log("hello: band app ${ack.appVersion}, protocol ${ack.protocol}, screen ${ack.width}x${ack.height}, caps=${ack.caps}, ${SystemClock.elapsedRealtime() - t0} ms")
    }

    fun ping() = task("Ping x20") {
        val rtts = ArrayList<Long>()
        repeat(20) { i ->
            val t0 = SystemClock.elapsedRealtime()
            if (request<Pong>(Ping(i, System.currentTimeMillis()), 5_000) { it.seq == i } != null) {
                rtts += SystemClock.elapsedRealtime() - t0
            }
        }
        if (rtts.isEmpty()) log("ping: 0/20 answered")
        else log("ping: ${rtts.size}/20 answered, rtt min ${rtts.min()} / avg ${rtts.average().roundToInt()} / max ${rtts.max()} ms")
    }

    fun throughput() = task("Throughput") {
        for (size in listOf(256, 1024, 2048, 3800)) {
            val n = 10
            val acked = HashSet<Int>()
            coroutineScope {
                val counter = launch(start = CoroutineStart.UNDISPATCHED) {
                    link.incoming.filterIsInstance<ProbeAck>().collect { acked += it.seq }
                }
                val t0 = SystemClock.elapsedRealtime()
                var sent = 0
                for (i in 0 until n) {
                    val probe = Probe(size * 100 + i, "")
                    val pad = size - Codec.encode(probe).length
                    if (link.send(probe.copy(padding = "x".repeat(pad.coerceAtLeast(0)))).isSuccess) sent++
                }
                val sendMs = SystemClock.elapsedRealtime() - t0
                withTimeoutOrNull(10_000) { while (acked.size < sent) delay(20) }
                val totalMs = SystemClock.elapsedRealtime() - t0
                counter.cancel()
                val bps = if (totalMs > 0) acked.size * size * 1000L / totalMs else 0
                log("throughput ${size}B x$n: sent $sent, acked ${acked.size}, send ${sendMs} ms, total ${totalMs} ms, ~${bps} B/s")
            }
        }
    }

    /**
     * Debug: [count] messages of [size] bytes without any file or picture, to find what makes the band restart
     * (decisions.md, 2026-12-22). With [reply] each waits for the band's answer; without, the band gets the same half
     * of a tile over and over, which it ignores, and only every 25th message is a ping.
     */
    fun probeSoak(count: Int, size: Int, reply: Boolean) = task("Probe soak") {
        var sent = 0
        var answered = 0
        var failed = 0
        val t0 = SystemClock.elapsedRealtime()
        fun line(what: String) = log("probe soak $what: $sent sent of $size B = ${sent.toLong() * size / 1000} KB, $answered answers, ${(SystemClock.elapsedRealtime() - t0) / 1000} s")
        fun padding(empty: BandMessage) = "x".repeat((size - Codec.encode(empty).length).coerceAtLeast(0))
        while (sent < count && failed < 20) {
            val seq = 1_000_000 + sent++
            val ok = when {
                reply -> request<ProbeAck>(Probe(seq, padding(Probe(seq, ""))), 3_000) { it.seq == seq } != null
                sent % 25 == 0 && link.name != "Mi Fitness" -> request<Pong>(Ping(seq, 0), 3_000) { it.seq == seq } != null
                // Through Mi Fitness the band cannot answer; that it took the message is all there is to know.
                else -> if (link.send(TileChunk(SOAK_TILE, 0, 2, padding(TileChunk(SOAK_TILE, 0, 2, "")))).isSuccess) null else false
            }
            if (ok == true) { answered++; failed = 0 } else if (ok == false) failed++
            if (sent % 100 == 0) line("at")
        }
        line("done")
    }

    private suspend inline fun <reified T : BandMessage> request(msg: BandMessage, timeoutMs: Long, crossinline match: (T) -> Boolean): T? =
        coroutineScope {
            // Subscribe before sending so a fast reply cannot slip past.
            val waiter = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(timeoutMs) { link.incoming.filterIsInstance<T>().first { match(it) } }
            }
            val r = link.send(msg)
            if (r.isFailure) {
                waiter.cancel()
                log("send failed: ${r.exceptionOrNull()?.message}")
                null
            } else waiter.await()
        }

    private companion object {
        const val SOAK_TILE = "0.0.soak.0"
    }
}
