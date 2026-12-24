package com.minavigate.app.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import com.minavigate.app.RideLog
import com.minavigate.nav.FixChooser
import com.minavigate.nav.LatLon
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

/**
 * Phone position for the map. Uses the platform LocationManager rather than Play Services' fused client, so the
 * app needs no Google dependency.
 */
class LocationFeed(private val context: Context) {
    fun granted() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Last fix any provider knows, for biasing search; null without permission or history. */
    @SuppressLint("MissingPermission")
    fun lastKnown(): LatLon? {
        if (!granted()) return null
        val lm = context.getSystemService(LocationManager::class.java)
        return lastOf(lm)?.let { LatLon(it.latitude, it.longitude) }
    }

    /** The one that can be trusted most by now: a sharp old fix may be further off than a rough new one. */
    @SuppressLint("MissingPermission")
    private fun lastOf(lm: LocationManager): Location? {
        val now = SystemClock.elapsedRealtimeNanos()
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .minByOrNull { FixChooser.doubtM(it.accuracy.toDouble(), (now - it.elapsedRealtimeNanos) / 1_000_000) }
    }

    /**
     * The last known place at once, then live fixes: satellites whenever they answer, network positions otherwise
     * ([FixChooser]). Registered again until something live arrives: HyperOS left a registration made right after the
     * user granted location "inactive" with no fixes until the app restarted (2026-12-21).
     */
    @SuppressLint("MissingPermission") // Callers check granted() first; a revoked grant just ends the flow.
    fun fixes(intervalMs: Long = 1_000): Flow<Location> = callbackFlow {
        val lm = context.getSystemService(LocationManager::class.java)
        val chooser = FixChooser()
        var live = false
        var from: String? = null
        lastOf(lm)?.let { trySend(it) }
        fun listener(satellite: Boolean) = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                live = true
                if (!chooser.accept(satellite, l.elapsedRealtimeNanos / 1_000_000)) return
                val source = if (satellite) "satellites" else "network"
                if (source != from) { from = source; RideLog.d("LocationFeed", "position from $source, ${l.accuracy.toInt()} m") }
                trySend(l)
            }
            // Android 10 and older call these; without a body they crash there.
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        val gps = listener(true)
        val other = listener(false)
        val fallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.hasProvider(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER
        else LocationManager.NETWORK_PROVIDER
        fun register(provider: String, l: LocationListener) {
            if (provider !in lm.allProviders) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val r = LocationRequest.Builder(intervalMs).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build()
                lm.requestLocationUpdates(provider, r, context.mainExecutor, l)
            } else lm.requestLocationUpdates(provider, intervalMs, 0f, l, Looper.getMainLooper())
        }
        launch {
            try {
                while (true) {
                    register(LocationManager.GPS_PROVIDER, gps)
                    register(fallback, other)
                    delay(FIRST_FIX_RETRY_MS)
                    if (live) break
                    lm.removeUpdates(gps); lm.removeUpdates(other)
                }
            } catch (e: SecurityException) {
                close(e)
            }
        }
        awaitClose { lm.removeUpdates(gps); lm.removeUpdates(other) }
    }

    private companion object {
        /** Not shorter: starting the satellites over throws away what they have found so far. */
        const val FIRST_FIX_RETRY_MS = 20_000L
    }
}
