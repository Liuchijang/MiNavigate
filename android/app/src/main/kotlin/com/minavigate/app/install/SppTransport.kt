package com.minavigate.app.install

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.minavigate.miwear.MiWearTransport
import com.minavigate.miwear.TransportKind
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * RFCOMM link to the bonded band. Band 9 speaks the Xiaomi wear protocol over classic SPP (not GATT),
 * on the standard serial-port UUID. Uses the bond Mi Fitness already made; no pairing here.
 */
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT/SCAN are checked by the caller (BandAccess) before connecting.
class SppTransport private constructor(private val socket: BluetoothSocket, scope: CoroutineScope) : MiWearTransport {
    override val kind = TransportKind.SPP
    private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = inbox.receiveAsFlow()

    init {
        scope.launch(Dispatchers.IO) {
            val buf = ByteArray(1024)
            val input = socket.inputStream
            try {
                while (isActive) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) inbox.trySend(buf.copyOf(n))
                }
            } catch (_: Exception) {
                // Socket closed: the session notices through missing acks.
            } finally {
                inbox.close()
            }
        }
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        socket.outputStream.write(bytes)
        socket.outputStream.flush()
    }

    override suspend fun close() = withContext(Dispatchers.IO) { runCatching { socket.close() }; Unit }

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

        /** Bonded Xiaomi bands, best match first (name looks like "Xiaomi Smart Band 9 ABCD"). */
        fun bondedBands(context: Context): List<BluetoothDevice> {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
            val bonded = adapter.bondedDevices.orEmpty().toList()
            return bonded.filter { (it.name ?: "").contains("Band", ignoreCase = true) }
                .sortedByDescending { (it.name ?: "").contains("Smart Band 9") }
        }

        /**
         * On HyperOS, mi_connect_service holds the band's only SPP channel. Our first dial fails, and the stack's
         * cleanup of that failure closes the service's socket too; dialling again at once gets the channel. The
         * service re-dials ~2 s later (seen with G Navigation's direct install, 2026-12-21), so callers must be quick.
         */
        suspend fun open(context: Context, device: BluetoothDevice, scope: CoroutineScope): SppTransport = withContext(Dispatchers.IO) {
            // Discovery (often Mi Fitness's) slows RFCOMM connects; cancelling is an optimisation, not required.
            runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.cancelDiscovery() }
            var last: IOException? = null
            repeat(DIAL_ATTEMPTS) {
                val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                // connect() cannot be cancelled and has blocked for some 80 s (ride of 2026-12-23); closing the socket ends it.
                val watchdog = CoroutineScope(Dispatchers.IO).launch { delay(DIAL_TIMEOUT_MS); runCatching { socket.close() } }
                try {
                    socket.connect()
                    return@withContext SppTransport(socket, scope)
                } catch (e: IOException) {
                    runCatching { socket.close() }
                    last = e
                } finally {
                    watchdog.cancel()
                }
            }
            throw last ?: IOException("SPP connect failed")
        }

        private const val DIAL_ATTEMPTS = 3
        /** Dials that worked took 0.2-1.3 s. */
        private const val DIAL_TIMEOUT_MS = 4_000L
    }
}
