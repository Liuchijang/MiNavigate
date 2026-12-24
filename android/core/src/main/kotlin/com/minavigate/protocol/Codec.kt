package com.minavigate.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

class MessageTooLargeException(val bytes: Int) :
    IllegalArgumentException("Encoded message is $bytes bytes, limit ${Protocol.MAX_MESSAGE_BYTES}")

object Codec {
    private const val FRAME_NAV_DELTA = 1
    private const val FRAME_POS = 2
    private const val FRAME_TILE = 3
    private const val FRAME_DROP = 5 // 4 was vectors, dropped with protocol 2
    private const val FRAME_TEXT = 6
    private const val FRAME_PATCH = 7
    private const val FRAME_WAY = 9 // 8 was films, dropped the day they came
    private const val FRAME_WAY_ON = 10

    /** Encodes to ASCII-only JSON, so the string length equals the UTF-8 byte count. */
    fun encode(msg: BandMessage): String {
        val text = asciiEscape(Json.encodeToString(JsonElement.serializer(), toJson(msg)))
        if (text.length > Protocol.MAX_MESSAGE_BYTES) throw MessageTooLargeException(text.length)
        return text
    }

    /** Returns null for unknown or malformed input instead of throwing: the link must survive garbage. */
    fun decode(text: String): BandMessage? = try {
        when (val root = Json.parseToJsonElement(text)) {
            is JsonArray -> decodeFrame(root)
            is JsonObject -> decodeObject(root)
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    /** The band's send() takes an object; depending on firmware it may arrive wrapped in "data". */
    fun decodeLenient(text: String): BandMessage? {
        decode(text)?.let { return it }
        val inner = (runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject)?.get("data") ?: return null
        return decode(if (inner is JsonPrimitive && inner.isString) inner.content else inner.toString())
    }

    private fun toJson(msg: BandMessage): JsonElement = when (msg) {
        is Hello -> obj("hi") { put("pv", msg.protocol); put("av", msg.appVersion); put("lg", msg.language); put("th", msg.mode.wire) }
        is Ping -> obj("pi") { put("s", msg.seq); put("ts", msg.sentAtMs) }
        is Probe -> obj("pr") { put("s", msg.seq); put("p", msg.padding) }
        is NavKey -> obj("nav") {
            put("k", msg.key); put("m", msg.maneuver.code); put("d", msg.distanceM)
            put("st", msg.street); put("rd", msg.remainingM); put("rt", msg.remainingS); put("v", msg.speedDms)
        }
        is Haptic -> obj("hap") { put("i", msg.id); put("n", msg.pulses); put("l", if (msg.long) 1 else 0) }
        NavEnd -> obj("end") {}
        is HelloAck -> obj("ha") {
            put("pv", msg.protocol); put("av", msg.appVersion); put("w", msg.width); put("h", msg.height)
            put("cap", JsonArray(msg.caps.map(::JsonPrimitive)))
        }
        is Pong -> obj("po") { put("s", msg.seq); put("ts", msg.sentAtMs) }
        is ProbeAck -> obj("pa") { put("s", msg.seq) }
        is Receipt -> obj("rc") {
            put("id", msg.id); put("ok", if (msg.ok) 1 else 0); put("dec", msg.decodeMs)
            put("kept", JsonArray(msg.kept.map(::JsonPrimitive)))
        }
        is BandLog -> obj("log") { put("m", msg.text) }
        is NavDelta -> buildJsonArray {
            add(JsonPrimitive(FRAME_NAV_DELTA)); add(JsonPrimitive(msg.baseKey))
            add(JsonPrimitive(msg.distanceM)); add(JsonPrimitive(msg.remainingM)); add(JsonPrimitive(msg.remainingS))
            add(JsonObject(msg.changed.mapValues { (_, v) -> v?.let(::JsonPrimitive) ?: JsonNull }))
            add(JsonPrimitive(msg.speedDms))
        }
        is Pos -> buildJsonArray {
            add(JsonPrimitive(FRAME_POS)); add(JsonPrimitive(msg.space)); add(JsonPrimitive(msg.u)); add(JsonPrimitive(msg.v))
            add(JsonPrimitive(msg.ageMs)); add(JsonPrimitive(msg.seq)); add(JsonPrimitive(msg.vu)); add(JsonPrimitive(msg.vv))
            add(JsonPrimitive(msg.glideMs))
        }
        is Way -> buildJsonArray {
            for (n in listOf(FRAME_WAY, msg.alongDm, msg.speedDms, msg.stepDm, msg.first)) add(JsonPrimitive(n))
            // Each point from the one before.
            var last = Way.Point(0, 0, 0)
            add(JsonArray(msg.points.flatMap { p -> listOf(p.x - last.x, p.y - last.y, p.deg - last.deg).also { last = p } }.map(::JsonPrimitive)))
            add(JsonArray(msg.legs.map { JsonArray(listOf(JsonPrimitive(it.fromDm), JsonPrimitive(it.space))) }))
        }
        is WayOn -> JsonArray(listOf(FRAME_WAY_ON, msg.alongDm, msg.speedDms).map(::JsonPrimitive))
        ShowText -> JsonArray(listOf(JsonPrimitive(FRAME_TEXT)))
        is DropTiles -> JsonArray(listOf(JsonPrimitive(FRAME_DROP)) + msg.ids.map(::JsonPrimitive))
        is MapPatch -> buildJsonArray {
            add(JsonPrimitive(FRAME_PATCH)); add(JsonPrimitive(msg.id)); add(JsonPrimitive(msg.space))
            for (n in listOf(msg.u, msg.v, msg.width, msg.height)) add(JsonPrimitive(n))
            add(JsonPrimitive(msg.data))
        }
        is TileChunk -> buildJsonArray {
            add(JsonPrimitive(FRAME_TILE)); add(JsonPrimitive(msg.id))
            add(JsonPrimitive(msg.index)); add(JsonPrimitive(msg.count)); add(JsonPrimitive(msg.data))
        }
    }

    private fun decodeFrame(a: JsonArray): BandMessage? {
        fun i(n: Int) = a[n].jsonPrimitive.int
        return when (i(0)) {
            FRAME_NAV_DELTA -> NavDelta(
                i(1), i(2), i(3), i(4),
                a.getOrNull(5)?.jsonObject?.mapValues { (_, v) -> if (v is JsonNull) null else v.jsonPrimitive.content }
                    ?: emptyMap(),
                a.getOrNull(6)?.jsonPrimitive?.int ?: 0,
            )
            FRAME_POS -> Pos(a[1].jsonPrimitive.content, i(2), i(3), i(4), i(5), i(6), i(7), a.getOrNull(8)?.jsonPrimitive?.int ?: 1_700)
            FRAME_WAY -> Way(i(1), i(2), i(3), i(4),
                a[5].jsonArray.map { it.jsonPrimitive.int }.chunked(3).runningFold(Way.Point(0, 0, 0)) { p, (x, y, d) -> Way.Point(p.x + x, p.y + y, p.deg + d) }.drop(1),
                a[6].jsonArray.map { l -> Way.Leg(l.jsonArray[0].jsonPrimitive.int, l.jsonArray[1].jsonPrimitive.content) })
            FRAME_WAY_ON -> WayOn(i(1), i(2))
            FRAME_TEXT -> ShowText
            FRAME_PATCH -> MapPatch(i(1), a[2].jsonPrimitive.content, i(3), i(4), i(5), i(6), a[7].jsonPrimitive.content)
            FRAME_DROP -> DropTiles(a.drop(1).map { it.jsonPrimitive.content })
            FRAME_TILE -> TileChunk(a[1].jsonPrimitive.content, i(2), i(3), a[4].jsonPrimitive.content)
            else -> null
        }
    }

    private fun decodeObject(o: JsonObject): BandMessage? {
        fun s(k: String) = o.getValue(k).jsonPrimitive.content
        fun i(k: String) = o.getValue(k).jsonPrimitive.int
        fun strings(k: String) = o[k]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        return when (s("t")) {
            "hi" -> Hello(s("av"), o["lg"]?.jsonPrimitive?.content ?: "en", MapMode.of(o["th"]?.jsonPrimitive?.content.orEmpty()), i("pv"))
            "pi" -> Ping(i("s"), o.getValue("ts").jsonPrimitive.long)
            "pr" -> Probe(i("s"), s("p"))
            "nav" -> NavKey(i("k"), Maneuver.of(i("m")), i("d"), s("st"), i("rd"), i("rt"), o["v"]?.jsonPrimitive?.intOrNull ?: 0)
            "hap" -> Haptic(i("i"), i("n"), i("l") != 0)
            "end" -> NavEnd
            "ha" -> HelloAck(s("av"), i("pv"), i("w"), i("h"), strings("cap"))
            "po" -> Pong(i("s"), o.getValue("ts").jsonPrimitive.long)
            "pa" -> ProbeAck(i("s"))
            "rc" -> Receipt(s("id"), i("ok") != 0, o["dec"]?.jsonPrimitive?.intOrNull ?: -1, strings("kept"))
            "log" -> BandLog(s("m"))
            else -> null
        }
    }

    private inline fun obj(type: String, body: JsonObjectBuilder.() -> Unit) =
        buildJsonObject { put("t", type); body() }

    /**
     * Non-ASCII only ever appears inside JSON strings, so escaping it as \uXXXX keeps the JSON valid
     * and makes the size check exact (Vietnamese street names would otherwise be 2-3 bytes per char).
     */
    internal fun asciiEscape(s: String): String {
        if (s.all { it.code < 0x80 }) return s
        val sb = StringBuilder(s.length + 16)
        for (c in s) {
            if (c.code < 0x80) sb.append(c) else sb.append("\\u").append("%04x".format(c.code))
        }
        return sb.toString()
    }
}
