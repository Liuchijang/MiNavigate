package com.minavigate.app.lab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.SystemClock
import com.minavigate.app.MiNavApp
import com.minavigate.app.map.BandMapStreamer.Companion.ZOOM10
import com.minavigate.nav.BandScreen
import com.minavigate.nav.HeadingPlan
import com.minavigate.nav.Route
import com.minavigate.nav.RouteSpot
import com.minavigate.nav.SeenArea
import com.minavigate.nav.TilePlanner
import com.minavigate.nav.TrailEraser
import com.minavigate.protocol.MapMode
import com.minavigate.protocol.MapSpace
import com.minavigate.protocol.Protocol
import com.minavigate.protocol.TileKey
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Writes band map pictures to app files for `adb pull`, so the map can be checked, and timed, without a band. */
class MapDumps(private val app: MiNavApp, private val route: Route, private val log: (String) -> Unit) {
    private val screen = BandScreen.BAND_9

    /**
     * Debug: draws the band screen at several points of the demo loop to app files for `adb pull`, so the
     * heading-up map can be checked, and timed, without a band.
     */
    fun preview() {
        val dir = folder("map-preview")
        val plan = HeadingPlan(route)
        for (m in MapMode.entries) for (along in listOf(100, 230, 500, 900, 1300)) {
            // Its own version per picture, so times are for a cold sheet.
            val space = MapSpace(plan.headingAt(along.toDouble()), 1000 + m.ordinal * 100 + along / 20)
            val (u, v) = TilePlanner.grid(space, route.pointAt(along.toDouble()), ZOOM10)
            val out = blankScreen()
            val c = Canvas(out)
            val t0 = SystemClock.elapsedRealtime()
            val sizes = TilePlanner.screen(space, u, v).map { k ->
                val png = app.bandRenderer.render(k, ZOOM10, m, route, along.toDouble()) ?: return log("preview: no map data")
                c.put(png, k.tu * Protocol.TILE_SIZE_PX, k.tv * Protocol.TILE_SIZE_PX, u, v)
                png.size
            }
            log("preview ${m.wire} at $along m, heading ${space.headingDeg.toInt()}: tiles $sizes B, ${SystemClock.elapsedRealtime() - t0} ms")
            out.save(File(dir, "${m.wire}_$along.png"))
        }
        for (m in MapMode.entries) {
            val eraser = TrailEraser(ZOOM10)
            val sizes = ArrayList<Int>()
            // The band screen as it looks with the patches on, some way down a leg and just after a bend.
            val checks = listOf(230, 500, 900).associateWith { at ->
                val space = MapSpace(plan.headingAt(at.toDouble()), 2000 + m.ordinal)
                val (u, v) = TilePlanner.grid(space, route.pointAt(at.toDouble()), ZOOM10)
                val out = blankScreen()
                val c = Canvas(out)
                for (k in TilePlanner.screen(space, u, v)) {
                    // As if sent long ago: the whole road behind is still in them.
                    val png = app.bandRenderer.render(k, ZOOM10, m, route, 0.0) ?: return log("preview: no map data")
                    c.put(png, k.tu * Protocol.TILE_SIZE_PX, k.tv * Protocol.TILE_SIZE_PX, u, v)
                }
                Triple(space, u to v, out)
            }
            for (along in 0..route.lengthM.toInt()) {
                val p = eraser.next(MapSpace(plan.headingAt(along.toDouble()), 2000 + m.ordinal), plan, RouteSpot(route, along.toDouble())) ?: continue
                val png = app.bandRenderer.render(p, ZOOM10, m, route) ?: return log("preview: no map data")
                eraser.done(p)
                sizes += png.size
                for ((at, check) in checks) if (along <= at && check.first == p.space) {
                    val (u, v) = check.second
                    Canvas(check.third).put(png, p.left, p.top, u, v)
                }
            }
            for ((at, check) in checks) check.third.save(File(dir, "${m.wire}_${at}_patched.png"))
            log("preview ${m.wire}: ${sizes.size} patches in ${route.lengthM.toInt()} m, avg ${sizes.average().toInt()} B, max ${sizes.max()} B")
        }
        log("Preview written to ${dir.path}")
    }

    /** Every tile of a ride on [r], colours not yet reduced, and what they weigh once they are. Nothing goes to the band. */
    fun tiles(r: Route) {
        val dir = folder("tile-dump")
        val plan = HeadingPlan(r)
        val firstSeen = LinkedHashMap<TileKey, Double>()
        for (along in 0..r.lengthM.toInt() step 5) {
            val space = MapSpace(plan.headingAt(along.toDouble()), 1200)
            val (u, v) = TilePlanner.grid(space, r.pointAt(along.toDouble()), ZOOM10)
            for (k in TilePlanner.screen(space, u, v)) firstSeen.putIfAbsent(k, along.toDouble())
        }
        for (m in MapMode.entries) for ((k, from) in firstSeen) {
            val bmp = app.bandRenderer.raw(k, ZOOM10, m, r, from) ?: return log("Tile dump: no map data")
            bmp.save(File(dir, "${m.wire}_${k.space.headingDeg.toInt()}_${k.tu}_${k.tv}.png"))
        }
        val seen = SeenArea(r, plan, ZOOM10)
        for (m in MapMode.entries) {
            var whole = 0; var cut = 0
            for ((k, from) in firstSeen) {
                whole += app.bandRenderer.render(k, ZOOM10, m, r, from)?.size ?: 0
                cut += app.bandRenderer.render(k, ZOOM10, m, r, from, seen)?.size ?: 0
            }
            log("tile bytes ${m.wire}: ${firstSeen.size} tiles, ${r.lengthM.toInt()} m, whole $whole B, only what is seen $cut B")
        }
        log("tile dump: ${firstSeen.size} tiles per style, ${r.lengthM.toInt()} m, in ${dir.path}")
    }

    /** An empty folder to write to. */
    private fun folder(name: String) = File(app.getExternalFilesDir(null), name).apply { deleteRecursively(); mkdirs() }

    private fun blankScreen() = Bitmap.createBitmap(screen.width, screen.mapHeight, Bitmap.Config.ARGB_8888)

    /** Draws [png], whose top left is grid pixel ([left], [top]), on a screen with the rider at ([u], [v]). */
    private fun Canvas.put(png: ByteArray, left: Int, top: Int, u: Double, v: Double) =
        drawBitmap(BitmapFactory.decodeByteArray(png, 0, png.size), (left - u + screen.anchorX).toFloat(), (top - v + screen.anchorY).toFloat(), null)

    private fun Bitmap.save(to: File) = to.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
}
