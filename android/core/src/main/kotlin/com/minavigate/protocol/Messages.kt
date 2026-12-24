package com.minavigate.protocol

/**
 * Hot-path messages (nav delta, position, tile chunk) are encoded as JSON arrays whose
 * first element is the frame type, to keep them small. Everything else is a JSON object with "t".
 */
sealed interface BandMessage

// ---- phone -> band ----

/** [language] ("en", "vi") and [mode] are what the band shows its own words and colours in; band apps before 1.6 ignore them. */
data class Hello(val appVersion: String, val language: String = "en", val mode: MapMode = MapMode.DARK, val protocol: Int = Protocol.VERSION) : BandMessage

data class Ping(val seq: Int, val sentAtMs: Long) : BandMessage

/** Throughput probe: the band answers each with [ProbeAck]; [padding] sizes the message. */
data class Probe(val seq: Int, val padding: String) : BandMessage

data class NavKey(
    val key: Int,
    val maneuver: Maneuver,
    val distanceM: Int,
    val street: String,
    val remainingM: Int,
    val remainingS: Int,
    /** Speed in dm/s: the band counts the distances down with it while nothing arrives. 0 stands still. */
    val speedDms: Int = 0,
) : BandMessage

/**
 * Delta against keyframe [baseKey]. [changed] holds only fields whose value differs from the
 * keyframe (wire keys as in [NavKey] encoding); a null value means the field was removed.
 */
data class NavDelta(
    val baseKey: Int,
    val distanceM: Int,
    val remainingM: Int,
    val remainingS: Int,
    val changed: Map<String, String?> = emptyMap(),
    val speedDms: Int = 0,
) : BandMessage

/**
 * Rider position on the heading-up grid [space] ([MapSpace.id]), in pixels. The band shows only tiles of that
 * space, so a change of [space] is what turns the map; the arrow itself always points up.
 */
data class Pos(
    val space: String, val u: Int, val v: Int, val ageMs: Int, val seq: Int,
    /** Speed on the grid in px/s: the band glides on with it until the next position. */
    val vu: Int = 0, val vv: Int = 0,
    /** How long it may do so: the road stays close to that line for this long. Band apps before 1.8.11 always take 1.7 s. */
    val glideMs: Int = 1_700,
) : BandMessage

/**
 * The rider on a route, [alongDm] decimetres along it at [speedDms], and the road there: [points] every [stepDm] from number [first] on.
 * The band rides along it by itself, also while nothing arrives, with the road pointing up the screen, and shows the tiles of the last of
 * [legs] begun. Only for band apps that name "way" in [HelloAck.caps]; others and riders without a route get [Pos].
 */
data class Way(val alongDm: Int, val speedDms: Int, val stepDm: Int, val first: Int, val points: List<Point>, val legs: List<Leg>) : BandMessage {
    /** World pixels at the map's zoom, and the way the road runs. */
    data class Point(val x: Int, val y: Int, val deg: Int)
    data class Leg(val fromDm: Int, val space: String)
}

/** The rider further along the last [Way], which the band keeps. Only for band apps that name "on" in [HelloAck.caps]. */
data class WayOn(val alongDm: Int, val speedDms: Int) : BandMessage

/** The band forgets these tiles. The phone picks them: it knows which ones the route still needs. */
data class DropTiles(val ids: List<String>) : BandMessage

/** The user wants the text view: leave the map now. The next [Pos] brings the map back. */
data object ShowText : BandMessage

/**
 * A small picture over the tiles of [space], at grid pixel ([u], [v]): map without the road just driven. Answered with a
 * [Receipt] for [receiptId]. Only for band apps that name "patch" in [HelloAck.caps].
 */
data class MapPatch(val id: Int, val space: String, val u: Int, val v: Int, val width: Int, val height: Int, val data: String) : BandMessage {
    val receiptId: String get() = "p$id"
}

data class TileChunk(val id: String, val index: Int, val count: Int, val data: String) : BandMessage

/**
 * Buzz [pulses] times, long or short. The phone decides when (it knows the settings and the turn history);
 * the band only plays it, dropping a repeated [id] so a resend after a link re-take does not buzz twice.
 */
data class Haptic(val id: Int, val pulses: Int, val long: Boolean) : BandMessage

/** Guidance ended (route finished or cancelled); the band clears the turn banner. */
data object NavEnd : BandMessage

// ---- band -> phone ----

data class HelloAck(
    val appVersion: String,
    val protocol: Int,
    val width: Int,
    val height: Int,
    val caps: List<String>,
) : BandMessage

data class Pong(val seq: Int, val sentAtMs: Long) : BandMessage

data class ProbeAck(val seq: Int) : BandMessage

/** Sent once a tile is stored; [decodeMs] is the last image decode seen (-1 none), [kept] all stored ids. */
data class Receipt(val id: String, val ok: Boolean, val decodeMs: Int, val kept: List<String>) : BandMessage

data class BandLog(val text: String) : BandMessage
