package com.minavigate.app.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import com.minavigate.nav.LatLon
import com.minavigate.nav.Route
import com.minavigate.nav.SeenArea
import com.minavigate.nav.TrailEraser
import com.minavigate.protocol.BandPalette
import com.minavigate.protocol.IndexedPng
import com.minavigate.protocol.Maneuver
import com.minavigate.protocol.MapMode
import com.minavigate.protocol.MapSpace
import com.minavigate.protocol.MedianCut
import com.minavigate.protocol.Protocol
import com.minavigate.protocol.TileKey
import com.minavigate.protocol.WebMercator
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.ln
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshot
import org.maplibre.android.snapshotter.MapSnapshotter

/**
 * Band tiles in the phone map's own MapLibre style, already turned heading-up ([MapSpace]). One snapshot covers a
 * sheet of [SIDE]x[SIDE] tiles that are then cut out: a screen needs up to six tiles, and labels crossing a tile
 * edge come out whole. The route is drawn on each cut, as the line shortens behind the rider: over the map, under
 * the street names (user, 2026-12-22), so there are two snapshots. Colours come from [BandPalette].
 */
class SheetRenderer(
    private val context: Context,
    /** Style JSON per map mode; blocking, called on the rendering thread. */
    private val styleJson: (MapMode, MapStyles.Text, Boolean) -> String,
    private val log: (String) -> Unit,
    /** Whether the band can still afford buildings and places (twice the bytes); may change during a ride. */
    private val detailed: () -> Boolean = { true },
) {
    private data class SheetKey(val space: MapSpace, val su: Int, val sv: Int)

    private val main = Handler(Looper.getMainLooper())
    private class Shooter(val text: MapStyles.Text) { var snapshotter: MapSnapshotter? = null; var styleOf: Pair<MapMode, Boolean>? = null }
    private val mapShooter = Shooter(MapStyles.Text.WITHOUT)
    private val textShooter = Shooter(MapStyles.Text.ONLY)
    private class Sheet(val map: Bitmap, val text: Bitmap)
    private val tile = Protocol.TILE_SIZE_PX
    private val size = tile * SIDE
    private val sheets = object : LinkedHashMap<SheetKey, Sheet>(SHEETS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SheetKey, Sheet>) = size > SHEETS
    }
    private val stroke = Paint().apply {
        isAntiAlias = true; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint().apply { isAntiAlias = true }

    /**
     * Blocking (may hit the network); null when there is no map right now. The space's version names mode + route.
     * The route line starts [fromM] along the route: what is driven is gone.
     */
    @Synchronized // One snapshotter, one sheet at a time.
    fun render(key: TileKey, zoom10: Int, mode: MapMode, route: Route?, fromM: Double, seen: SeenArea? = null): ByteArray? =
        png(key.space, key.tu * tile, key.tv * tile, tile, tile, zoom10, mode, route, fromM, seen?.of(key))

    /** Debug: the tile before its colours are reduced, to compare encodings on a computer. */
    @Synchronized
    fun raw(key: TileKey, zoom10: Int, mode: MapMode, route: Route?, fromM: Double): Bitmap? =
        compose(key.space, key.tu * tile, key.tv * tile, tile, tile, zoom10, mode, route, fromM)

    /** The rectangle that covers road just driven. */
    @Synchronized
    fun render(p: TrailEraser.Patch, zoom10: Int, mode: MapMode, route: Route): ByteArray? =
        png(p.space, p.left, p.top, p.width, p.height, zoom10, mode, route, p.toM)

    private fun png(space: MapSpace, left: Int, top: Int, w: Int, h: Int, zoom10: Int, mode: MapMode, route: Route?, fromM: Double, seen: BooleanArray? = null): ByteArray? {
        val bmp = compose(space, left, top, w, h, zoom10, mode, route, fromM) ?: return null
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        // One flat colour costs next to nothing.
        if (seen != null) {
            val blank = if (mode == MapMode.DARK) 0xFF000000.toInt() else 0xFFF5F5F5.toInt()
            for (i in px.indices) if (!seen[i / w / SeenArea.CELL_PX * SeenArea.CELLS + i % w / SeenArea.CELL_PX]) px[i] = blank
        }
        var best: ByteArray? = BandPalette.encode(w, h, px, mode).also { if (it.size <= MAX_PNG_BYTES) return it }
        for (colours in PALETTES) {
            val q = MedianCut.quantize(px, colours)
            val png = IndexedPng.encode(w, h, q.indices, q.palette)
            if (best == null || png.size < best.size) best = png
            if (png.size <= MAX_PNG_BYTES) return png
        }
        return best
    }

    /** Any rectangle of the grid: cut from the map sheets, then the route on top. */
    private fun compose(space: MapSpace, left: Int, top: Int, w: Int, h: Int, zoom10: Int, mode: MapMode, route: Route?, fromM: Double): Bitmap? {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val parts = ArrayList<Pair<SheetKey, Sheet>>()
        for (su in Math.floorDiv(left, size)..Math.floorDiv(left + w - 1, size)) {
            for (sv in Math.floorDiv(top, size)..Math.floorDiv(top + h - 1, size)) {
                val sk = SheetKey(space, su, sv)
                parts += sk to (sheets[sk] ?: draw(sk, zoom10, mode)?.also { sheets[sk] = it } ?: return null)
            }
        }
        fun put(k: SheetKey, b: Bitmap) = c.drawBitmap(b, (k.su * size - left).toFloat(), (k.sv * size - top).toFloat(), null)
        for ((k, s) in parts) put(k, s.map)
        if (route != null) drawLine(c, route, fromM, space, left, top, zoom10, mode)
        for ((k, s) in parts) put(k, s.text)
        if (route != null) drawDots(c, route, fromM, space, left, top, zoom10)
        return out
    }

    private fun draw(k: SheetKey, zoom10: Int, mode: MapMode): Sheet? {
        val map = draw(mapShooter, k, zoom10, mode) ?: return null
        return Sheet(map, draw(textShooter, k, zoom10, mode) ?: return null)
    }

    private fun draw(by: Shooter, k: SheetKey, zoom10: Int, mode: MapMode): Bitmap? {
        val snap = snapshot(by, k, zoom10, mode) ?: return null
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        // Margins are equal above and below, so the camera's centre is still the sheet's.
        val margin = (snap.height - snap.width) / 2
        Canvas(out).drawBitmap(snap, Rect(0, margin, snap.width, snap.height - margin), Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** MapSnapshotter lives on the main thread; this blocks the calling (IO) thread until it answers. */
    private fun snapshot(by: Shooter, k: SheetKey, zoom10: Int, mode: MapMode): Bitmap? {
        val style = mode to detailed()
        val json = runCatching { styleJson(mode, by.text, style.second) }.getOrElse { log("Band map: no style (${it.message})"); return null }
        val (x, y) = k.space.toWorld((k.su + 0.5) * size, (k.sv + 0.5) * size)
        val (lat, lon) = WebMercator.toLatLon(x, y, zoom10)
        // MapLibre zoom counts 512 px tiles; ours counts 256 px world pixels, and the pixel ratio enlarges both.
        val zoom = zoom10 / 10.0 - 1.0 - ln(PIXEL_RATIO.toDouble()) / ln(2.0)
        val camera = CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).bearing(k.space.headingDeg).build()
        val logical = (size / PIXEL_RATIO).toInt()
        var result: Bitmap? = null
        var error: String? = null
        val done = CountDownLatch(1)
        main.post {
            try {
                val s = by.snapshotter ?: MapSnapshotter(
                    context,
                    MapSnapshotter.Options(logical, logical + 2 * CREDIT_MARGIN).withPixelRatio(PIXEL_RATIO).withLogo(false)
                        .withStyleBuilder(Style.Builder().fromJson(json)).withCameraPosition(camera),
                ).also { by.snapshotter = it; by.styleOf = style }
                if (by.styleOf != style) { s.setStyleJson(json); by.styleOf = style }
                s.setCameraPosition(camera)
                s.start(
                    { snap: MapSnapshot -> result = snap.bitmap; done.countDown() },
                    { e: String -> error = e; done.countDown() },
                )
            } catch (e: Exception) {
                error = e.message; done.countDown()
            }
        }
        if (!done.await(TIMEOUT_S, TimeUnit.SECONDS)) {
            error = "timed out"
            main.post { by.snapshotter?.cancel() }
        }
        error?.let { log("Band map: snapshot failed ($it)") }
        return result
    }

    private fun at(p: LatLon, space: MapSpace, left: Int, top: Int, zoom10: Int): Pair<Float, Float> {
        val (x, y) = WebMercator.toPixelExact(p.lat, p.lon, zoom10)
        val (u, v) = space.toGrid(x, y)
        return (u - left).toFloat() to (v - top).toFloat()
    }

    private fun drawLine(c: Canvas, route: Route, fromM: Double, space: MapSpace, left: Int, top: Int, zoom10: Int, mode: MapMode) {
        val pts = route.pointsFrom(fromM).map { at(it, space, left, top, zoom10) }
        val path = Path()
        pts.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        val dark = mode == MapMode.DARK
        stroke.color = if (dark) BLACK else ROUTE_LIGHT_CASING
        stroke.strokeWidth = ROUTE_PX + 4f
        c.drawPath(path, stroke)
        stroke.color = if (dark) WHITE else ROUTE_LIGHT
        stroke.strokeWidth = ROUTE_PX
        c.drawPath(path, stroke)
    }

    private fun drawDots(c: Canvas, route: Route, fromM: Double, space: MapSpace, left: Int, top: Int, zoom10: Int) {
        for (m in route.maneuvers) {
            if (m.alongM < fromM) continue
            val (x, y) = at(route.points[m.pointIndex.coerceIn(route.points.indices)], space, left, top, zoom10)
            fill.color = BLACK
            c.drawCircle(x, y, DOT_PX + 2.5f, fill)
            fill.color = if (m.maneuver == Maneuver.ARRIVE) ARRIVE_RED else TURN_ORANGE
            c.drawCircle(x, y, DOT_PX, fill)
        }
    }

    private companion object {
        /** 3x3 tiles: any screen touches at most four sheets, usually one or two. */
        const val SIDE = 3
        /** ~2 MB each. */
        const val SHEETS = 6
        /** Labels at 1x are ~11 px, too small on the band's ~326 ppi screen. */
        const val PIXEL_RATIO = 1.5f
        /** G Navigation's limit for one watch tile. */
        const val MAX_PNG_BYTES = 14_336
        /** Only for a tile still too big in the fixed colours. */
        val PALETTES = intArrayOf(8, 4)
        /**
         * MapLibre prints its credit along the bottom of every snapshot, which ran across the band's map. It is cut
         * off here; the credit is on the band's idle screen, the phone map and Settings instead.
         */
        const val CREDIT_MARGIN = 40
        const val TIMEOUT_S = 15L
        const val ROUTE_PX = 16f
        const val DOT_PX = 8f
        const val BLACK = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        const val ROUTE_LIGHT = 0xFF1A73E8.toInt()
        const val ROUTE_LIGHT_CASING = 0xFF1557B0.toInt()
        const val TURN_ORANGE = 0xFFFFA000.toInt()
        const val ARRIVE_RED = 0xFFD71921.toInt()
    }
}
