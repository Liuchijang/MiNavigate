package com.minavigate.app.install

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import com.minavigate.miwear.MiWearTransport
import com.minavigate.miwear.TransportKind
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * GATT link to the band on Xiaomi's FE95 service: frames arrive as notifications on 005E and go out as writes
 * on 005F. Unlike SPP this does not share an RFCOMM channel with HyperOS's mi_connect_service, whose reconnect
 * attempts tear down any other RFCOMM socket to the band (measured 2026-12-21).
 */
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT is checked by the caller (BandAccess) before connecting.
class BleTransport private constructor() : MiWearTransport {
    override val kind = TransportKind.BLE
    private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = inbox.receiveAsFlow()

    private lateinit var gatt: BluetoothGatt
    private lateinit var tx: BluetoothGattCharacteristic
    private var mtu = 23
    private val writeLock = Mutex()

    // One GATT operation is in flight at a time; each waits on the matching callback.
    @Volatile private var opDone: CompletableDeferred<Int>? = null
    private val connected = CompletableDeferred<Unit>()
    private val discovered = CompletableDeferred<Int>()
    private val mtuChanged = CompletableDeferred<Int>()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val e = IOException("GATT disconnected (status $status)")
                connected.completeExceptionally(e)
                discovered.completeExceptionally(e)
                mtuChanged.completeExceptionally(e)
                opDone?.completeExceptionally(e)
                inbox.close()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { discovered.complete(status) }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { mtuChanged.complete(if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { opDone?.complete(status) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { opDone?.complete(status) }

        @Deprecated("Pre-33 callback; value is read from the characteristic")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) c.value?.let { inbox.trySend(it.copyOf()) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            inbox.trySend(value)
        }
    }

    override suspend fun write(bytes: ByteArray) = writeLock.withLock {
        // A frame can exceed one ATT payload; the band reassembles from the byte stream like SPP.
        var i = 0
        val chunk = mtu - 3
        while (i < bytes.size) {
            val part = bytes.copyOfRange(i, minOf(bytes.size, i + chunk))
            val status = op { writeChar(tx, part) }
            if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("GATT write failed (status $status)")
            i += part.size
        }
    }

    override suspend fun close() {
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
        inbox.close()
    }

    private suspend fun op(start: () -> Boolean): Int {
        val d = CompletableDeferred<Int>()
        opDone = d
        if (!start()) throw IOException("GATT busy")
        return withTimeout(5_000) { d.await() }
    }

    @Suppress("DEPRECATION")
    private fun writeChar(c: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeCharacteristic(c, value, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            c.writeType = type
            c.value = value
            gatt.writeCharacteristic(c)
        }
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptor(d: BluetoothGattDescriptor, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) gatt.writeDescriptor(d, value) == BluetoothGatt.GATT_SUCCESS
        else { d.value = value; gatt.writeDescriptor(d) }

    private suspend fun setUp(context: Context, device: BluetoothDevice) {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("connectGatt returned null")
        withTimeout(15_000) { connected.await() }
        mtu = if (gatt.requestMtu(MTU)) withTimeout(5_000) { mtuChanged.await() } else 23
        if (!gatt.discoverServices()) throw IOException("Service discovery did not start")
        withTimeout(10_000) { discovered.await() }
        val service = gatt.getService(SERVICE) ?: throw IOException("Band has no FE95 service over BLE")
        val rx = service.getCharacteristic(RX) ?: throw IOException("FE95 has no 005E characteristic")
        tx = service.getCharacteristic(TX) ?: throw IOException("FE95 has no 005F characteristic")
        // Both characteristics must notify before the first write, or the band never answers.
        for (c in listOf(rx, tx)) {
            gatt.setCharacteristicNotification(c, true)
            val cccd = c.getDescriptor(CCCD) ?: continue
            val status = op { writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) }
            if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("Could not enable notifications (status $status)")
        }
    }

    companion object {
        private const val MTU = 247
        private val SERVICE: UUID = UUID.fromString("0000fe95-0000-1000-8000-00805f9b34fb")
        private val RX: UUID = UUID.fromString("0000005e-0000-1000-8000-00805f9b34fb")
        private val TX: UUID = UUID.fromString("0000005f-0000-1000-8000-00805f9b34fb")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        suspend fun open(context: Context, device: BluetoothDevice): BleTransport {
            val t = BleTransport()
            try {
                t.setUp(context, device)
            } catch (e: Exception) {
                t.close()
                throw if (e is IOException) e else IOException(e.message ?: e.javaClass.simpleName)
            }
            return t
        }
    }
}
