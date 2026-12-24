package com.minavigate.nav

import com.minavigate.protocol.Maneuver
import java.text.Normalizer
import kotlin.math.roundToInt

/** The parts of a navigation app's ongoing notification we read; extras keys as in Notification. */
data class GuidanceNotice(
    val title: String?,
    val text: String?,
    val subText: String?,
    val shortCriticalText: String? = null,
    val progress: Int = 0,
    val progressMax: Int = 0,
    val postedAtMs: Long,
)

sealed interface Guidance {
    data class Active(
        val maneuver: Maneuver,
        /** Metres to the maneuver, or -1 when the notification shows none. */
        val distanceM: Int,
        /** Street after the maneuver, or the bare instruction when it names none. */
        val street: String,
        val roundaboutExit: Int?,
        /** From the progress bar (metres travelled / route length); -1 when absent. */
        val remainingM: Int,
        /** From the "Arrive HH:mm" ETA; -1 when absent. */
        val remainingS: Int,
        /** Where on our own route the turn is; null from Google Maps. Tells two turns apart when their streets do not. */
        val turnAtM: Int? = null,
    ) : Guidance

    /** The app is finding a new route; keep showing the previous turn. */
    data object Recalculating : Guidance

    data object Unknown : Guidance
}

/**
 * Turns Google Maps' navigation notification into a turn. Measured on Google Maps 26.50 / Android 16 (2026-12-21):
 * title "100 m · Turn left onto P. Đỗ Đức Dục", text null, subText "Arrive 01:37", ProgressStyle progress =
 * metres travelled of progressMax. With Maps set to Vietnamese and no fix yet: title "Hướng về Ng. 4 P. Đỗ Đức Dục"
 * (no distance), subText "Đến nơi lúc 1:52", shortCriticalText empty. The maneuver is read from the words, not the arrow bitmap, so we never ship
 * Google's artwork; English and Vietnamese phrasings are matched after folding accents.
 */
object MapsGuidance {
    const val GOOGLE_MAPS = "com.google.android.apps.maps"

    private val DISTANCE = Regex("""^\s*(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft|yd)\b""")
    private val ETA = Regex("""(\d{1,2})[:h](\d{2})\s*([AaPp][Mm])?""")
    private val EXIT_EN = Regex("""(\d+)(?:st|nd|rd|th)\s+exit""")
    private val EXIT_VI = Regex("""loi ra (?:thu |so )?(\d+)""")
    private val SEPARATOR = Regex("""\s+[·•]\s+""")

    // Folded (lowercase, no accents, đ -> d) phrases, checked in this order: specific before generic.
    private val RECALC = listOf("rerouting", "finding a better route", "recalculating", "dang tim tuyen", "dang tinh lai")
    private val ARRIVE = listOf("destination", "arrive at", "you have arrived", "diem den", "den noi", "da den")
    private val DEPART = listOf("head ", "di ve huong", "di ve phia", "huong ve ")
    private val UTURN = listOf("u-turn", "u turn", "quay dau", "quay lai")
    private val ROUNDABOUT = listOf("roundabout", "traffic circle", "vong xuyen", "bung binh", "vong xoay")
    private val SHARP = listOf("sharp ", "re gap ", "queo gap ")
    private val SLIGHT = listOf("slight ", "keep ", "bear ", "fork", "chech ", "giu ", "di ve ben ", "re nhe ")
    private val LEFT = listOf("left", "trai")
    private val RIGHT = listOf("right", "phai")
    private val STREET_AFTER = listOf(" onto ", " on ", " toward ", " towards ", " vao ", " tren ", " ve phia ", "huong ve ", " sang ")

    fun parse(n: GuidanceNotice): Guidance {
        val title = n.title?.trim().orEmpty()
        val folded = fold(listOfNotNull(n.title, n.text).joinToString(" "))
        if (RECALC.any { it in folded }) return Guidance.Recalculating

        // "100 m · Turn left onto X"; older builds put the distance alone in the title and the instruction in text.
        val parts = title.split(SEPARATOR, limit = 2)
        val distanceM = parseDistanceM(parts[0]) ?: n.shortCriticalText?.let(::parseDistanceM)
        val instruction = when {
            parts.size == 2 && parseDistanceM(parts[0]) != null -> parts[1]
            parseDistanceM(title) != null -> n.text.orEmpty()
            else -> title
        }.trim()
        val maneuver = maneuverOf(fold(instruction)) ?: return Guidance.Unknown

        return Guidance.Active(
            maneuver = maneuver,
            distanceM = distanceM ?: -1,
            street = streetOf(instruction),
            roundaboutExit = if (maneuver == Maneuver.ROUNDABOUT) exitOf(fold(instruction)) else null,
            remainingM = if (n.progressMax > 0) (n.progressMax - n.progress).coerceAtLeast(0) else -1,
            remainingS = n.subText?.let { etaSeconds(it, n.postedAtMs) } ?: -1,
        )
    }

    fun maneuverOf(f: String): Maneuver? {
        fun has(words: List<String>) = words.any { it in f }
        // The first side word wins, so a street named "Right St" after "turn left" does not flip the arrow.
        val li = f.indexOfAny(LEFT)
        val ri = f.indexOfAny(RIGHT)
        val left = li < ri
        val right = ri < li
        return when {
            has(ARRIVE) -> Maneuver.ARRIVE
            has(UTURN) -> Maneuver.U_TURN
            has(ROUNDABOUT) -> Maneuver.ROUNDABOUT
            !left && !right -> when {
                has(DEPART) -> Maneuver.DEPART
                f.isNotBlank() -> Maneuver.CONTINUE
                else -> null
            }
            has(SHARP) -> if (right) Maneuver.SHARP_RIGHT else Maneuver.SHARP_LEFT
            has(SLIGHT) -> if (right) Maneuver.SLIGHT_RIGHT else Maneuver.SLIGHT_LEFT
            else -> if (right) Maneuver.RIGHT else Maneuver.LEFT
        }
    }

    private fun String.indexOfAny(words: List<String>) = words.map { indexOf(it) }.filter { it >= 0 }.minOrNull() ?: Int.MAX_VALUE

    fun parseDistanceM(s: String): Int? {
        val m = DISTANCE.find(s.lowercase()) ?: return null
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val metres = when (m.groupValues[2]) {
            "km" -> v * 1000
            "mi" -> v * 1609.344
            "ft" -> v * 0.3048
            "yd" -> v * 0.9144
            else -> v
        }
        return metres.roundToInt()
    }

    /** Text after the connector word ("onto", "vào"...), keeping the original accents. */
    fun streetOf(instruction: String): String {
        val f = fold(instruction)
        for (w in STREET_AFTER) {
            val i = f.indexOf(w)
            if (i >= 0) return instruction.substring(i + w.length).trim()
        }
        return instruction
    }

    private fun exitOf(f: String): Int? =
        (EXIT_EN.find(f) ?: EXIT_VI.find(f))?.groupValues?.get(1)?.toIntOrNull()

    /** Seconds from [nowMs] to the "HH:mm" in [s], in the phone's time zone; a time already past means tomorrow. */
    fun etaSeconds(s: String, nowMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Int? {
        val m = ETA.find(s) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        when (m.groupValues[3].lowercase()) {
            "pm" -> if (h < 12) h += 12
            "am" -> if (h == 12) h = 0
        }
        if (h > 23 || min > 59) return null
        val cal = java.util.Calendar.getInstance(zone).apply {
            timeInMillis = nowMs
            set(java.util.Calendar.HOUR_OF_DAY, h)
            set(java.util.Calendar.MINUTE, min)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        // Allow a minute of slack: the ETA is rounded, so "now" can be slightly past it.
        if (cal.timeInMillis < nowMs - 60_000) cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
        return ((cal.timeInMillis - nowMs) / 1000).toInt().coerceAtLeast(0)
    }

    /** Lowercase without accents, one output char per input char so indices map back to the original. */
    fun fold(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            val base = when (c) {
                'đ', 'Đ' -> 'd'
                else -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0]
            }
            sb.append(base.lowercaseChar())
        }
        return sb.toString()
    }
}
