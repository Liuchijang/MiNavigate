package com.minavigate.app.install

import android.annotation.SuppressLint
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.minavigate.app.tr

/**
 * Associates the band with MiNavigate through CompanionDeviceManager, as G Navigation does. A companion app may
 * start its foreground service from the background (Android 12+ refuses that otherwise, measured 2026-12-21), so
 * the band map can start when Google Maps begins navigating while MiNavigate is not on screen.
 */
object BandCompanion {
    fun isAssociated(context: Context): Boolean {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) cdm.myAssociations.isNotEmpty()
        else @Suppress("DEPRECATION") cdm.associations.isNotEmpty()
    }

    /** Asks the system to show its pairing dialog for the bonded band; [launch] starts that dialog. */
    @SuppressLint("MissingPermission") // Called only after BLUETOOTH_CONNECT is granted (BandAccess.ready).
    fun associate(context: Context, launch: (IntentSender) -> Unit, failed: (String) -> Unit) {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return failed(tr("No companion device service", "Máy không hỗ trợ liên kết thiết bị"))
        val band = SppTransport.bondedBands(context).firstOrNull() ?: return failed(tr("Pair the band in Mi Fitness first", "Hãy ghép đôi đồng hồ trong Mi Fitness trước"))
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(band.address).build())
            .setSingleDevice(true)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setDeviceProfile(AssociationRequest.DEVICE_PROFILE_WATCH) }
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.associate(request, context.mainExecutor, object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) = launch(intentSender)
                override fun onAssociationCreated(associationInfo: AssociationInfo) {}
                override fun onFailure(error: CharSequence?) = failed(error?.toString() ?: tr("Band not found", "Không tìm thấy đồng hồ"))
            })
        } else {
            @Suppress("DEPRECATION")
            cdm.associate(request, object : CompanionDeviceManager.Callback() {
                @Deprecated("Replaced by onAssociationPending on 33+")
                override fun onDeviceFound(chooserLauncher: IntentSender) = launch(chooserLauncher)
                override fun onFailure(error: CharSequence?) = failed(error?.toString() ?: tr("Band not found", "Không tìm thấy đồng hồ"))
            }, Handler(Looper.getMainLooper()))
        }
    }
}
