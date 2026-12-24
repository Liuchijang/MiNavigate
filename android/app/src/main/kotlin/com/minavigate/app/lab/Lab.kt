package com.minavigate.app.lab

import android.os.SystemClock
import com.minavigate.app.Lang
import com.minavigate.app.MiNavApp
import com.minavigate.app.link.LinkState
import com.minavigate.app.map.BandMapStreamer
import com.minavigate.app.map.MapFix
import com.minavigate.app.nav.NavState
import com.minavigate.app.nav.RoutingClient
import com.minavigate.app.ui.MainViewModel
import com.minavigate.nav.Destination
import com.minavigate.nav.GuidanceNotice
import com.minavigate.nav.LatLon
import com.minavigate.nav.RideReplay
import com.minavigate.nav.Route
import com.minavigate.nav.RouteFollower
import com.minavigate.nav.RouteSpot
import com.minavigate.nav.SimulatedRunner
import com.minavigate.protocol.MapMode
import com.minavigate.protocol.NavEnd
import com.minavigate.protocol.NavFramer
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Debug builds only: tests of the real app, link and band, started with `adb shell am start ... --es lab <cmd>` so that they
 * need no taps. Results go to logcat, tag MiNav. The scripts in tools/band-soak use these commands and read these lines.
 */
class Lab(private val app: MiNavApp, private val vm: MainViewModel, private val scope: CoroutineScope, private val log: (String) -> Unit) {
    private val link = app.bandLink
    private val loop = SimulatedRunner.HOAN_KIEM
    private val tests = LinkTests(link, vm.mode, vm::task, log)
    private val dumps = MapDumps(app, loop, log)

    private var demo: Job? = null
    private var demoS = 0
    private var demoTiles = 0
    val demoRunning get() = demo?.isActive == true

    fun run(cmd: String) {
        log("adb command: $cmd")
        if (withParameters.any { (pattern, act) -> pattern.matchEntire(cmd)?.also { act(it.groupValues) } != null }) return
        when (cmd) {
            "nav-stop" -> vm.stopNavigation()
            "connect" -> vm.connect()
            "install" -> app.bandApp.install()
            "band-check" -> app.bandApp.check()
            "band-remove" -> app.bandApp.remove()
            "guidance-demo" -> scope.launch { guidanceDemo() }
            "disconnect" -> vm.disconnect()
            // The way to the band: through Mi Fitness, or our own channel. Takes effect at the next connect.
            "link-mi", "link-direct" -> { app.setViaMiFitness(cmd == "link-mi"); vm.disconnect() }
            "hello" -> tests.hello()
            "ping" -> tests.ping()
            "throughput" -> tests.throughput()
            "demo-on" -> startDemo()
            "demo-off" -> stopDemo()
            "page-home", "page-map", "page-settings" -> vm.requestPage(cmd.removePrefix("page-"))
            "map-preview" -> scope.launch(Dispatchers.IO) { dumps.preview() }
            "normal" -> vm.setMode(MapMode.NORMAL)
            "dark" -> vm.setMode(MapMode.DARK)
            "lang-vi" -> vm.setLanguage(Lang.VI)
            "lang-en" -> vm.setLanguage(Lang.EN)
            "view-2d" -> vm.setTilted(false)
            "view-3d" -> vm.setTilted(true)
            "band-map" -> vm.setBandMap(true)
            "band-text" -> vm.setBandMap(false)
            else -> log("Unknown adb command: $cmd")
        }
    }

    /** Commands with parameters; each handler gets the groups of its pattern, the whole command first. */
    private val withParameters: List<Pair<Regex, (List<String>) -> Unit>> = listOf(
        // nav-to:LAT,LON uses GPS; nav-sim:LAT,LON[,MPS] drives the route from the current fix at MPS (default 8).
        Regex("""nav-(to|sim):$AT(?:,([\d.]+))?""") to { g ->
            vm.navigate(Destination("Test", place(g, 2)), if (g[1] == "sim") g[4].toDoubleOrNull() ?: 8.0 else null)
        },
        // nav-route:LAT,LON,LAT,LON,MPS simulates a ride between two places, wherever the phone is.
        Regex("""nav-route:$AT,$AT,([\d.]+)""") to { g ->
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { bestRoute(place(g, 1), place(g, 3)) } }
                    .onSuccess { vm.navigate(Destination("Test", place(g, 3)), g[5].toDouble(), it) }.onFailure { log("No route: ${it.message}") }
            }
        },
        // nav-replay:LAT,LON,LAT,LON[,FROM_S,TO_S] rides that route with the stops and lost connections recorded on 2026-12-23;
        // nav-stray: the same, but the rider takes another way than the one navigated.
        Regex("""nav-(replay|stray):$AT,$AT(?:,(\d+),(\d+))?""") to { g ->
            val ride = RideReplay.recorded().let { if (g[6].isEmpty()) it else it.part(g[6].toInt(), g[7].toInt()) }
            replayRide(place(g, 2), Destination("Test", place(g, 4)), ride, stray = g[1] == "stray")
        },
        // nav-lost: as nav-steady, but off the route all the way and without a network, so no new one comes.
        Regex("""nav-lost:$AT,$AT,(\d+),(\d+)""") to { g ->
            scope.launch {
                val ridden = withContext(Dispatchers.IO) { runCatching { bestRoute(place(g, 1), place(g, 3)) } }.getOrElse { log("No route: ${it.message}"); return@launch }
                val beside = Route(ridden.points.map { LatLon(it.lat + 0.01, it.lon) })
                vm.trips.clearPending()
                app.ownNav.start(Destination("Test", beside.points.last()), chosen = beside, replay = RideReplay.steady(g[5].toInt(), g[6].toInt()), ridden = ridden, reroutes = false)
            }
        },
        // nav-steady:LAT,LON,LAT,LON,FROM_M,TO_M rides that stretch without stopping: for looking at turns.
        Regex("""nav-steady:$AT,$AT,(\d+),(\d+)""") to { g ->
            replayRide(place(g, 1), Destination("Test", place(g, 3)), RideReplay.steady(g[5].toInt(), g[6].toInt()), stray = false)
        },
        // tile-dump:LAT,LON,LAT,LON writes every tile of that ride.
        Regex("""tile-dump:$AT,$AT""") to { g ->
            scope.launch(Dispatchers.IO) {
                runCatching { dumps.tiles(bestRoute(place(g, 1), place(g, 3))) }.onFailure { log("Tile dump failed: ${it.message}") }
            }
        },
        Regex("""probe-soak:(\d+),(\d+),(reply|quiet)""") to { g -> tests.probeSoak(g[1].toInt(), g[2].toInt(), g[3] == "reply") },
    )

    private fun place(g: List<String>, i: Int) = LatLon(g[i].toDouble(), g[i + 1].toDouble())

    /** Blocking. */
    private fun bestRoute(from: LatLon, to: LatLon): Route = RoutingClient.choices(from, Destination("", to), vm.trips.vehicle.value).first()

    private fun replayRide(from: LatLon, to: Destination, ride: RideReplay, stray: Boolean) = scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { RoutingClient.choices(from, to, vm.trips.vehicle.value) } }.getOrElse { log("No route: ${it.message}"); return@launch }
        if (stray && r.size < 2) { log("Only one route there, nothing to stray to"); return@launch }
        vm.trips.clearPending()
        app.ownNav.start(to, chosen = r.first(), replay = ride, ridden = if (stray) r.last() else null)
        vm.nav.first { it is NavState.Active }
        val t0 = SystemClock.elapsedRealtime()
        log("Replay: ${ride.durationMs / 1000} s, ${ride.drops.size} lost connections")
        for (d in ride.drops) {
            delay((d.atMs - (SystemClock.elapsedRealtime() - t0)).coerceAtLeast(0))
            if (vm.nav.value !is NavState.Active) break
            // Longer ones were a dial of ours that hung, not HyperOS.
            app.directLink.dropForTest((d.downMs.coerceAtMost(5_000) - RETAKE_MS).coerceAtLeast(0))
        }
    }

    /**
     * Plays a short drive through the real guidance path (parser, haptics, link, band) as if Google Maps had posted it: a
     * left turn, a right turn, then arrival and the notification going away.
     */
    private suspend fun guidanceDemo() {
        log("Guidance demo: left, right, arrive")
        val legs = listOf("Turn left onto Kim Mã" to 350, "Turn right onto Láng Hạ" to 300, "Destination will be on the right" to 120)
        val total = legs.sumOf { it.second }
        var done = 0
        for ((instruction, length) in legs) {
            for (d in length downTo 0 step 25) {
                app.guidance.onPosted(GuidanceNotice("$d m · $instruction", null, "Arrive 23:59", progress = done + length - d, progressMax = total, postedAtMs = System.currentTimeMillis()))
                delay(1_000)
            }
            done += length
        }
        app.guidance.onRemoved()
    }

    private fun startDemo() {
        if (demoRunning) return
        if (link.state.value !is LinkState.Ready) { log("Connect first"); return }
        demoS = 0
        demoTiles = 0
        demo = scope.launch { runDemo() }
    }

    private fun stopDemo() {
        if (!demoRunning) return
        val running = demo
        running?.cancel()
        log("Demo stopped after $demoS s, $demoTiles map tiles sent")
        // Without this the band stays on the demo's last turn for good (2026-12-23).
        scope.launch { running?.join(); log("Demo: band told to end, ok=${link.send(NavEnd).isSuccess}") }
    }

    /** Rounds a loop without guidance: only turns and map, straight to the band. */
    private suspend fun runDemo() = coroutineScope {
        log("Demo: simulated run around Hoan Kiem at 10 m/s")
        val runner = SimulatedRunner(loop, DEMO_SPEED_MPS.toDouble())
        val follower = RouteFollower(loop)
        val framer = NavFramer()
        // Same streamer as real guidance, fed simulated fixes instead of GPS.
        val streamer = BandMapStreamer(link, app.bandRenderer, log).apply { showRoute(loop) }
        val fixes = MutableSharedFlow<MapFix>(replay = 1)
        launch { streamer.run(fixes, vm.mode, app.bandMapShown) }

        var t = 0
        while (isActive) {
            val along = runner.alongAt(t.toDouble())
            val at = loop.pointAt(along)
            val p = follower.update(at)
            fixes.emit(MapFix(at, loop.bearingAt(along).toFloat(), DEMO_SPEED_MPS, RouteSpot(loop, along)))
            link.send(framer.frame(NavFramer.Nav(p.next.maneuver, p.distanceToNextM.roundToInt(), p.next.street.ifEmpty { p.street }, p.remainingM.roundToInt(), (p.remainingM / DEMO_SPEED_MPS).roundToInt())))
            demoS = t
            demoTiles = streamer.tilesSent
            delay(1_000)
            t++
        }
    }

    private companion object {
        /** LAT,LON in a command. */
        const val AT = """(-?[\d.]+),(-?[\d.]+)"""
        const val DEMO_SPEED_MPS = 10f
        /** What our own re-take adds to a replayed cut-off (measured 2026-12-23: 0.7-1.1 s). */
        const val RETAKE_MS = 800L
    }
}
