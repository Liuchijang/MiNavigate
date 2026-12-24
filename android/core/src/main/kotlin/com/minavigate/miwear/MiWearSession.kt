package com.minavigate.miwear

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

enum class TransportKind { SPP, BLE }

/** Byte pipe to the band. SPP is an RFCOMM socket; BLE is FE95 notify/write. */
interface MiWearTransport {
    val kind: TransportKind
    val incoming: Flow<ByteArray>
    suspend fun write(bytes: ByteArray)
    suspend fun close()
}

open class MiWearException(message: String) : Exception(message)

/**
 * The link dropped, as opposed to the band refusing something. On HyperOS this is routine: the system's
 * mi_connect_service re-dials the band ~2 s after losing it, and that dial closes our RFCOMM socket. Callers
 * reconnect and resume.
 */
open class MiWearLinkLostException(message: String) : MiWearException(message)

/**
 * The band answers the version probe but will not open a session. Seen 2026-12-22 for every client at once (the
 * system's own service timed out too), so it is a state of the band that passes, not a refusal of this phone.
 */
class MiWearBandBusyException(message: String) : MiWearLinkLostException(message)

/**
 * The band went silent while taking a package and then dropped the link: it hung, unlike a HyperOS cut-off, which comes
 * without a pause. Not a [MiWearLinkLostException], so nobody resends: sending such a package again and again restarted
 * the band three times and it ended in a factory reset (2026-12-22).
 */
class MiWearBandHungException : MiWearException("The band stopped responding while receiving the package")

class DeviceSummary(val model: String, val firmware: String, val apps: List<RpkApp>)

/**
 * Speaks the Xiaomi wear protocol to a band the user owns, using the band's own auth key: frame
 * layer with go-back-N acks, "miwear-auth" handshake, then encrypted protobuf commands. Installing a
 * quick app needs nothing from Mi Fitness, but the band only serves one session at a time, so Mi
 * Fitness must not be connected while this runs.
 */
class MiWearSession(
    private val transport: MiWearTransport,
    private val authKey: ByteArray,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    private val phoneModel: String = "Android",
    private val apiLevel: Float = 34f,
    private val region: String = "VN",
    private val ackTimeoutMs: Long = 3_000,
) {
    private val _packets = MutableSharedFlow<Packet>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val packets: SharedFlow<Packet> = _packets.asSharedFlow()

    private val reader = FrameReader()
    private val writeLock = Mutex()
    private var readerJob: Job? = null
    private var timerJob: Job? = null

    // Raw bytes collected only while probing for the SPP V1/V2 version reply.
    @Volatile private var probing = false
    private var probeBuf = ByteArray(0)

    private var sessionConfig = CompletableDeferred<Unit>()

    // ---- send window (go-back-N) ----
    private class Pending(val seq: Int, val frame: ByteArray, var sentAt: Long)
    private val windowLock = Mutex()
    private val unacked = ArrayDeque<Pending>()
    private var txSeq = 0
    private var window = 8
    @Volatile private var timeouts = 0
    @Volatile private var silentWhenLost = false
    @Volatile private var failure: String? = null

    // ---- crypto state ----
    private var keys: SessionKeys? = null
    var cipher: CipherMode? = null
        private set
    private var txCounter = 0L
    private var rxCounter = 0L

    @Volatile private var lastInstallResult: Pair<Long, String>? = null

    fun start() {
        // A dead link surfaces as a write error in these loops; record it instead of letting it escape
        // the scope, which on Android kills the app.
        readerJob = scope.launch {
            try {
                transport.incoming.collect { bytes ->
                    if (probing) synchronized(this@MiWearSession) { probeBuf += bytes }
                    for (f in reader.feed(bytes)) onFrame(f)
                }
                linkLost("Band closed the connection")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                linkLost("Connection lost (${e.message})")
            }
        }
        timerJob = scope.launch {
            while (isActive) {
                delay(250)
                try {
                    checkRetransmit()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    linkLost("Connection lost (${e.message})")
                }
            }
        }
    }

    private val lost = CompletableDeferred<String>()

    /** Suspends until the link drops; returns the reason. */
    suspend fun awaitLinkLost(): String = lost.await()

    private fun linkLost(reason: String) {
        if (failure == null) {
            silentWhenLost = timeouts > 0
            failure = reason
            log(reason)
        }
        lost.complete(failure ?: reason)
    }

    suspend fun close() {
        readerJob?.cancel()
        timerJob?.cancel()
        runCatching { transport.close() }
    }

    // ================= connection =================

    /** Version probe (SPP), session open, auth, cipher probe. Returns model/firmware/app list. */
    suspend fun connect(withApps: Boolean = true): DeviceSummary {
        if (transport.kind == TransportKind.SPP) probeVersion()
        openSession()
        authenticate()
        val info = probeCipher()
        val apps = if (!withApps) emptyList() else runCatching { listApps() }.getOrElse {
            if (it is MiWearLinkLostException) throw it
            throw MiWearException("Band answered device info but not the app service (type 20). Its firmware may block third-party apps.")
        }
        return DeviceSummary(info.firstOrNull { it.startsWith("miwear.") } ?: info.firstOrNull() ?: "?",
            info.firstOrNull { Regex("""^\d+\.\d+\.\d+""").containsMatchIn(it) } ?: "?", apps)
    }

    private suspend fun probeVersion() {
        synchronized(this) { probeBuf = ByteArray(0) }
        probing = true
        try {
            rawWrite(FrameCodec.v1VersionRequest)
            val v = withTimeoutOrNull(3_000) {
                var found: Int? = null
                while (found == null) {
                    found = synchronized(this@MiWearSession) { FrameCodec.findV1Version(probeBuf) }
                    if (found == null) delay(10)
                }
                found
            }
            log("SPP version reply: ${v ?: "none"}")
            if (v != null && v < 2) throw MiWearException("Band speaks the old protocol V$v, which is not supported")
        } finally {
            probing = false
        }
    }

    private suspend fun openSession() {
        // Every millisecond counts while HyperOS keeps taking the channel, and in 184 sessions of the ride of 2026-12-23 the
        // band never opened one itself: look, but do not wait.
        if (sessionConfig.isCompleted) { log("Band opened the session"); return }
        repeat(3) { attempt ->
            failure?.let { throw MiWearLinkLostException(it) }
            log("Session start request ${attempt + 1}/3")
            rawWrite(FrameCodec.encode(FrameType.SESSION_CONFIG, 0, FrameCodec.sessionStartRequest))
            if (orLost(SESSION_REPLY_MS) { sessionConfig.await() } != null) {
                delay(SESSION_SETTLE_MS)
                return
            }
        }
        failure?.let { throw MiWearLinkLostException(it) }
        throw MiWearBandBusyException("Band is not opening a session")
    }

    private suspend fun authenticate() {
        val phoneNonce = MiWearCrypto.randomBytes(16)
        val step2 = request(Packets.authStep1(phoneNonce), Opcode.PLAIN, 5_000) { it.type == CommandType.ACCOUNT && it.subtype == 26L }
            ?: throw MiWearBandBusyException("Band did not answer the login")
        val (watchNonce, watchHmac) = Packets.authStep2(step2) ?: throw MiWearException("Malformed auth step 2")
        val k = MiWearCrypto.deriveSessionKeys(authKey, phoneNonce, watchNonce)
        if (!MiWearCrypto.hmacSha256(k.decKey, watchNonce + phoneNonce).contentEquals(watchHmac)) {
            throw MiWearException("Auth key does not match this band. Re-export the Mi Fitness log and import it again.")
        }
        keys = k
        log("Band proved the key")

        val proof = MiWearCrypto.hmacSha256(k.encKey, phoneNonce + watchNonce)
        val deviceType = if (transport.kind == TransportKind.BLE) 1 else 0
        val info = MiWearCrypto.ccmEncrypt(Packets.authDeviceInfo(deviceType, apiLevel, phoneModel, region), k.encKey, k.encNonce, 0)
        val step3 = request(Packets.authStep3(proof, info), Opcode.PLAIN, 6_000) { it.type == CommandType.ACCOUNT && it.subtype == 27L }
            ?: throw MiWearException("No reply to auth step 3")
        val status = Packets.authStep3Status(step3)
        if (status != null && status != 0L && status != 1L) throw MiWearException("Band rejected auth (status $status)")
        log("Authenticated")
    }

    /** Finds which post-auth cipher the firmware uses by asking for device info in each mode. */
    private suspend fun probeCipher(): List<String> {
        for (mode in listOf(CipherMode.VELA_CTR, CipherMode.CCM_CTR0, CipherMode.CCM_CTR1, CipherMode.PLAIN)) {
            cipher = mode
            txCounter = 0; rxCounter = 0
            val reply = request(Packets.getDeviceInfo(), timeoutMs = 2_000) { it.type == CommandType.SYSTEM }
            if (reply != null) {
                log("Cipher locked: $mode")
                return Packets.deviceInfoStrings(reply)
            }
        }
        cipher = null
        throw MiWearException("Band does not answer after auth (cipher probe failed)")
    }

    // ================= quick apps =================

    suspend fun listApps(): List<RpkApp> {
        val r = request(Packets.getAppList(), timeoutMs = 5_000) { it.type == CommandType.THIRD_PARTY_APP && it.subtype == 0L }
            ?: throw MiWearException("No reply to app list")
        return Packets.appList(r)
    }

    /**
     * Installs a signed .rpk. Upload goes on the mass channel in plaintext as one block; the band
     * unpacks and checks META-INF/CERT afterwards, which takes several seconds.
     */
    suspend fun install(rpk: ByteArray, onProgress: (Float) -> Unit = {}): RpkApp {
        val meta = upload(rpk, onProgress)
        return awaitInstalled(meta, 20_000)
    }

    /** Sends the .rpk; returns once every part is acknowledged. A resumed upload starts where the band says. */
    suspend fun upload(rpk: ByteArray, onProgress: (Float) -> Unit = {}): RpkMeta = try {
        sendPackage(rpk, onProgress)
    } catch (e: MiWearLinkLostException) {
        throw if (silentWhenLost) MiWearBandHungException() else e
    }

    private suspend fun sendPackage(rpk: ByteArray, onProgress: (Float) -> Unit): RpkMeta {
        val meta = RpkInstall.meta(rpk) ?: throw MiWearException(".rpk has no valid manifest.json")
        if (!meta.hasCertificate) log("Warning: .rpk has no META-INF/CERT; the band may refuse it")
        val md5 = MiWearCrypto.md5(rpk)
        lastInstallResult = null
        log("Installing ${meta.packageName} v${meta.versionCode} (${rpk.size} B)")

        val prep = request(Packets.prepareInstall(meta.packageName, meta.versionCode, rpk.size.toLong()), timeoutMs = 8_000) {
            it.type == CommandType.THIRD_PARTY_APP && it.subtype == 1L
        } ?: throw MiWearException("Band did not answer the install request")
        val cmd = Packets.prepareInstallCmd(prep)
        if (cmd != null && cmd != 0L) throw MiWearException("Band refused the install (code $cmd)")

        val ackPkt = request(Packets.dataUploadRequest(md5, rpk.size.toLong()), timeoutMs = 8_000) { it.type == CommandType.DATA_UPLOAD }
            ?: throw MiWearException("Band did not answer the upload request")
        val ack = Packets.uploadAck(ackPkt) ?: throw MiWearException("Malformed upload ack")
        if (ack.status != 0L) throw MiWearException("Band refused the upload (errno ${ack.status})")

        // SPP: the band suggests a chunk size (default 2048) and acks frames. BLE: small parts, paced.
        val partSize = if (transport.kind == TransportKind.SPP) ((if (ack.chunkSize > 0) ack.chunkSize else 2048L) - 4).toInt() else 880
        val pacing = if (transport.kind == TransportKind.BLE) 70L else 0L
        val parts = RpkInstall.fragment(RpkInstall.buildStream(rpk, md5, ack.resumePosition.toInt()), partSize)
        log("Uploading ${parts.size} parts of <= $partSize B (resume ${ack.resumePosition})")
        parts.forEachIndexed { i, part ->
            sendData(Channel.MASS, Opcode.PLAIN, part)
            onProgress((i + 1).toFloat() / parts.size)
            if (pacing > 0) delay(pacing)
        }
        awaitAllAcked(10_000)
        log("Upload done, waiting for the band to unpack")
        return meta
    }

    /** Waits for the band's install result, then trusts only the app list. */
    suspend fun awaitInstalled(meta: RpkMeta, resultTimeoutMs: Long): RpkApp {
        withTimeoutOrNull(resultTimeoutMs) {
            while (lastInstallResult == null) {
                failure?.let { throw MiWearLinkLostException(it) }
                delay(100)
            }
        }
        lastInstallResult?.let { (st, pkg) -> log("Install result: status=$st package=$pkg") }

        val app = listApps().firstOrNull { it.packageName == meta.packageName }
            ?: throw MiWearException("Upload finished but the band does not list ${meta.packageName}" +
                (lastInstallResult?.let { " (status ${it.first})" } ?: ""))
        log("Installed ${app.name} v${app.versionCode}")
        return app
    }

    /** Removes [packageName] and checks the app list, the only proof the band gives; false if it was not installed. */
    suspend fun uninstall(packageName: String): Boolean {
        val app = listApps().firstOrNull { it.packageName == packageName } ?: return false
        sendProto(Packets.uninstall(app.ref))
        repeat(UNINSTALL_CHECKS) {
            delay(UNINSTALL_CHECK_MS)
            if (listApps().none { it.packageName == packageName }) return true
        }
        throw MiWearException("The band still lists ${app.name} after the remove request")
    }

    // ================= interconnect (direct, no Mi Fitness) =================

    /** What a quick app sent through `system.interconnect` (20/9), paired with the sender. */
    val appMessages: Flow<Pair<RpkRef, ByteArray>> = packets
        .filter { it.type == CommandType.THIRD_PARTY_APP && it.subtype == 9L }
        .mapNotNull { Packets.incomingMessage(it) }

    /**
     * Opens the band app's interconnect channel: launch (20/4), then report the phone side connected (20/7).
     * BandNotes (MIT) waits for the band's 20/6 in between, but Band 9 never sent one (2026-12-21) and the wait
     * cost 2.5 s of every HyperOS re-take; [deliver] answers a 20/6 if one does come.
     * Pass [known] from an earlier session to skip the 20/0 app list: the ref is the package + cert fingerprint.
     */
    suspend fun openInterconnect(packageName: String, known: RpkRef? = null): RpkRef {
        val ref = known?.takeIf { it.packageName == packageName }
            ?: listApps().firstOrNull { it.packageName == packageName }?.ref
            ?: throw MiWearException("$packageName is not installed on the band")
        sendProto(Packets.launch(ref))
        sendProto(Packets.phoneAppStatus(ref, 1))
        return ref
    }

    /** 20/8: one message for the quick app; it arrives as `onmessage` data. */
    suspend fun sendToApp(ref: RpkRef, payload: ByteArray) = sendProto(Packets.sendMessage(ref, payload))

    suspend fun closeInterconnect(ref: RpkRef) = runCatching { sendProto(Packets.phoneAppStatus(ref, 2)) }

    suspend fun launch(app: RpkApp) {
        sendProto(Packets.launch(app.ref))
        sendProto(Packets.phoneAppStatus(app.ref, 1))
    }

    // ================= plumbing =================

    /** Sends a command and waits for the first reply matching [match]; subscribes before sending. */
    private suspend fun request(
        proto: ByteArray,
        forceOpcode: Int? = null,
        timeoutMs: Long,
        match: (Packet) -> Boolean,
    ): Packet? = coroutineScope {
        failure?.let { throw MiWearLinkLostException(it) }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { orLost(timeoutMs) { packets.first(match) } }
        if (forceOpcode == Opcode.PLAIN) sendData(Channel.PROTOBUF, Opcode.PLAIN, proto) else sendProto(proto)
        // A lost link explains a missing reply better than "no reply".
        waiter.await() ?: failure?.let { throw MiWearLinkLostException(it) }
    }

    /** [block]'s result, or null after [timeoutMs] or as soon as the link drops: a retry must not wait out a dead link. */
    private suspend fun <T : Any> orLost(timeoutMs: Long, block: suspend () -> T): T? = withTimeoutOrNull(timeoutMs) {
        coroutineScope {
            val result = CompletableDeferred<T?>()
            val work = launch(start = CoroutineStart.UNDISPATCHED) { result.complete(block()) }
            val watch = launch { lost.await(); result.complete(null) }
            result.await().also { work.cancel(); watch.cancel() }
        }
    }

    private suspend fun sendProto(proto: ByteArray) {
        val k = keys
        val mode = cipher
        if (k == null || mode == null || !mode.encrypted) {
            sendData(Channel.PROTOBUF, Opcode.PLAIN, proto)
            return
        }
        val ct = MiWearCrypto.encryptPostAuth(proto, k, mode, txCounter)
        txCounter++
        sendData(Channel.PROTOBUF, Opcode.ENCRYPTED, ct)
    }

    /** Queues a DATA frame, waiting while the band's receive window is full. */
    private suspend fun sendData(channel: Int, opcode: Int, payload: ByteArray) {
        while (true) {
            failure?.let { throw MiWearLinkLostException(it) }
            val sent = windowLock.withLock {
                if (unacked.size >= window) return@withLock false
                val seq = txSeq
                txSeq = (txSeq + 1) and 0xFF
                val frame = FrameCodec.data(seq, channel, opcode, payload)
                unacked.addLast(Pending(seq, frame, now()))
                rawWrite(frame)
                true
            }
            if (sent) return
            delay(10)
        }
    }

    private suspend fun awaitAllAcked(timeoutMs: Long) {
        val ok = withTimeoutOrNull(timeoutMs) {
            while (windowLock.withLock { unacked.isNotEmpty() }) {
                failure?.let { throw MiWearLinkLostException(it) }
                delay(20)
            }
            true
        }
        if (ok == null) log("Warning: some frames were never acknowledged")
    }

    private suspend fun rawWrite(bytes: ByteArray) = writeLock.withLock {
        try {
            transport.write(bytes)
        } catch (e: java.io.IOException) {
            linkLost("Connection lost (${e.message})")
            throw MiWearLinkLostException(failure ?: "Connection lost")
        }
    }

    private fun now() = System.nanoTime() / 1_000_000

    private suspend fun onFrame(f: Frame) {
        when (f.type) {
            FrameType.ACK -> windowLock.withLock { ackThrough(f.seq) }
            FrameType.NACK -> windowLock.withLock {
                // NACK carries the next expected seq: everything before it arrived; resend the rest.
                ackThrough((f.seq - 1) and 0xFF)
                for (p in unacked) { rawWrite(p.frame); p.sentAt = now() }
            }
            FrameType.SESSION_CONFIG -> {
                rawWrite(FrameCodec.ack(f.seq))
                parseWindow(f.body)?.let { window = it.coerceIn(1, 16) }
                sessionConfig.complete(Unit)
            }
            FrameType.DATA -> {
                rawWrite(FrameCodec.ack(f.seq))
                if (f.channel == Channel.PROTOBUF) decode(f.opcode, f.payload)?.let(::deliver)
            }
        }
    }

    /** Cumulative ack: drop every pending frame up to and including [seq] in send order. */
    private fun ackThrough(seq: Int) {
        if (unacked.none { it.seq == seq }) return
        while (unacked.isNotEmpty()) {
            val p = unacked.removeFirst()
            timeouts = 0
            if (p.seq == seq) break
        }
    }

    private suspend fun checkRetransmit() {
        windowLock.withLock {
            val oldest = unacked.firstOrNull() ?: return
            if (now() - oldest.sentAt < ackTimeoutMs) return
            timeouts++
            if (timeouts > 3) { linkLost("Band stopped acknowledging; connection lost"); return }
            log("Resending ${unacked.size} frame(s)")
            for (p in unacked) { rawWrite(p.frame); p.sentAt = now() }
        }
    }

    /** Response TLV key 3 is the band's receive window. */
    private fun parseWindow(body: ByteArray): Int? {
        var i = 1
        while (i + 3 <= body.size) {
            val key = body[i].toInt() and 0xFF
            val len = (body[i + 1].toInt() and 0xFF) or ((body[i + 2].toInt() and 0xFF) shl 8)
            if (i + 3 + len > body.size) return null
            if (key == 3 && len >= 1) return (body[i + 3].toInt() and 0xFF) or (if (len >= 2) (body[i + 4].toInt() and 0xFF) shl 8 else 0)
            i += 3 + len
        }
        return null
    }

    private fun decode(opcode: Int, payload: ByteArray): Packet? {
        if (opcode == Opcode.PLAIN) return Packets.parse(payload)
        val k = keys ?: return null
        val order = listOfNotNull(cipher) + CipherMode.entries.filter { it.encrypted && it != cipher }
        for (mode in order) {
            val counters = if (mode == CipherMode.VELA_CTR) listOf(0L) else listOf(rxCounter, rxCounter + 1, 0L, 1L, 2L).distinct()
            for (c in counters) {
                val pt = MiWearCrypto.decryptPostAuth(payload, k, mode, c) ?: continue
                val p = Packets.parse(pt) ?: continue
                if (mode != CipherMode.VELA_CTR) rxCounter = c + 1
                return p
            }
        }
        log("Could not decrypt a ${payload.size} B packet (another app may hold the band's session)")
        return null
    }

    private fun deliver(p: Packet) {
        if (p.type == CommandType.THIRD_PARTY_APP && p.subtype == 2L) Packets.installResult(p)?.let { lastInstallResult = it }
        // The band asks whether the phone side of an app it just opened is ready; always say yes.
        if (p.type == CommandType.THIRD_PARTY_APP && p.subtype == 6L) {
            Packets.appStatusRequest(p)?.let { ref -> scope.launch { runCatching { sendProto(Packets.phoneAppStatus(ref, 1)) } } }
        }
        _packets.tryEmit(p)
    }

    private companion object {
        /** Was 200 ms, without a known reason; shortened 2026-12-23. */
        private const val SESSION_SETTLE_MS = 20L
        const val SESSION_REPLY_MS = 1_000L
        const val UNINSTALL_CHECKS = 5
        const val UNINSTALL_CHECK_MS = 300L
    }
}

/** Helper so callers can bound the whole install with one timeout and get a clean message. */
suspend fun <T> withMiWearTimeout(ms: Long, what: String, block: suspend () -> T): T = try {
    withTimeout(ms) { block() }
} catch (e: TimeoutCancellationException) {
    throw MiWearException("$what timed out")
}
