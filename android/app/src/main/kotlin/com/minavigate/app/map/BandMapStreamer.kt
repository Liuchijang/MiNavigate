package com.minavigate.app.map

import android.os.SystemClock
import com.minavigate.app.BuildConfig
import com.minavigate.app.Language
import com.minavigate.app.RideLog
import com.minavigate.app.link.BandLink
import com.minavigate.app.link.LinkState
import com.minavigate.app.render.SheetRenderer
import com.minavigate.nav.BandScreen
import com.minavigate.nav.FreeRoad
import com.minavigate.nav.Geo
import com.minavigate.nav.HeadingHold
import com.minavigate.nav.HeadingPlan
import com.minavigate.nav.LatLon
import com.minavigate.nav.Route
import com.minavigate.nav.RouteSpot
import com.minavigate.nav.RouteTrail
import com.minavigate.nav.SeenArea
import com.minavigate.nav.TilePlanner
import com.minavigate.nav.TrailEraser
import com.minavigate.nav.WayFramer
import com.minavigate.protocol.BandMessage
import com.minavigate.protocol.DropTiles
import com.minavigate.protocol.Hello
import com.minavigate.protocol.HelloAck
import com.minavigate.protocol.MapMode
import com.minavigate.protocol.MapPatch
import com.minavigate.protocol.MapSpace
import com.minavigate.protocol.Pos
import com.minavigate.protocol.Protocol
import com.minavigate.protocol.Receipt
import com.minavigate.protocol.ShowText
import com.minavigate.protocol.TileChunker
import com.minavigate.protocol.TileKey
import com.minavigate.protocol.Way
import com.minavigate.protocol.WebMercator
import java.util.Base64
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the band's heading-up map in step with the rider. Two jobs run side by side: positions (small, twice a
 * second, moved forward to where the rider is by now) and tiles (large, prefetched along the route). The map turns
 * by naming another [MapSpace] in the position, which happens once the band holds that space's screen.
 */
class BandMapStreamer(
    private val link: BandLink,
    private val renderer: SheetRenderer,
    private val log: (String) -> Unit,
    private val zoom10: Int = ZOOM10,
) {
    /** What the tiles show; every change gets a new version, and so new tile ids. */
    private data class Look(val mode: MapMode, val route: Route?, val version: Int)

    private val lock = Any()
    private val bandHas = LinkedHashSet<String>()
    private val triedAt = HashMap<String, Long>()
    @Volatile private var wanted: List<TileKey> = emptyList()
    /** Those of [wanted] that cannot wait; null when all go out at once (standing, or no route to plan by). */
    @Volatile private var soon: Set<TileKey>? = null
    @Volatile private var calmUntil = 0L
    /** The band turns its map until then; a tile taken in meanwhile stops it for up to 0.9 s (2026-12-24). */
    @Volatile private var turningUntil = 0L
    @Volatile private var look = Look(MapMode.DARK, null, 0)
    private var plan: Pair<Route, HeadingPlan>? = null
    /** For tiles sent on the route: only the part that will come on screen. */
    private var seen: Pair<HeadingPlan, SeenArea>? = null
    /** Version whose tiles have blank parts, which show once the rider leaves the route. */
    @Volatile private var cutVersion = -1

    /** The rider on the route; [onRoute] false once off it, when the last spot still says what was driven. */
    private data class Ride(val plan: HeadingPlan, val spot: RouteSpot, val space: MapSpace, val onRoute: Boolean, val fix: MapFix)
    @Volatile private var ride: Ride? = null
    private val eraser = TrailEraser(zoom10)
    /** What the band app can do; null until it has said hello. */
    @Volatile private var caps: List<String>? = null
    // Not from 0 after an app restart: the band must never get a new picture under the name of one it is showing.
    private var patchId = (System.currentTimeMillis() / 1000 % PATCH_WRAP).toInt()
    private var patchAfter = 0L
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val wakeTiles = Channel<Unit>(Channel.CONFLATED)
    @Volatile var tilesSent = 0
        private set

    /** Draws [r] into the tiles from now on. */
    fun showRoute(r: Route?) = change { it.copy(route = r) }

    private fun change(f: (Look) -> Look) {
        synchronized(lock) { look = f(look).copy(version = (look.version + 1) % VERSION_WRAP) }
        wake.trySend(Unit)
    }

    /**
     * While [showMap] is false the band shows text and gets neither tiles nor positions: every byte brings its next
     * restart closer (BandBudget). Switching back shows the map once its tiles are there.
     */
    suspend fun run(fixes: Flow<MapFix>, mode: StateFlow<MapMode>, showMap: StateFlow<Boolean>): Unit = coroutineScope {
        synchronized(lock) { bandHas.clear(); triedAt.clear() }
        caps = null
        var helloAt = 0L
        launch(start = CoroutineStart.UNDISPATCHED) {
            link.incoming.collect { m ->
                if (m is Receipt) {
                    synchronized(lock) { bandHas.clear(); bandHas += m.kept }
                    wake.trySend(Unit); wakeTiles.trySend(Unit)
                    // A hello sent while the band app is still starting gets lost (2026-12-22), and with it what the
                    // app can do. A receipt proves it is up now, so ask again.
                    val now = SystemClock.elapsedRealtime()
                    if (caps == null && now - helloAt > HELLO_AGAIN_MS) { helloAt = now; launch { link.send(hello(mode.value)) } }
                } else if (m is HelloAck) {
                    if (caps == null) log("Band app ${m.appVersion} can: ${m.caps.joinToString()}")
                    caps = m.caps
                    if (m.protocol != Protocol.VERSION) log("Band app ${m.appVersion} is too old for this map; update it in Settings")
                }
            }
        }
        launch { mode.collect { m -> if (m != look.mode) change { it.copy(mode = m) } } }
        // Also after a switch in the middle of a ride.
        launch { combine(Language.current, mode, ::Pair).collect { (l, m) -> link.send(hello(m, l.code)) } }
        launch { sendTiles(showMap) }

        var fix: MapFix? = null
        launch { fixes.collect { fix = it; wake.trySend(Unit) } }
        launch { showMap.collect { wake.trySend(Unit) } }
        sendPositions(showMap) { fix }
    }

    private suspend fun sendPositions(showMap: StateFlow<Boolean>, latest: () -> MapFix?) = coroutineScope {
        val hold = HeadingHold()
        val feed = FeedLog(TAG)
        val roads = WayFramer()
        var shown: MapSpace? = null
        var turnAskedAt = 0L
        var turnM = 0.0
        var turnRoute: Route? = null
        var seq = 0
        var lastSent: Pos? = null
        var lastSentAt = 0L
        var lastWay: Way? = null
        var lastSpace: MapSpace? = null
        var lastWayRoute: Any? = null
        var toldStop = false
        var toldText = false
        // A ride starts on the map at once, even while its first tiles are on their way (user, 2026-12-22).
        var mapOpen = true
        var openAskedAt = 0L
        var offSince = 0L
        var free: FreeRoad? = null
        var freeAt = 0L
        while (isActive) {
            withTimeoutOrNull(TICK_MS) { wake.receive() }
            // Work out the position once the band can hear it; one made before a cut-off would arrive seconds old.
            if (awaitLink()) roads.reset()
            val map = showMap.value
            if (!map) roads.reset()
            if (map) toldText = false
            else if (!toldText) { toldText = link.send(ShowText).isSuccess; lastSent = null }
            val f = latest() ?: continue
            val now = SystemClock.elapsedRealtime()
            // A reroute brings new tiles within seconds; without one (no network) the cut ones must not stay.
            if (f.spot != null || cutVersion != look.version) offSince = 0L
            else if (offSince == 0L) offSince = now
            else if (now - offSince > WHOLE_AFTER_MS) { offSince = 0L; change { it }; RideLog.d(TAG, "off the route: whole tiles from now on") }
            val l = look
            val spot = f.spot?.let { RouteSpot(it.route, f.alongAt(now + LINK_MS) ?: it.alongM) }
            // Without a route the band rides straight on from the last fix, and turns its map by itself just the same.
            if (spot == null && caps?.contains("way") == true) {
                val r = free ?: FreeRoad(zoom10, shown ?: MapSpace(hold.update(f.bearingDeg), l.version)).also { free = it; freeAt = 0L; lastSent = null }
                val mps = f.movingMps(now)
                ride = ride?.takeIf { it.spot.route === l.route }?.copy(onRoute = false)
                val late = now - lastSentAt >= WAY_EVERY_MS
                var news = false
                if (f.atMs != freeAt || mps == 0.0 && r.moving) {
                    freeAt = f.atMs
                    // Not from the speed of now: once a fix is too old to ride on, the rider stops there and does not go back to it.
                    val goneM = if (f.speedMps < MapFix.MIN_PREDICT_MPS) 0.0 else f.speedMps * (now + LINK_MS - f.atMs).coerceIn(0, FREE_PREDICT_MS) / 1000.0
                    news = r.fix(f.bearingDeg?.let { Geo.ahead(f.at, it.toDouble(), goneM) } ?: f.at, f.bearingDeg?.toDouble(), mps, now, force = late)
                }
                r.candidate?.let { if (turnAskedAt == 0L) turnAskedAt = now }
                var ready = false
                if (r.turn(now, l.version) { s, p -> bandHasScreen(s, p).also { ready = it } }) {
                    RideLog.d(TAG, "free turn after ${if (turnAskedAt == 0L) 0 else now - turnAskedAt} ms, ready=$ready")
                    news = true
                }
                if (r.candidate == null) turnAskedAt = 0L
                shown = r.space
                hold.set(r.space.heading5)
                wanted = r.tiles(now, l.version)
                soon = null
                wakeTiles.trySend(Unit)
                if (!map) { mapOpen = false; openAskedAt = 0L; continue }
                if (!mapOpen) {
                    if (openAskedAt == 0L) openAskedAt = now
                    if (r.pose(r.alongAt(now))?.let { bandHasScreen(r.space, it) } != true && now - openAskedAt < MAX_OPEN_WAIT_MS) continue
                    mapOpen = true
                }
                if (!news && !late && lastSent != null) continue
                val way = r.way(now) ?: continue
                lastSentAt = now
                // Joining a route again starts with a fresh message.
                lastWay = null
                lastWayRoute = null
                lastSent = NOTHING_YET
                if (link.send(roadFrame(roads, way, now) { way }).isSuccess) feed.sent(if (mps == 0.0) Long.MAX_VALUE else FreeRoad.HORIZON_MS) else { lastSent = null; roads.reset() }
                continue
            }
            free = null
            val at = spot?.let { it.route.pointAt(it.alongM) } ?: f.at
            val rides = spot != null && caps?.contains("way") == true
            // Stopping at a corner takes the lead away again; without this the map turned back and forth there (2026-12-23).
            // A band that rides the road by itself changes maps by itself, too.
            val leadM = if (rides) 0.0 else turnLeadM(f)
            if (spot != null) turnM = TilePlanner.turnPoint(turnM.takeIf { turnRoute === spot.route }, spot.alongM, leadM).also { turnRoute = spot.route }
            val heading = spot?.let { planOf(it.route).headingAt(turnM).also(hold::set) } ?: hold.update(f.bearingDeg)
            val target = MapSpace(heading, l.version)
            wanted = if (spot != null) TilePlanner.ahead(planOf(spot.route), spot, f.speedMps, zoom10, l.version)
            else TilePlanner.straight(target, at, f.speedMps, zoom10)
            soon = if (spot != null && f.movingMps(now) > 0) TilePlanner.ahead(planOf(spot.route), spot, f.speedMps, zoom10, l.version, lookaheadS = TilePlanner.SOON_S).toSet() else null

            if (shown != target) {
                // Turning before the new tiles are there would show black, so hold the old view, but only briefly:
                // after an unplanned turn an arrow pointing the wrong way is worse than a map still filling in.
                if (turnAskedAt == 0L) turnAskedAt = now
                val ready = bandShows(target, at)
                if (ready || shown == null || rides || !mapOpen || now - turnAskedAt > MAX_TURN_WAIT_MS) {
                    if (shown != null) RideLog.d(TAG, "turn ${shown.id} -> ${target.id} after ${now - turnAskedAt} ms, ready=$ready")
                    val deg = shown?.let { abs(Geo.turnDeg(it.headingDeg, target.headingDeg)) } ?: 0.0
                    if (deg > 0 && ready && !rides) turningUntil = now + TURN_MS + (deg * TURN_DEG_MS).toLong()
                    shown = target
                }
            }
            if (shown == target) turnAskedAt = 0L
            val space = shown ?: target
            val (u, v) = TilePlanner.grid(space, at, zoom10)
            ride = if (spot != null) Ride(planOf(spot.route), spot, space, true, f) else ride?.takeIf { it.spot.route === l.route }?.copy(onRoute = false)
            wakeTiles.trySend(Unit)
            if (!map) { mapOpen = false; openAskedAt = 0L; continue }
            if (!mapOpen) {
                // Back from text: the first position switches the band to the map, which would be black without tiles.
                if (openAskedAt == 0L) openAskedAt = now
                val ready = bandShows(space, at)
                if (!ready && now - openAskedAt < MAX_OPEN_WAIT_MS) continue
                mapOpen = true
            }
            val mps = f.movingMps(now)
            val (vu, vv) = when {
                mps == 0.0 -> 0.0 to 0.0
                spot != null -> TilePlanner.gridSpeed(spot.route, space, spot.alongM, mps, zoom10)
                else -> 0.0 to -mps / WebMercator.metersPerPixel(at.lat, zoom10)
            }
            val glideMs = if (spot != null && mps > 0) TilePlanner.glideMs(planOf(spot.route), spot, mps) else FREE_GLIDE_MS
            val pos = Pos(space.id, u.roundToInt(), v.roundToInt(), (now - f.atMs).toInt().coerceIn(0, MAX_AGE_MS), 0, vu.roundToInt(), vv.roundToInt(),
                glideMs)
            // Unchanged positions only need to keep the band's map from being considered stale.
            val same = lastSent?.let { it.space == pos.space && it.u == pos.u && it.v == pos.v } ?: false
            // The band glides on at the last speed, so a stop has to be told once: the same place again.
            if (same && toldStop && now - lastSentAt < KEEPALIVE_MS) continue
            if (same && !toldStop && now - lastSentAt < STOP_AFTER_MS) continue
            // The band rides on by itself; news it does not need only makes it stutter (15-28 ms each, 2026-12-24).
            val told = lastWay.takeIf { rides && lastSent != null && lastWayRoute === spot!!.route && lastSpace?.version == l.version }
            val turns = told != null && busy()
            if (told != null && now - lastSentAt < (if (turns) WAY_TURNING_MS else WAY_EVERY_MS) && (mps == 0.0) == (told.speedDms == 0) && abs(told.speedDms / 10.0 - mps) < WAY_OFF_MPS &&
                abs((told.alongDm + told.speedDms * (now - lastSentAt) / 1000.0) / 10 - spot!!.alongM) < (if (turns) WAY_TURNING_OFF_M else WAY_OFF_M)) continue
            toldStop = same
            lastSent = pos
            lastSentAt = now
            lastSpace = target
            val way = if (rides) TilePlanner.way(planOf(spot!!.route), spot, mps, zoom10, l.version) else null
            lastWay = way
            lastWayRoute = spot?.route
            val msg = way?.let { roadFrame(roads, it, now) { TilePlanner.way(planOf(spot!!.route), spot, mps, zoom10, l.version, WayFramer.SPARE_S) } }
                ?: pos.copy(seq = seq++ % SEQ_WRAP)
            if (link.send(msg).isSuccess) feed.sent(if (mps == 0.0) Long.MAX_VALUE else if (rides) BAND_RIDES_MS else glideMs.toLong()) else { lastSent = null; roads.reset() }
        }
    }

    private fun roadFrame(roads: WayFramer, fresh: Way, now: Long, long: () -> Way): BandMessage =
        if (caps?.contains("on") == true) roads.frame(fresh, now, long) else fresh

    /** Whether the band is turning its map quickly right now: whatever arrives then makes it stutter. Not when it needs a tile soon. */
    private fun busy(): Boolean {
        val r = ride?.takeIf { it.onRoute && caps?.contains("way") == true } ?: return false
        val now = SystemClock.elapsedRealtime()
        val along = r.fix.alongAt(now) ?: r.spot.alongM
        val mps = r.fix.movingMps(now)
        if (mps == 0.0 || soon?.any { synchronized(lock) { it.id !in bandHas } } == true) return false
        // From just before the turn until the new map stands: the band draws it without stops only while nothing arrives.
        val here = r.plan.roadDeg(along)
        return QUIET_S.any { abs(Geo.turnDeg(here, r.plan.roadDeg(along + mps * it))) > BUSY_DEG }
    }

    /** Whether the band holds every tile of [space] that is on screen, above the panel, with the rider at [at]. */
    private fun bandShows(space: MapSpace, at: LatLon): Boolean {
        val (u, v) = TilePlanner.grid(space, at, zoom10)
        val screen = TilePlanner.screen(space, u, v, BandScreen.BAND_9.clear)
        return synchronized(lock) { screen.all { it.id in bandHas } }
    }

    private fun bandHasScreen(space: MapSpace, p: FreeRoad.Pose): Boolean {
        val (u, v) = space.toGrid(p.x, p.y)
        val screen = TilePlanner.screen(space, u, v, BandScreen.BAND_9.clear, -HeadingPlan.lean(Geo.turnDeg(space.headingDeg, p.deg)))
        return synchronized(lock) { screen.all { it.id in bandHas } }
    }

    /** The band's answer for [id]; listening from now on, so ask before sending. Null when none comes in time. */
    private fun CoroutineScope.receiptOf(id: String): Deferred<Receipt?> = async(start = CoroutineStart.UNDISPATCHED) {
        withTimeoutOrNull(RECEIPT_TIMEOUT_MS) { link.incoming.filterIsInstance<Receipt>().first { it.id == id } }
    }

    /** True when it had to wait: the band app may have started anew. */
    private suspend fun awaitLink(): Boolean {
        if (link.state.value is LinkState.Ready) return false
        link.state.first { it is LinkState.Ready }
        return true
    }

    /** Turn a moment early: the band needs that long to decode the new screen. */
    private fun turnLeadM(f: MapFix) = if (f.speedMps < MapFix.MIN_PREDICT_MPS) 0.0 else f.speedMps * TURN_LEAD_S

    private fun planOf(r: Route): HeadingPlan =
        plan?.takeIf { it.first === r }?.second ?: HeadingPlan(r).also { plan = r to it }

    /** Renders the next tile while the previous one is still on its way; the band assembles two at a time. */
    private suspend fun sendTiles(showMap: StateFlow<Boolean>) = coroutineScope {
        var previous: Deferred<Unit>? = null
        while (isActive) {
            awaitLink()
            val turning = turningUntil - SystemClock.elapsedRealtime()
            if (turning > 0) { delay(turning); continue }
            if (busy()) { delay(BUSY_MS); continue }
            val patch = if (showMap.value) nextPatch() else null
            if (patch != null) {
                previous?.await()
                previous = null
                sendPatch(patch)
                continue
            }
            val job = if (showMap.value) nextTile() else null
            if (job == null) { withTimeoutOrNull(IDLE_MS) { wakeTiles.receive() }; continue }
            val next = job.key
            val l = look
            // The list still names the previous route or style; the position job is about to replace it.
            if (next.space.version != l.version) { wake.trySend(Unit); delay(20); continue }
            val t0 = SystemClock.elapsedRealtime()
            val png = withContext(Dispatchers.IO) { runCatching { renderer.render(next, zoom10, l.mode, l.route, job.fromM, job.seen) }.getOrNull() }
            val renderMs = SystemClock.elapsedRealtime() - t0
            previous?.await()
            if (png == null) { delay(IDLE_MS); continue }
            // The rider may have turned off while this one was drawn.
            if (next !in wanted) { synchronized(lock) { triedAt.remove(next.id) }; continue }
            if (job.seen != null) cutVersion = l.version
            if (l.route != null) eraser.tileDrawn(next.space, job.fromM)
            makeRoom()
            val t1 = SystemClock.elapsedRealtime()
            val receipt = receiptOf(next.id)
            val delivered = TileChunker.split(next.id, png).all { link.send(it).isSuccess }
            calmUntil = SystemClock.elapsedRealtime() + TilePlanner.CALM_GAP_MS
            if (!delivered) receipt.cancel()
            previous = async {
                val rc = if (delivered) receipt.await() else null
                if (rc?.ok == true) tilesSent++
                else synchronized(lock) { triedAt[next.id] = SystemClock.elapsedRealtime() - RETRY_MS + FAILED_RETRY_MS }
                RideLog.d(TAG, "tile ${next.id} ${png.size} B render $renderMs ms, receipt ${if (rc == null) "none" else "${SystemClock.elapsedRealtime() - t1} ms ok=${rc.ok} dec=${rc.decodeMs}"}")
            }
        }
    }

    private fun hello(m: MapMode, language: String = Language.current.value.code) = Hello(BuildConfig.VERSION_NAME, language, m)

    /** Driven road to cover, unless a tile is missing on screen: a hole in the map is worse than a line behind the arrow. */
    private fun nextPatch(): TrailEraser.Patch? {
        val r = ride ?: return null
        val now = SystemClock.elapsedRealtime()
        if (caps?.contains("patch") != true || !r.onRoute || r.space.version != look.version || now < patchAfter) return null
        val at = r.fix.alongAt(now + PATCH_MS)?.let { RouteSpot(r.spot.route, it) } ?: r.spot
        if (!bandShows(r.space, at.route.pointAt(at.alongM))) return null
        eraser.keepOnly(look.version)
        // Newer band apps show a patch only behind the arrow, so it can be there before the rider is.
        val ahead = if (caps?.contains("ahead") == true) TrailEraser.LONG_STEP_M + r.fix.movingMps(now) * PATCH_AHEAD_S else 0.0
        return eraser.next(r.space, r.plan, at, ahead)
    }

    private suspend fun sendPatch(p: TrailEraser.Patch) = coroutineScope {
        val l = look
        val route = l.route ?: return@coroutineScope
        val t0 = SystemClock.elapsedRealtime()
        val png = withContext(Dispatchers.IO) { runCatching { renderer.render(p, zoom10, l.mode, route) }.getOrNull() }
        if (png == null) { patchAfter = SystemClock.elapsedRealtime() + FAILED_RETRY_MS; return@coroutineScope }
        val data = Base64.getEncoder().encodeToString(png)
        // Never seen; leaving that line there is better than trying for ever.
        if (data.length > Protocol.TILE_CHUNK_CHARS) { eraser.done(p); return@coroutineScope }
        patchId = (patchId + 1) % PATCH_WRAP
        val msg = MapPatch(patchId, p.space.id, p.left, p.top, p.width, p.height, data)
        val receipt = receiptOf(msg.receiptId)
        val rc = if (link.send(msg).isSuccess) receipt.await() else { receipt.cancel(); null }
        if (rc?.ok == true) eraser.done(p) else patchAfter = SystemClock.elapsedRealtime() + FAILED_RETRY_MS
        RideLog.d(TAG, "patch ${msg.receiptId} ${p.width}x${p.height} ${png.size} B, ${SystemClock.elapsedRealtime() - t0} ms ok=${rc?.ok}")
    }

    /** A tile to send and where its route line starts. */
    private data class Job(val key: TileKey, val fromM: Double, val seen: SeenArea?)

    /** The most urgent tile the band does not have yet. */
    private fun nextTile(): Job? = synchronized(lock) {
        val now = SystemClock.elapsedRealtime()
        val r = ride
        val missing = wanted.firstOrNull { it.id !in bandHas && now - (triedAt[it.id] ?: -RETRY_MS) >= RETRY_MS } ?: return null
        if (now < calmUntil && soon?.contains(missing) == false) return null
        triedAt[missing.id] = now
        Job(missing, when {
            r == null -> 0.0
            r.onRoute -> RouteTrail.startOf(missing, r.plan, r.spot)
            else -> r.spot.alongM
        }, r?.takeIf { it.onRoute }?.let { seenOf(it) })
    }

    private fun seenOf(r: Ride): SeenArea =
        seen?.takeIf { it.first === r.plan }?.second ?: SeenArea(r.spot.route, r.plan, zoom10).also { seen = r.plan to it }

    /** Frees band storage for two more tiles, oldest unwanted ones first. */
    private suspend fun makeRoom() {
        val drop = synchronized(lock) {
            val over = bandHas.size + 2 - TilePlanner.BAND_CACHE
            if (over <= 0) return
            val keep = wanted.mapTo(HashSet()) { it.id }
            bandHas.filter { it !in keep }.take(over).also { bandHas -= it.toSet(); triedAt.keys -= it.toSet() }
        }
        if (drop.isNotEmpty()) link.send(DropTiles(drop))
    }

    companion object {
        private const val TAG = "MiNavTile"
        /** Zoom 18.3: ~0.45 m/px at Hanoi's latitude, some 118 m of road ahead (user: 16.5, 17.5 and 18 were too small, 2026-12-22). */
        const val ZOOM10 = 183
        /** Without a route nobody knows where the road goes. */
        private const val FREE_GLIDE_MS = 3_000
        private const val TICK_MS = 500L
        /** MAX_PREDICT_MS in MapFix. */
        private const val FREE_PREDICT_MS = 1_500L
        /** Something was sent, but no position to compare the next one with. */
        private val NOTHING_YET = Pos("", 0, 0, 0, 0)
        private const val KEEPALIVE_MS = 2_000L
        /** The band takes two positions closer than 200 ms for a hold-up on the link, not for a stop. */
        private const val STOP_AFTER_MS = 300L
        private const val WHOLE_AFTER_MS = 5_000L
        private const val MAX_TURN_WAIT_MS = 1_500L
        /** Longest the band stays on text while the first tiles come; a cold style took 1.8 s to load (2026-12-22). */
        private const val MAX_OPEN_WAIT_MS = 4_000L
        /** One-way link delay, half the measured 58-68 ms round trip (2026-12-21). */
        private const val LINK_MS = 35L
        /** Decoding the 2-3 tiles after a turn took up to 507 ms (2026-12-22); half of the 0.8 s fade should be over at the corner. */
        private const val TURN_LEAD_S = 0.7
        private const val RETRY_MS = 15_000L
        /** WAY_MAX_MS in index.ux. */
        private const val BAND_RIDES_MS = 8_000L
        private const val WAY_EVERY_MS = 2_000L
        private const val WAY_OFF_M = 3.0
        private const val WAY_OFF_MPS = 1.0
        private const val BUSY_MS = 100L
        /** Seconds before and after now, and how far the road turns in between. */
        private val QUIET_S = listOf(-1.5, -1.0, -0.5, 0.5, 1.0, 1.5)
        private const val BUSY_DEG = 20.0
        /** During a turn the band may be this far off and this long without news. */
        private const val WAY_TURNING_MS = 5_000L
        private const val WAY_TURNING_OFF_M = 6.0
        private const val FAILED_RETRY_MS = 500L
        /** Nearly all receipts take under 900 ms (2026-12-22). */
        /** SWING_MS and SWING_DEG_MS of index.ux, and what the band is late by. */
        private const val TURN_MS = 700L
        private const val TURN_DEG_MS = 10.0
        private const val RECEIPT_TIMEOUT_MS = 1_500L
        private const val IDLE_MS = 200L
        /** From choosing a patch to seeing it: about a small tile's receipt and decoding (2026-12-22). */
        private const val PATCH_MS = 400L
        /** In this time nine of ten patches arrive and the next is asked for (2026-12-22: 0.4 + 0.8 s). */
        private const val PATCH_AHEAD_S = 1.2
        private const val HELLO_AGAIN_MS = 2_000L
        private const val PATCH_WRAP = 1_000_000
        private const val MAX_AGE_MS = 60_000
        private const val SEQ_WRAP = 1_000_000
        private const val VERSION_WRAP = 1296
    }
}
