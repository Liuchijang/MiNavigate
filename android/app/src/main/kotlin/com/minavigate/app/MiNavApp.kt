package com.minavigate.app

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.util.Log
import com.minavigate.app.guidance.GuidanceRelay
import com.minavigate.app.guidance.MapsNotificationListener
import com.minavigate.app.install.BandAppManager
import com.minavigate.app.install.CredentialStore
import com.minavigate.app.link.DirectBandLink
import com.minavigate.app.link.SwitchBandLink
import com.minavigate.app.link.XmsBandLink
import com.minavigate.app.map.BandMapStreamer
import com.minavigate.app.map.LocationFeed
import com.minavigate.app.map.MapSettings
import com.minavigate.app.nav.OwnNavigation
import com.minavigate.app.render.MapStyles
import com.minavigate.app.render.SheetRenderer
import com.minavigate.nav.BandBudget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

class MiNavApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RideLog.open(this)
        Language.load(this)
        MapLibre.getInstance(this)
        // HyperOS did not rebind the listener after an app update (2026-12-21), which silently stops guidance. An
        // unconditional rebind at start-up raced the system's own bind and left the listener never connected
        // (same day), so only ask when it has not connected by itself.
        val main = Handler(Looper.getMainLooper())
        main.postDelayed({
            if (!needsRebind()) return@postDelayed
            log("Notification listener not connected; asking for a rebind")
            runCatching { NotificationListenerService.requestRebind(listener) }.onFailure { log("Listener rebind failed: ${it.message}") }
            // HyperOS ignored requestRebind too (2026-12-21); re-enabling our own component makes it bind again.
            main.postDelayed({
                if (!needsRebind()) return@postDelayed
                log("Notification listener still not connected; toggling the component")
                val pm = packageManager
                pm.setComponentEnabledSetting(listener, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                pm.setComponentEnabledSetting(listener, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
            }, REBIND_AFTER_MS)
        }, REBIND_AFTER_MS)
    }

    /** To logcat, so on-device runs can be read over adb, and to the ride log. Lines never carry the auth key. */
    fun log(line: String) {
        Log.i("MiNav", line)
        RideLog.add(line)
    }

    /** The band's own key, from the user's Mi Fitness log export. */
    val credentials: CredentialStore by lazy { CredentialStore(this) }

    val locations: LocationFeed by lazy { LocationFeed(this) }

    /**
     * App-wide so guidance from the notification listener and the screens share one session: the band has a single
     * SPP channel, and two sessions would keep kicking each other off it.
     */
    val directLink: DirectBandLink by lazy { DirectBandLink(this, credentials::load, ::log, bandBudget::add) }

    /** What everything but the installer talks through. Through Mi Fitness first: no lost connection in 70 s where our own channel lost 18 (2026-12-23). */
    val bandLink: SwitchBandLink by lazy {
        val mi = XmsBandLink(this, { credentials.load()?.did }, ::log, bandBudget::add)
        SwitchBandLink(directLink, mi, scope, ::log) { linkPrefs.getBoolean("mi_fitness", true) }
    }
    private val linkPrefs by lazy { getSharedPreferences("band_link", MODE_PRIVATE) }
    fun setViaMiFitness(on: Boolean) = linkPrefs.edit().putBoolean("mi_fitness", on).apply()

    /** Message bytes since the band last restarted; the map stops before they make it restart. */
    val bandBudget: BandBudget by lazy {
        val prefs = getSharedPreferences("band_budget", MODE_PRIVATE)
        BandBudget(prefs.getLong("used", 0)) { prefs.edit().putLong("used", it).apply() }
    }

    /** The user wants the map on the band and the band can still take it. */
    val bandMapShown: StateFlow<Boolean> by lazy {
        val allowed = bandBudget.mapAllowed
        scope.launch { allowed.drop(1).collect { log(if (it) "Band map available again" else "Band map stopped: the band must restart before it takes more map data") } }
        combine(mapSettings.bandMap, allowed) { want, ok -> want && ok }
            .stateIn(scope, SharingStarted.Eagerly, mapSettings.bandMap.value && allowed.value)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Installs, updates and removes the app on the band; shares the link's channel. */
    val bandApp: BandAppManager by lazy { BandAppManager(this, directLink, credentials::load, ::log) }

    val mapSettings: MapSettings by lazy { MapSettings(this) }

    val guidance: GuidanceRelay by lazy {
        GuidanceRelay(
            this, bandLink, ::log,
            BandMapStreamer(bandLink, bandRenderer, ::log),
            locations,
            mapSettings.mode,
            bandMapShown,
            { bandBudget.used.value },
        )
    }

    /** Our own routes (G Navigation's main mode), sharing the relay with the Google Maps mode. */
    val ownNav: OwnNavigation by lazy { OwnNavigation(guidance, locations, mapSettings.vehicle, ::log) }

    /** Light (liberty) and G-Navigation-like dark map styles, shared by the phone map and the band tiles. */
    val mapStyles: MapStyles by lazy { MapStyles(cacheDir, ::log) }

    /** Band tiles in the phone map's own MapLibre style. */
    val bandRenderer: SheetRenderer by lazy { SheetRenderer(this, { mode, text, detailed -> mapStyles.json(mode, forBand = true, text, detailed) }, ::log, { bandBudget.detailed }) }

    private val listener by lazy { ComponentName(this, MapsNotificationListener::class.java) }

    private fun needsRebind() = MapsNotificationListener.hasAccess(this) && !MapsNotificationListener.connected

    private companion object {
        const val REBIND_AFTER_MS = 15_000L
    }
}
