package com.minavigate.app.link

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.minavigate.app.RideLog
import com.minavigate.app.install.SppTransport
import com.minavigate.app.install.startBandSession
import com.minavigate.app.tr
import com.minavigate.install.BandCredentials
import com.minavigate.miwear.MiWearException
import com.minavigate.miwear.MiWearLinkLostException
import com.minavigate.miwear.MiWearSession
import com.minavigate.miwear.RpkRef
import com.minavigate.protocol.BandMessage
import com.minavigate.protocol.Codec
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Talks to the band app without Mi Fitness, the way BandNotes (MIT) does: our own miwear session with the band's
 * key, messages as ThirdPartyApp 20/8 and replies as 20/9. Needed because Mi Fitness returns no nodes to us
 * (2026-12-21, see decisions.md).
 *
 * HyperOS's mi_connect_service takes the SPP channel back after 2, 4, 8 and then every 60 s; each time we
 * re-take it at once, so a send during that gap waits for the next session instead of failing.
 */
@SuppressLint("MissingPermission") // The UI asks for BLUETOOTH_CONNECT before Connect; a SecurityException is reported.
class DirectBandLink(
    context: Context,
    private val credentials: () -> BandCredentials?,
    private val log: (String) -> Unit,
    /** Size of every message handed to the band, also of one that may have been lost on the way. */
    private val onSent: (Int) -> Unit = {},
) : BandLink {
    private val app = context.applicationContext
    override val name = "Direct (SPP)"
    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    override val state = _state.asStateFlow()
    private val _incoming = MutableSharedFlow<BandMessage>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val incoming = _incoming.asSharedFlow()

    private class Live(val session: MiWearSession, val ref: RpkRef, val transport: SppTransport)
    private val live = MutableStateFlow<Live?>(null)
    private val sendLock = Mutex()
    private var scope: CoroutineScope? = null
    private var job: Job? = null

    /** Retakes since start(), so the cost of fighting HyperOS can be measured. */
    @Volatile var retakes = 0
        private set

    /** versionCode of our app each time a session lists the band's apps; null when it is not installed. */
    @Volatile var onBandApp: (Long?) -> Unit = {}

    @Volatile private var holdOffMs = 0L

    /** Debug: loses the channel the way HyperOS takes it, for at least [downMs], to replay a recorded ride. */
    suspend fun dropForTest(downMs: Long) {
        val l = live.value ?: return
        holdOffMs = downMs
        l.transport.close()
    }

    private val exclusiveLock = Mutex()

    /** Lends the band's only SPP channel to [block]: the link is stopped meanwhile and resumed if it was in use. */
    suspend fun <T> exclusive(block: suspend () -> T): T {
        exclusiveLock.withLock {
            val resume = job?.isActive == true
            if (resume) stopSession()
            try {
                return block()
            } finally {
                // In its own scope so a cancelled action still gives navigation its link back; waits for this lock.
                if (resume) CoroutineScope(Dispatchers.IO).launch { start() }
            }
        }
    }

    override suspend fun start() {
        exclusiveLock.withLock { launchSupervisor() } ?: return
        // Return once the first session is up (or has clearly failed) so callers can send right away.
        withTimeoutOrNull(30_000) { state.first { it is LinkState.Ready || it is LinkState.Failed } }
    }

    private fun launchSupervisor(): Unit? {
        if (job?.isActive == true) return null
        val creds = credentials() ?: return null.also { fail(tr("Import the band key first", "Hãy nhập khoá đồng hồ trước")) }
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
        retakes = 0
        _state.value = LinkState.Connecting(tr("Connecting to band", "Đang kết nối đồng hồ"))
        job = s.launch { supervise(creds) }
        return Unit
    }

    override suspend fun stop() = exclusiveLock.withLock { stopSession() }

    private suspend fun stopSession() {
        live.value?.let { l -> runCatching { withTimeout(1_000) { l.session.closeInterconnect(l.ref) } } }
        job?.cancelAndJoin()
        scope?.cancel()
        live.value = null
        _state.value = LinkState.Idle
    }

    override suspend fun send(msg: BandMessage): Result<Unit> = sendLock.withLock {
        val bytes = runCatching { Codec.encode(msg).toByteArray(Charsets.UTF_8) }.getOrElse { return Result.failure(it) }
        // One retry covers a send that lands exactly on a HyperOS takeover.
        repeat(2) {
            val l = withTimeoutOrNull(SEND_WAIT_MS) { live.first { it != null } }
                ?: return Result.failure(IllegalStateException("Band link is down"))
            try {
                onSent(bytes.size)
                l.session.sendToApp(l.ref, bytes)
                return Result.success(Unit)
            } catch (e: MiWearLinkLostException) {
                if (live.value === l) live.value = null
            } catch (e: Exception) {
                return Result.failure(e)
            }
        }
        Result.failure(IllegalStateException("Band link dropped twice while sending"))
    }

    private suspend fun supervise(creds: BandCredentials) {
        var failuresInARow = 0
        // Known after the first session; re-takes then skip the 20/0 app list.
        var bandRef: RpkRef? = null
        while (scope?.isActive == true) {
            val device = runCatching { SppTransport.bondedBands(app).firstOrNull() }.getOrElse {
                return fail(if (it is SecurityException) tr("Bluetooth permission missing", "Thiếu quyền Bluetooth") else "Bluetooth error: ${it.message}")
            }
            if (device == null) {
                // The list is also empty while Bluetooth is off; mid-ride that ended the link for good (2026-12-23).
                if (bandRef == null) return fail(tr("No bonded Xiaomi band found", "Không thấy đồng hồ Xiaomi đã ghép đôi"))
                delay(MAX_BACKOFF_MS)
                continue
            }
            val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            var session: MiWearSession? = null
            val t0 = SystemClock.elapsedRealtime()
            try {
                _state.value = LinkState.Connecting(if (retakes == 0) tr("Connecting to ${device.name}", "Đang kết nối ${device.name}") else tr("Re-taking band ($retakes)", "Đang kết nối lại ($retakes)"))
                val transport = SppTransport.open(app, device, sessionScope)
                val dialMs = SystemClock.elapsedRealtime() - t0
                session = startBandSession(transport, creds, sessionScope, log)
                withTimeout(10_000) { session.connect(withApps = false) }
                val known = bandRef ?: withTimeout(8_000) { session.listApps() }.firstOrNull { it.packageName == BAND_APP }
                    .also { onBandApp(it?.versionCode) }?.ref
                    ?: return fail(tr("MiNavigate is not on the band yet. Install it in Settings.", "Đồng hồ chưa có MiNavigate. Hãy cài trong Cài đặt."))
                val ref = withTimeout(8_000) { session.openInterconnect(BAND_APP, known) }.also { bandRef = it }
                sessionScope.launch {
                    session.appMessages.collect { (from, payload) ->
                        if (from.packageName != BAND_APP) return@collect
                        val text = String(payload, Charsets.UTF_8)
                        val m = Codec.decodeLenient(text)
                        if (m == null) Log.w(TAG, "Unparsed message from band: ${text.take(200)}") else _incoming.tryEmit(m)
                    }
                }
                live.value = Live(session, ref, transport)
                log("Session up in ${SystemClock.elapsedRealtime() - t0} ms, dial $dialMs ms (retake $retakes)")
                failuresInARow = 0
                _state.value = LinkState.Ready("${device.name} · direct")
                val reason = session.awaitLinkLost()
                live.value = null
                retakes++
                _state.value = LinkState.Connecting(tr("Re-taking band ($retakes)", "Đang kết nối lại ($retakes)"))
                log("Direct link lost ($reason); re-taking")
                if (holdOffMs > 0) { delay(holdOffMs); holdOffMs = 0 }
            } catch (e: MiWearLinkLostException) {
                live.value = null
                failuresInARow++
                log("Direct connect: ${e.message}")
            } catch (e: IOException) {
                failuresInARow++
                log("Direct connect failed: ${e.message}")
            } catch (e: TimeoutCancellationException) {
                failuresInARow++
                log("Direct connect timed out")
            } catch (e: SecurityException) {
                return fail(tr("Bluetooth permission missing", "Thiếu quyền Bluetooth"))
            } catch (e: MiWearException) {
                // Refusals (wrong key, app not installed) will not fix themselves by retrying.
                return fail(e.message ?: "Band refused the session")
            } finally {
                live.value = null
                session?.close()
                sessionScope.cancel()
            }
            // Once a session has worked the band is ours to win back, so mid-route we never give up.
            if (bandRef == null && failuresInARow >= MAX_FAILURES) return fail(tr("Could not reach the band ($failuresInARow attempts). Keep it close and retry.", "Không kết nối được đồng hồ ($failuresInARow lần). Để đồng hồ gần điện thoại rồi thử lại."))
            // Re-taking quickly is the point; back off a little only when connects themselves fail.
            delay(if (failuresInARow == 0) 50L else (500L * failuresInARow).coerceAtMost(MAX_BACKOFF_MS))
        }
    }

    private fun fail(reason: String) {
        RideLog.w(TAG, reason)
        _state.value = LinkState.Failed(reason)
    }

    companion object {
        private const val TAG = "DirectBandLink"
        /** Must equal the band app's package (band/src/manifest.json). */
        const val BAND_APP = "com.minavigate.app"
        private const val MAX_FAILURES = 8
        private const val MAX_BACKOFF_MS = 5_000L
        private const val SEND_WAIT_MS = 5_000L
    }
}
