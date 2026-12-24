package com.minavigate.app.install

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.minavigate.app.guidance.MapsNotificationListener

/** What the phone must allow before it can talk to the band directly. Re-read on every resume. */
data class BandAccess(
    val missingPermissions: List<String> = emptyList(),
    val bluetoothOn: Boolean = false,
    /** Name of the bonded band, known only once the Bluetooth permission is granted. */
    val bondedBand: String? = null,
    /** Notification access, needed to read Google Maps' turn-by-turn. */
    val guidanceAccess: Boolean = false,
    /** Fine location, for the map around the rider. */
    val locationGranted: Boolean = false,
    /** "Allow all the time", so the band map keeps GPS while MiNavigate is off screen. */
    val backgroundLocation: Boolean = false,
    /** Band associated as companion watch, so guidance can start the navigation service from the background. */
    val companion: Boolean = false,
) {
    val permissionsGranted get() = missingPermissions.isEmpty()
    val ready get() = permissionsGranted && bluetoothOn

    companion object {
        /**
         * Pre-S, BLUETOOTH/BLUETOOTH_ADMIN are install-time; nothing to ask for. Both S permissions sit in the
         * "Nearby devices" group, so the user sees one dialog.
         */
        val RUNTIME_PERMISSIONS: List<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
            } else emptyList()

        fun bluetoothOn(context: Context) = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

        @SuppressLint("MissingPermission") // bondedBands is only called once BLUETOOTH_CONNECT is granted.
        fun read(context: Context): BandAccess {
            val missing = RUNTIME_PERMISSIONS.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            val on = bluetoothOn(context)
            val band = if (missing.isEmpty() && on) {
                runCatching { SppTransport.bondedBands(context).firstOrNull()?.name }.getOrNull()
            } else null
            val location = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val background = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
            return BandAccess(
                missing, on, band, MapsNotificationListener.hasAccess(context), location,
                location && background, BandCompanion.isAssociated(context),
            )
        }
    }
}
