package com.minavigate.nav

import java.net.URLDecoder

/**
 * A place to navigate to; [name] is what the user sees. [via] are points to pass on the way and [viaStreet] the street
 * the wanted route runs along, both from a shared Google Maps route.
 */
data class Destination(val name: String, val at: LatLon, val via: List<LatLon> = emptyList(), val viaStreet: String? = null)

/**
 * Coordinates from what other apps hand us: `geo:` URIs, Google Maps navigation and place links, or text that
 * contains one (Google Maps' "Share" puts a short link inside a sentence). Short links (maps.app.goo.gl) must be
 * expanded first; [shortLinkIn] finds them. Same inputs G Navigation accepts (docs/research §9.1), parsed our way.
 */
object Destinations {
    private val num = """(-?\d{1,3}\.\d+)"""
    private val patterns = listOf(
        Regex("""!3d$num!4d$num"""), // place pin inside a /maps/place/ URL: most precise, so checked first
        Regex("""^geo:$num,$num"""),
        Regex("""[?&](?:q|daddr|destination|ll|center|query)=$num,\s*$num"""),
        Regex("""google\.navigation:q=$num,$num"""),
        Regex("""@$num,$num"""),
    )

    fun parse(text: String): LatLon? {
        val t = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
        for (p in patterns) {
            val m = p.find(t) ?: continue
            val lat = m.groupValues[1].toDouble()
            val lon = m.groupValues[2].toDouble()
            if (lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) return LatLon(lat, lon)
        }
        return null
    }

    /** A label for a shared place: the `q=` text of a geo: URI or the /place/ name of a Maps URL. */
    fun nameIn(text: String): String? {
        val t = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
        Regex("""/maps/place/([^/@]+)""").find(t)?.let { return it.groupValues[1].replace('+', ' ') }
        Regex("""geo:[^?]*\?q=[^(]*\(([^)]+)\)""").find(t)?.let { return it.groupValues[1] }
        // Google Maps' share text is "<place name>\n<link>".
        return t.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("http") && !it.startsWith("geo:") }
    }

    fun shortLinkIn(text: String): String? =
        Regex("""https?://(?:maps\.app\.goo\.gl|goo\.gl/maps|g\.co/kgs)/\S+""").find(text)?.value
}
