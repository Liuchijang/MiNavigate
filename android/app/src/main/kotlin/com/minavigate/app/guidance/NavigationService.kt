package com.minavigate.app.guidance

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.minavigate.app.MiNavApp
import com.minavigate.app.R
import com.minavigate.app.tr
import com.minavigate.app.ui.MainActivity

/**
 * Holds foreground status while guidance runs. Android throttles location for background apps to a few fixes an
 * hour; as a foreground service of type location we keep 1 Hz GPS for the band map with the screen off. The
 * streaming itself lives in [GuidanceRelay]; this service only exists to be foreground.
 */
class NavigationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private var wake: PowerManager.WakeLock? = null

    override fun onDestroy() {
        wake?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as MiNavApp
        try {
            val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(ID, notification(), types)
            else startForeground(ID, notification())
            // Positions go out between fixes too; with the screen off the phone slept up to 38 s at a time (2026-12-23).
            if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MiNavigate:ride").also { it.acquire(MAX_RIDE_MS) }
            app.log("Navigation service: foreground")
        } catch (e: Exception) {
            // Location type needs the permission and, from the background, an exemption; without it the map still
            // runs but Android may throttle fixes.
            app.log("Navigation service: not foreground (${e.javaClass.simpleName}: ${e.message})")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Navigation on band", "Chỉ đường trên đồng hồ"), NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(tr("Showing directions on your band", "Đang chỉ đường trên đồng hồ"))
            .setContentText(tr("Map and turns from Google Maps", "Bản đồ và các chỗ rẽ"))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val ID = 7
        private const val MAX_RIDE_MS = 6 * 3_600_000L
        private const val CHANNEL = "navigation"

        fun start(context: Context, log: (String) -> Unit) {
            // Android 12+ refuses some background starts; guidance and the map keep working without it.
            runCatching { context.startForegroundService(Intent(context, NavigationService::class.java)) }
                .onFailure { log("Navigation service: start refused (${it.javaClass.simpleName})") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NavigationService::class.java))
        }
    }
}
