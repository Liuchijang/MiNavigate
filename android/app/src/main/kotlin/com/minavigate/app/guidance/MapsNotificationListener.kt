package com.minavigate.app.guidance

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.minavigate.app.MiNavApp
import com.minavigate.nav.GuidanceNotice
import com.minavigate.nav.MapsGuidance

/**
 * Reads Google Maps' ongoing navigation notification. Being a bound notification listener also keeps our
 * process alive while Google Maps navigates, which the band link needs.
 */
class MapsNotificationListener : NotificationListenerService() {
    private val relay get() = (application as MiNavApp).guidance
    private var guidanceKey: String? = null
    private val handler = Handler(Looper.getMainLooper())

    /**
     * HyperOS once kept this listener bound but stopped delivering posts after a reinstall (2026-12-21): Maps
     * navigated for 80 s with no callback until the listener was toggled. Polling the active list while idle
     * catches guidance that started without a callback.
     */
    private val sweep = object : Runnable {
        override fun run() {
            if (guidanceKey == null) {
                runCatching { activeNotifications }.getOrNull()?.firstOrNull(::isGuidance)?.let {
                    log("Guidance found by sweep, no post callback")
                    onNotificationPosted(it)
                }
            }
            handler.postDelayed(this, SWEEP_MS)
        }
    }

    private fun log(line: String) = (application as MiNavApp).log(line)

    override fun onListenerConnected() {
        connected = true
        log("Notification listener connected")
        // Navigation may already be running when access is granted or the app restarts.
        runCatching { activeNotifications }.getOrNull()?.forEach(::onNotificationPosted)
        handler.removeCallbacks(sweep)
        handler.postDelayed(sweep, SWEEP_MS)
    }

    override fun onListenerDisconnected() {
        connected = false
        handler.removeCallbacks(sweep)
        log("Notification listener disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!isGuidance(sbn)) return
        if (sbn.key != guidanceKey) log("Guidance notification from ${sbn.packageName}")
        guidanceKey = sbn.key
        relay.onPosted(noticeOf(sbn))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.key != guidanceKey) return
        guidanceKey = null
        relay.onRemoved()
    }

    private fun isGuidance(sbn: StatusBarNotification) =
        sbn.packageName == MapsGuidance.GOOGLE_MAPS && sbn.isOngoing &&
            sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE) != null

    private fun noticeOf(sbn: StatusBarNotification): GuidanceNotice {
        val x = sbn.notification.extras
        return GuidanceNotice(
            title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            subText = x.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            // Literal keys: these extras are newer than our compileSdk constants on some builds.
            shortCriticalText = x.getCharSequence("android.shortCriticalText")?.toString(),
            progress = x.getInt(Notification.EXTRA_PROGRESS, 0),
            progressMax = x.getInt(Notification.EXTRA_PROGRESS_MAX, 0),
            postedAtMs = sbn.postTime,
        )
    }

    companion object {
        private const val SWEEP_MS = 10_000L

        /** Whether an instance in this process is connected; the app rebinds when it is not. */
        @Volatile var connected = false
            private set

        fun hasAccess(context: Context): Boolean {
            val me = ComponentName(context, MapsNotificationListener::class.java).flattenToString()
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            return enabled.split(':').any { it == me }
        }
    }
}
