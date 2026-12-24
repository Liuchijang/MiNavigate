package com.minavigate.app.install

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import com.minavigate.app.link.DirectBandLink
import com.minavigate.app.tr
import com.minavigate.install.BandCredentials
import com.minavigate.miwear.MiWearBandBusyException
import com.minavigate.miwear.MiWearBandHungException
import com.minavigate.miwear.MiWearException
import com.minavigate.miwear.MiWearLinkLostException
import com.minavigate.miwear.MiWearSession
import com.minavigate.miwear.MiWearTransport
import com.minavigate.miwear.RpkInstall
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** The running or last finished action on the band app. */
sealed interface BandAppTask {
    data object Idle : BandAppTask
    data class Working(val step: String, val progress: Float? = null) : BandAppTask
    data class Done(val message: String) : BandAppTask
    data class Failed(val reason: String) : BandAppTask
}

/** What the band last told us it has; kept across restarts so the page is useful before connecting. */
sealed interface BandAppVersion {
    data object Unknown : BandAppVersion
    data object NotInstalled : BandAppVersion
    data class Installed(val versionCode: Long) : BandAppVersion
}

/**
 * Checks, installs, updates and removes the bundled band app (assets/band.rpk) over Bluetooth with the band's own
 * key. App-wide, because the band has one SPP channel: every action runs with [link] paused, otherwise the two
 * sessions kick each other off.
 */
@SuppressLint("MissingPermission") // BandAccess guarantees BLUETOOTH_CONNECT before any action runs.
class BandAppManager(
    private val context: Context,
    private val link: DirectBandLink,
    private val credentials: () -> BandCredentials?,
    private val log: (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("band_app", Context.MODE_PRIVATE)
    private var job: Job? = null

    private val _task = MutableStateFlow<BandAppTask>(BandAppTask.Idle)
    val task = _task.asStateFlow()

    private val _version = MutableStateFlow(
        when (val v = prefs.getLong(K_VERSION, UNKNOWN)) {
            UNKNOWN -> BandAppVersion.Unknown
            0L -> BandAppVersion.NotInstalled
            else -> BandAppVersion.Installed(v)
        },
    )
    val version = _version.asStateFlow()

    init {
        link.onBandApp = ::remember
    }

    /** versionCode of the .rpk inside this APK; null when the build has none. */
    val bundled: Long? by lazy { rpk()?.let { RpkInstall.meta(it)?.versionCode } }

    private fun rpk(): ByteArray? = runCatching { context.assets.open(ASSET).use { it.readBytes() } }.getOrNull()

    fun check() = run(tr("Checking", "Đang kiểm tra")) { session ->
        val app = session.listApps().firstOrNull { it.packageName == DirectBandLink.BAND_APP }
        remember(app?.versionCode)
        if (app == null) tr("Not installed on the band", "Đồng hồ chưa cài app") else tr("Band has v${app.versionCode}", "Đồng hồ có v${app.versionCode}")
    }

    /** Install, update and reinstall are the same upload; the band replaces an older version in place. */
    fun install() {
        val rpk = rpk() ?: return fail(tr("Band app is missing from this build (assets/$ASSET)", "Bản này thiếu app đồng hồ (assets/$ASSET)"))
        val meta = RpkInstall.meta(rpk) ?: return fail(tr("Bundled band app has no manifest", "App đồng hồ kèm theo bị thiếu manifest"))
        var uploaded = false
        run(tr("Installing", "Đang cài")) { session ->
            if (!uploaded) {
                step(tr("Uploading", "Đang gửi"), 0f)
                withTimeout(60_000) { session.upload(rpk) { p -> _task.value = BandAppTask.Working(tr("Uploading", "Đang gửi"), p) } }
                uploaded = true
            }
            step(tr("Band is installing", "Đồng hồ đang cài"), 1f)
            val app = session.awaitInstalled(meta, 15_000)
            remember(app.versionCode)
            // An update can leave the old version listed; saying "installed" then would hide the failure.
            if (app.versionCode != meta.versionCode) throw MiWearException(tr("Band kept v${app.versionCode}. Remove the band app, then install again.", "Đồng hồ vẫn giữ v${app.versionCode}. Hãy gỡ app trên đồng hồ rồi cài lại."))
            runCatching { session.launch(app) }
            tr("Installed ${app.name} v${app.versionCode}", "Đã cài ${app.name} v${app.versionCode}")
        }
    }

    fun remove() = run(tr("Removing", "Đang gỡ")) { session ->
        val removed = session.uninstall(DirectBandLink.BAND_APP)
        remember(null)
        if (removed) tr("Removed from the band", "Đã gỡ khỏi đồng hồ") else tr("It was not on the band", "Đồng hồ vốn không có app")
    }

    fun cancel() {
        job?.cancel()
        _task.value = BandAppTask.Idle
    }

    /**
     * HyperOS takes the band back every couple of seconds, so [action] runs in short bursts and is called again
     * from the top after a cut-off (the band resumes partial uploads). While the band opens no session at all we
     * wait longer each time: dialling it non-stop also blocks the system's own reconnect.
     */
    private fun run(label: String, action: suspend (MiWearSession) -> String) {
        if (job?.isActive == true) return
        val creds = credentials() ?: return fail(tr("Import the band key first", "Hãy nhập khoá đồng hồ trước"))
        job = scope.launch {
            try {
                step(label)
                val message = link.exclusive { bursts(creds, label, action) }
                log(message)
                _task.value = BandAppTask.Done(message)
            } catch (e: TimeoutCancellationException) {
                fail(tr("Timed out. Keep the band close and retry.", "Quá thời gian chờ. Để đồng hồ gần điện thoại rồi thử lại."))
            } catch (e: SecurityException) {
                fail(tr("Bluetooth permission missing", "Thiếu quyền Bluetooth"))
            } catch (e: MiWearException) {
                fail(e.message ?: tr("$label failed", "$label: không thành công"))
            } catch (e: IOException) {
                fail(e.message ?: tr("Could not reach the band", "Không kết nối được đồng hồ"))
            }
        }
    }

    private suspend fun bursts(creds: BandCredentials, label: String, action: suspend (MiWearSession) -> String): String {
        val device = SppTransport.bondedBands(context).firstOrNull()
            ?: throw IOException(tr("No bonded Xiaomi band found. Pair the band with Mi Fitness first.", "Không thấy đồng hồ Xiaomi. Hãy ghép đôi trong Mi Fitness trước."))
        var busy = 0
        var last: Exception? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            val burst = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            var session: MiWearSession? = null
            try {
                if (attempt > 1) step(tr("$label · try $attempt/$MAX_ATTEMPTS", "$label · lần $attempt/$MAX_ATTEMPTS"))
                session = startBandSession(transport(device, burst), creds, burst, log)
                withTimeout(15_000) { session.connect(withApps = false) }
                busy = 0
                return action(session)
            } catch (e: MiWearBandHungException) {
                log("Attempt $attempt: ${e.message}; not sending it again")
                throw MiWearException(tr("The band stopped responding while receiving the app, so it was not sent again. Check that the band works before trying again.", "Đồng hồ ngừng phản hồi khi đang nhận app nên đã dừng, không gửi lại. Hãy kiểm tra đồng hồ còn chạy bình thường trước khi thử lại."))
            } catch (e: MiWearBandBusyException) {
                last = e
                busy++
                log("Attempt $attempt: ${e.message}")
                if (busy >= MAX_BUSY) throw MiWearException(BUSY_HELP)
            } catch (e: MiWearLinkLostException) {
                last = e
                log("Attempt $attempt cut off: ${e.message}")
            } catch (e: IOException) {
                last = e
                log("Attempt $attempt could not connect: ${e.message}")
            } finally {
                session?.close()
                burst.cancel()
            }
            if (busy > 0) step(tr("Band is busy, waiting ($busy/$MAX_BUSY)", "Đồng hồ đang bận, chờ ($busy/$MAX_BUSY)"))
            delay(if (busy > 0) BUSY_WAIT_MS * busy else 300)
        }
        throw IOException(tr("The band kept dropping the connection (${last?.message}). Keep it close and retry.", "Đồng hồ liên tục ngắt kết nối (${last?.message}). Để gần điện thoại rồi thử lại."))
    }

    /** SPP like G Navigation; BLE only helps phones where nothing holds the classic channel. */
    private suspend fun transport(device: BluetoothDevice, scope: CoroutineScope): MiWearTransport {
        val spp = try {
            return withTimeout(10_000) { SppTransport.open(context, device, scope) }
        } catch (e: IOException) {
            e
        } catch (e: TimeoutCancellationException) {
            IOException("SPP timed out")
        }
        log("SPP failed (${spp.message}); trying BLE")
        return try {
            withTimeout(10_000) { BleTransport.open(context, device) }
        } catch (e: TimeoutCancellationException) {
            throw IOException(tr("Band did not answer", "Đồng hồ không trả lời"))
        }
    }

    private fun remember(versionCode: Long?) {
        prefs.edit().putLong(K_VERSION, versionCode ?: 0L).apply()
        _version.value = if (versionCode == null) BandAppVersion.NotInstalled else BandAppVersion.Installed(versionCode)
    }

    private fun step(s: String, p: Float? = null) {
        log("Band app: $s")
        _task.value = BandAppTask.Working(s, p)
    }

    private fun fail(reason: String) {
        log("Band app failed: $reason")
        _task.value = BandAppTask.Failed(reason)
    }

    private companion object {
        const val ASSET = "band.rpk"
        const val MAX_ATTEMPTS = 8
        const val MAX_BUSY = 4
        const val BUSY_WAIT_MS = 3_000L
        const val K_VERSION = "version"
        const val UNKNOWN = -1L
        val BUSY_HELP get() = tr(
            "The band refuses every connection right now, Mi Fitness's too. Restart the band " +
                "(Settings → System → Restart), wait until Mi Fitness shows it connected, then retry.",
            "Đồng hồ đang từ chối mọi kết nối, kể cả Mi Fitness. Hãy khởi động lại đồng hồ (Cài đặt → Hệ thống → " +
                "Khởi động lại), chờ Mi Fitness báo đã kết nối rồi thử lại.",
        )
    }
}
