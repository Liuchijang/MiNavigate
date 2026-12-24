package com.minavigate.app.net

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** The few web requests the app makes: plain, blocking, without cookies or anything about the user. */
object Http {
    private const val CONNECT_MS = 10_000

    /** The body; an [IOException] for anything but 200. [purpose] tells the server what the app wants it for. */
    fun get(url: String, purpose: String): String = open(url, purpose, readMs = 15_000) { c ->
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
    }

    /** The answer to [json], also that of a refusal: servers explain those in the body of a 4xx. */
    fun post(url: String, json: String, purpose: String): String = open(url, purpose, readMs = 20_000) { c ->
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(json.toByteArray()) }
        val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream ?: throw IOException("HTTP ${c.responseCode}")
        stream.use { String(it.readBytes(), Charsets.UTF_8) }
    }

    /** Where [url] redirects to, without going there; null when it does not. */
    fun redirect(url: String, purpose: String): String? = open(url, purpose, readMs = 10_000) { c ->
        c.instanceFollowRedirects = false
        c.getHeaderField("Location")
    }

    private fun <T> open(url: String, purpose: String, readMs: Int, use: (HttpURLConnection) -> T): T {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = CONNECT_MS
            c.readTimeout = readMs
            c.setRequestProperty("User-Agent", "MiNavigate (Android; $purpose)")
            return use(c)
        } finally {
            c.disconnect()
        }
    }
}
