package com.minavigate.app.link

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.minavigate.app.RideLog
import com.minavigate.app.tr
import com.minavigate.protocol.BandMessage
import com.minavigate.protocol.Codec
import com.minavigate.protocol.SilentBand
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.exception.DeviceDisconnectedException
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import com.xiaomi.xms.wearable.node.DataItem
import com.xiaomi.xms.wearable.tasks.Task
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Talks to the band app through Mi Fitness with Xiaomi's own SDK, on the connection HyperOS already holds, so nobody
 * fights for the channel. Mi Fitness may name no connected band to an app (seen 2026-12-21); its calls take the device
 * id though, and we know the user's from their own log export (2026-12-23, decisions.md). Mi Fitness still asks the
 * user for permission.
 */
class XmsBandLink(
    context: Context,
    private val deviceId: () -> String?,
    private val log: (String) -> Unit,
    /** Size of every message handed over for the band. */
    private val onSent: (Int) -> Unit = {},
) : BandLink {
    private val app = context.applicationContext
    override val name = "Mi Fitness"
    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    override val state = _state.asStateFlow()
    private val _incoming = MutableSharedFlow<BandMessage>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val incoming = _incoming.asSharedFlow()

    private class Live(val id: String, val broken: CompletableDeferred<String> = CompletableDeferred())
    private val live = MutableStateFlow<Live?>(null)
    private val startLock = Mutex()
    private val sendLock = Mutex()
    private var job: Job? = null

    private val silent = SilentBand(listOf("tile", "hap", "patch", "ahead", "way", "on"))
    /** The band app answered by itself, so nothing needs to be made up. */
    @Volatile private var heard = false
    private val answers = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val listener = OnMessageReceivedListener { _, bytes ->
        val text = String(bytes, Charsets.UTF_8)
        val m = Codec.decodeLenient(text)
        if (m != null && !heard) { heard = true; log("Mi Fitness: the band answers") }
        if (m == null) Log.w(TAG, "Unparsed message from band: ${text.take(200)}") else _incoming.tryEmit(m)
    }

    override suspend fun start() {
        startLock.withLock {
            if (job?.isActive != true) {
                _state.value = LinkState.Connecting(tr("Asking Mi Fitness", "Đang hỏi Mi Fitness"))
                job = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { supervise() }
            }
        }
        // Longer than the direct link's: the user may have to answer Mi Fitness' permission question.
        withTimeoutOrNull(PERMISSION_MS + 20_000) { state.first { it is LinkState.Ready || it is LinkState.Failed } }
    }

    override suspend fun stop() = startLock.withLock {
        job?.cancelAndJoin()
        job = null
        live.value?.let { l -> runCatching { withTimeout(CALL_MS) { Wearable.getMessageApi(app).removeListener(l.id).await() } } }
        live.value = null
        _state.value = LinkState.Idle
    }

    override suspend fun send(msg: BandMessage): Result<Unit> = sendLock.withLock {
        val bytes = runCatching { Codec.encode(msg).toByteArray(Charsets.UTF_8) }.getOrElse { return Result.failure(it) }
        val l = withTimeoutOrNull(SEND_WAIT_MS) { live.first { it != null } } ?: return Result.failure(IllegalStateException("Mi Fitness link is down"))
        onSent(bytes.size)
        val t0 = SystemClock.elapsedRealtime()
        try {
            withTimeout(SEND_MS) { Wearable.getMessageApi(app).sendMessage(l.id, bytes).await() }
            pace.sent(bytes.size, SystemClock.elapsedRealtime() - t0)
            if (!heard) silent.answer(msg)?.let { a -> answers.launch { delay(STORE_MS); _incoming.emit(a) } }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            l.broken.complete("send timed out")
            Result.failure(IllegalStateException("Mi Fitness did not confirm a message"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            l.broken.complete("send: ${e.describe()}")
            Result.failure(e)
        }
    }

    private suspend fun supervise() {
        var worked = false
        while (true) {
            val t0 = SystemClock.elapsedRealtime()
            try {
                val l = Live(open())
                silent.restart()
                live.value = l
                worked = true
                log("Mi Fitness link up in ${SystemClock.elapsedRealtime() - t0} ms")
                _state.value = LinkState.Ready("Mi Fitness")
                val reason = l.broken.await()
                log("Mi Fitness link lost ($reason); asking again")
            } catch (e: Refused) {
                // Before the first success this is for the caller to act on; mid-ride the band may just be away.
                if (!worked) return fail(e.message!!)
                log("Mi Fitness: ${e.message}")
            } catch (e: TimeoutCancellationException) {
                if (!worked) return fail(tr("Mi Fitness does not answer. Open it once and retry.", "Mi Fitness không trả lời. Hãy mở Mi Fitness rồi thử lại."))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!worked) return fail("Mi Fitness: ${e.describe()}")
                log("Mi Fitness: ${e.describe()}")
            }
            live.value = null
            _state.value = LinkState.Connecting(tr("Asking Mi Fitness", "Đang hỏi Mi Fitness"))
            delay(RETRY_MS)
        }
    }

    /** How long Mi Fitness takes per message, twice a minute in the ride log. Only used under [sendLock]. */
    private val pace = object {
        var n = 0; var bytes = 0L; var ms = 0L; var worst = 0L; var since = 0L
        fun sent(size: Int, took: Long) {
            val now = SystemClock.elapsedRealtime()
            if (since == 0L || now - since > 90_000) { since = now; n = 0; bytes = 0; ms = 0; worst = 0 }
            n++; bytes += size; ms += took; worst = maxOf(worst, took)
            if (now - since < 30_000) return
            log("Mi Fitness: $n messages, $bytes B, average ${ms / n} ms, worst $worst ms")
            since = 0
        }
    }

    private class Refused(message: String) : Exception(message)

    /** Every step before messages may flow; returns the device id. Each is logged, as Mi Fitness' answers are not documented. */
    private suspend fun open(): String {
        val nodes = Wearable.getNodeApi(app)
        val listed = withTimeout(CALL_MS) { nodes.connectedNodes.await() }.orEmpty()
        val id = listed.firstOrNull()?.id ?: deviceId()?.takeIf { it.isNotBlank() }
            ?: throw Refused(tr("Mi Fitness names no band. Import the Mi Fitness log in Settings first.", "Mi Fitness không báo đồng hồ nào. Hãy nhập nhật ký Mi Fitness trong Cài đặt trước."))
        val connected = step("connection") { nodes.query(id, DataItem.ITEM_CONNECTION).await()?.isConnected }
        val auth = Wearable.getAuthApi(app)
        val wanted = arrayOf(Permission.DEVICE_MANAGER, Permission.NOTIFY)
        val allowed = step("permissions") { auth.checkPermissions(id, wanted).await()?.all { it } }
        log("Mi Fitness: ${listed.size} band(s) named, connected=$connected, allowed=$allowed")
        if (allowed != true) {
            val granted = withTimeout(PERMISSION_MS) { auth.requestPermission(id, *wanted).await() }.orEmpty()
            log("Mi Fitness: granted ${granted.joinToString { it.name }.ifEmpty { "nothing" }}")
            if (granted.isEmpty()) throw Refused(tr("Mi Fitness did not allow MiNavigate.", "Mi Fitness chưa cho phép MiNavigate."))
        }
        val installed = step("app installed") { nodes.isWearAppInstalled(id).await() }
        log("Mi Fitness: band app installed=$installed")
        if (installed == false) throw Refused(tr("Mi Fitness does not see MiNavigate on the band.", "Mi Fitness không thấy MiNavigate trên đồng hồ."))
        val messages = Wearable.getMessageApi(app)
        // One left from an earlier session would make adding fail.
        runCatching { withTimeout(CALL_MS) { messages.removeListener(id).await() } }.onFailure { if (it is CancellationException && it !is TimeoutCancellationException) throw it }
        withTimeout(CALL_MS) { messages.addListener(id, listener).await() }
        // Everything before this is answered without the band. Taking that for a link left the band blank for a whole ride
        // right after an install, while HyperOS had not taken the channel back yet (2026-12-23).
        try {
            withTimeout(CALL_MS) { nodes.launchWearApp(id, DirectBandLink.BAND_APP).await() }
        } catch (e: DeviceDisconnectedException) {
            throw Refused(tr("Mi Fitness is not connected to the band.", "Mi Fitness chưa kết nối với đồng hồ."))
        }
        return id
    }

    /** A question whose failure is worth knowing but does not end the attempt: null then. */
    private suspend fun <T> step(what: String, call: suspend () -> T?): T? = try {
        withTimeout(CALL_MS) { call() }
    } catch (e: TimeoutCancellationException) {
        log("Mi Fitness: $what timed out"); null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("Mi Fitness: $what: ${e.describe()}"); null
    }

    private fun fail(reason: String) {
        RideLog.w(TAG, reason)
        _state.value = LinkState.Failed(reason)
    }

    private fun Throwable.describe() = "${javaClass.simpleName} ${message.orEmpty()}".trim()

    private suspend fun <T> Task<T>.await(): T? = suspendCancellableCoroutine { c ->
        addOnSuccessListener { if (c.isActive) c.resume(it) }
        addOnFailureListener { if (c.isActive) c.resumeWithException(it ?: IllegalStateException("no reason given")) }
    }

    private companion object {
        const val TAG = "XmsBandLink"
        const val CALL_MS = 8_000L
        const val PERMISSION_MS = 60_000L
        const val SEND_MS = 4_000L
        const val SEND_WAIT_MS = 5_000L
        const val RETRY_MS = 1_000L
        /** The band needs 100-250 ms to store a tile (direct link's receipts, 2026-12-23). */
        const val STORE_MS = 200L
    }
}
