package com.minavigate.app.guidance

import android.content.Context
import android.os.SystemClock
import com.minavigate.app.BuildConfig
import com.minavigate.app.Language
import com.minavigate.app.RideLog
import com.minavigate.app.install.BandAccess
import com.minavigate.app.link.BandLink
import com.minavigate.app.link.LinkState
import com.minavigate.app.map.BandMapStreamer
import com.minavigate.app.map.LocationFeed
import com.minavigate.app.map.MapFix
import com.minavigate.app.tr
import com.minavigate.nav.Guidance
import com.minavigate.nav.GuidanceNotice
import com.minavigate.nav.HapticSettings
import com.minavigate.nav.MapsGuidance
import com.minavigate.nav.Route
import com.minavigate.nav.TurnHaptics
import com.minavigate.protocol.BandLog
import com.minavigate.protocol.Haptic
import com.minavigate.protocol.Hello
import com.minavigate.protocol.Maneuver
import com.minavigate.protocol.MapMode
import com.minavigate.protocol.NavEnd
import com.minavigate.protocol.NavFramer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the guidance relay is doing, for the UI. */
sealed interface GuidanceState {
    data object Waiting : GuidanceState
    data class Active(val turn: Guidance.Active) : GuidanceState
}

/**
 * Forwards a navigation app's turn-by-turn (read from its notification) to the band as a turn banner plus
 * vibration cues. The phone owns the haptic decisions, so settings apply without reinstalling the band app.
 */
class GuidanceRelay(
    context: Context,
    private val link: BandLink,
    private val log: (String) -> Unit,
    private val map: BandMapStreamer,
    private val locations: LocationFeed,
    private val mapMode: StateFlow<MapMode>,
    private val bandMap: StateFlow<Boolean>,
    /** Bytes sent to the band so far, for the ride log. */
    private val bandBytes: () -> Long,
) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("guidance", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val framer = NavFramer()
    private val haptics = TurnHaptics(loadSettings())

    private val _state = MutableStateFlow<GuidanceState>(GuidanceState.Waiting)
    val state = _state.asStateFlow()

    private val _settings = MutableStateFlow(haptics.settings)
    val settings = _settings.asStateFlow()

    private var last: Guidance.Active? = null
    private var lastSentKey = ""
    private var lastSentAt = 0L
    private var hapticId = 0
    /** The last cue until the band says it played it. */
    @Volatile private var cue: Haptic? = null
    private var cueAt = 0L
    @Volatile private var relinked = false
    @Volatile private var speedMps = 0f
    @Volatile private var speedAt = 0L
    private var startedLink = false
    private var pendingEnd: Job? = null
    private var pendingStop: Job? = null
    private var mapJob: Job? = null
    private var running = false

    /** True while our own route drives guidance; Google Maps' notification is then ignored. */
    @Volatile private var own = false

    /** Only the latest turn waits while the band is away: queued ones would count down old distances afterwards. */
    private val ownTurn = Channel<Guidance.Active>(Channel.CONFLATED)
    @Volatile private var ownMayBuzz = true

    init {
        scope.launch { tellLook() }
        scope.launch { for (g in ownTurn) lock.withLock { if (own) apply(g) } }
        // The band confirms each cue it plays, so on-device runs can be checked over adb.
        scope.launch { link.incoming.filterIsInstance<BandLog>().collect {
            // "hap 12 x2 long": played, so not to be sent again.
            if (it.text.startsWith("hap ${cue?.id} ")) cue = null
            if (_state.value != GuidanceState.Waiting) log("band: ${it.text}")
        } }
        scope.launch { repeatAfterCutOff() }
    }

    /** Outside a ride the band's waiting screen follows language and colours as soon as the band can be reached. */
    private suspend fun tellLook() = combine(link.state, Language.current, mapMode) { s, l, m -> (l to m).takeIf { s is LinkState.Ready } }
        .distinctUntilChanged()
        .collect { if (it != null && !running) link.send(Hello(BuildConfig.VERSION_NAME, it.first.code, it.second)) }

    fun setDistinctSides(on: Boolean) {
        val s = haptics.settings.copy(distinctSides = on)
        haptics.settings = s
        _settings.value = s
        prefs.edit().putBoolean(K_DISTINCT, on).apply()
    }

    fun onPosted(notice: GuidanceNotice) {
        if (own) return
        val g = MapsGuidance.parse(notice)
        scope.launch {
            lock.withLock {
                pendingEnd?.cancel()
                when (g) {
                    is Guidance.Active -> apply(g)
                    Guidance.Recalculating -> log("Guidance: recalculating, keeping the last turn")
                    Guidance.Unknown -> log("Guidance: unreadable notification (${notice.title?.length ?: 0} characters)")
                }
            }
        }
    }

    /** Navigation apps sometimes replace their notification; only end if it stays gone. */
    fun onRemoved() {
        if (own) return
        pendingEnd?.cancel()
        pendingEnd = scope.launch {
            delay(END_GRACE_MS)
            lock.withLock { end() }
        }
    }

    /**
     * Our own navigation takes over: turns come from [updateOwn], the band map follows [fixes] (positions snapped
     * to the route) and draws [route].
     */
    fun startOwn(route: Route, fixes: Flow<MapFix>) = scope.launch {
        lock.withLock {
            if (running && !own) end(known = false)
            own = true
            map.showRoute(route)
            ownTurn.tryReceive()
            if (!running) begin(fixes)
        }
    }

    /** A new route after leaving the old one; the band gets freshly drawn tiles. */
    fun reroutedOwn(route: Route) = map.showRoute(route)

    /** [mayBuzz] false holds vibrations back until the position can be trusted; they then come with the distance of that moment. */
    fun updateOwn(g: Guidance.Active, mayBuzz: Boolean = true) { ownMayBuzz = mayBuzz; ownTurn.trySend(g) }

    fun endOwn(arrived: Boolean) = scope.launch {
        lock.withLock {
            if (!own) return@withLock
            end(arrived)
            own = false
            map.showRoute(null)
        }
    }

    /** The band may have missed the last keyframe and cue when the channel was taken: say both again as soon as it is back. */
    private suspend fun repeatAfterCutOff() = link.state.map { it is LinkState.Ready }.distinctUntilChanged().filter { it }.collect {
        relinked = true
        lock.withLock {
            val g = last ?: return@withLock
            lastSentKey = ""
            apply(g)
            cue?.takeIf { SystemClock.elapsedRealtime() - cueAt < CUE_GOOD_MS }?.let { link.send(it) }
        }
    }

    private suspend fun apply(g: Guidance.Active) {
        if (!running) begin(locations.fixes().map(MapFix::of))
        _state.value = GuidanceState.Active(g)
        last = g

        val street = g.roundaboutExit?.let { tr("Exit $it · ${g.street}", "Lối ra $it · ${g.street}") } ?: g.street
        // -1 when the notification shows no distance (no fix yet); the band then leaves it blank.
        val distance = g.distanceM
        val mps = if (SystemClock.elapsedRealtime() - speedAt < SPEED_GOOD_MS) speedMps else 0f
        val dms = if (mps < MIN_COUNT_MPS) 0 else (mps * 10).toInt()
        val key = "${g.maneuver}|$distance|$street|${g.remainingM}|${dms > 0}"
        if (relinked) { relinked = false; framer.reset() }
        val now = SystemClock.elapsedRealtime()
        // Google Maps reposts the same text every second or so; a repeat only needs to refresh the keyframe now and then.
        val nav = NavFramer.Nav(g.maneuver, distance, street, g.remainingM.coerceAtLeast(0), g.remainingS.coerceAtLeast(0), dms)
        if ((key != lastSentKey || now - lastSentAt > RESEND_MS) && !framer.known(nav)) {
            lastSentKey = key
            lastSentAt = now
            val sent = link.send(framer.frame(nav))
            // The next frame must not build on one the band never got.
            if (sent.isFailure) { framer.reset(); lastSentKey = "" }
        }
        if (own && !ownMayBuzz) return
        haptics.update(g.maneuver, g.distanceM, g.street, g.turnAtM)?.let { c ->
            log("Guidance: buzz ${c.stage} x${c.pulses} ${if (c.long) "long" else "short"} (${g.maneuver} in $distance m)")
            val h = Haptic(++hapticId, c.pulses, c.long)
            cue = h
            cueAt = SystemClock.elapsedRealtime()
            link.send(h)
        }
    }

    private fun begin(fixes: Flow<MapFix>) {
        running = true
        log(if (own) "Guidance: started (own route)" else "Guidance: started")
        framer.reset()
        haptics.reset()
        lastSentKey = ""
        pendingStop?.cancel()
        val s = link.state.value
        if (s !is LinkState.Ready && s !is LinkState.Connecting) {
            startedLink = true
            scope.launch { link.start() }
        }
        startMap(fixes)
    }

    /**
     * Takes the band while the user is still choosing a route: HyperOS wants it back 2, 4 and 8 s after losing it and then
     * only once a minute, so the ride starts in the quiet part. Given back if no ride follows.
     */
    fun prepare() = scope.launch {
        lock.withLock {
            if (running) return@withLock
            val s = link.state.value
            if (s is LinkState.Idle || s is LinkState.Failed) { startedLink = true; scope.launch { link.start() } }
            if (startedLink) releaseAfter(CHOOSING_MS)
        }
    }

    /** Hand the band back to Mi Fitness, unless another route starts soon. */
    private fun releaseAfter(ms: Long) {
        pendingStop?.cancel()
        pendingStop = scope.launch {
            delay(ms)
            lock.withLock {
                if (!running) {
                    startedLink = false
                    link.stop()
                    log("Guidance: released the band")
                }
            }
        }
    }

    /** GPS map on the band while guidance runs, as G Navigation does; turns alone still work without location. */
    private fun startMap(fixes: Flow<MapFix>) {
        if (mapJob?.isActive == true) return
        if (!locations.granted()) { log("Guidance: no location permission, band shows the turn card only"); return }
        NavigationService.start(appContext, log)
        mapJob = scope.launch {
            launch { while (true) { RideLog.phone(appContext, bandBytes()); delay(60_000) } }
            launch {
                while (true) {
                    delay(RELINK_MS)
                    // Turned off by the user: asking every 15 s went on for 1 h 40 min (2026-12-24).
                    if (link.state.value is LinkState.Failed && BandAccess.bluetoothOn(appContext)) { log("Guidance: band link had given up, trying again"); link.start() }
                }
            }
            map.run(fixes.onEach { speedMps = it.speedMps; speedAt = it.atMs }, mapMode, bandMap)
        }
    }

    private fun stopMap() {
        mapJob?.cancel()
        mapJob = null
        NavigationService.stop(appContext)
    }

    /** [known]: whether the rider arrived; null: guess from Google Maps' last turn, since its notification just disappears on arrival. */
    private suspend fun end(known: Boolean? = null) {
        running = false
        val g = last ?: run { stopMap(); return }
        last = null
        _state.value = GuidanceState.Waiting
        // Google Maps drops its notification on arrival; close enough to the last turn counts as arriving.
        val arrived = known ?: (g.maneuver == Maneuver.ARRIVE || g.distanceM in 0..ARRIVE_RADIUS_M)
        log("Guidance: ended (${if (arrived) "arrived" else "cancelled"}), ${map.tilesSent} map tiles sent")
        stopMap()
        if (arrived) haptics.arrival()?.let { link.send(Haptic(++hapticId, it.pulses, it.long)) }
        link.send(NavEnd)
        if (startedLink) releaseAfter(RELEASE_AFTER_MS)
    }

    private fun loadSettings() = HapticSettings(distinctSides = prefs.getBoolean(K_DISTINCT, false))

    companion object {
        const val END_GRACE_MS = 750L
        /** Later than this a buzz would belong to a place already passed. */
        private const val CUE_GOOD_MS = 6_000L
        private const val SPEED_GOOD_MS = 3_000L
        private const val MIN_COUNT_MPS = 1.5f
        private const val CHOOSING_MS = 180_000L
        private const val RELINK_MS = 15_000L
        const val RESEND_MS = 5_000L
        const val ARRIVE_RADIUS_M = 200
        const val RELEASE_AFTER_MS = 30_000L
        private const val K_DISTINCT = "distinct_sides"
    }
}
