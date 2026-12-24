package com.minavigate.log

import java.io.File
import java.io.FileOutputStream

/**
 * A log in files under [dir] that can never grow past [maxFiles] x [maxFileBytes]: the oldest file goes first. Every line passes
 * [LogScrub]. Not thread-safe.
 */
class CappedLog(private val dir: File, private val maxFileBytes: Long = 2_000_000, private val maxFiles: Int = 5) : java.io.Closeable {
    private var out: FileOutputStream? = null
    private var size = 0L

    /** [stamp] is written as it is; [line] is scrubbed and cut to one line. */
    fun write(stamp: String, line: String) {
        val bytes = "$stamp ${LogScrub.clean(line)}\n".toByteArray()
        if (out == null || size + bytes.size > maxFileBytes) open(bytes.size)
        out?.write(bytes)
        size += bytes.size
    }

    override fun close() { out?.close(); out = null }

    /** Oldest first. */
    fun files(): List<File> = dir.listFiles { f -> NAME.matches(f.name) }.orEmpty().sortedBy { it.name }

    private fun open(need: Int) {
        out?.close()
        dir.mkdirs()
        val last = files().lastOrNull()
        val next = if (last != null && last.length() + need <= maxFileBytes) last
        else File(dir, "ride-%06d.log".format((last?.let { NAME.matchEntire(it.name)!!.groupValues[1].toInt() } ?: 0) + 1))
        out = FileOutputStream(next, true)
        size = next.length()
        files().dropLast(maxFiles).forEach { it.delete() }
    }

    private companion object {
        val NAME = Regex("""ride-(\d{6,})\.log""")
    }
}

/**
 * Takes out what could say where the user was or let someone into the band: coordinates, map tile ids (they are positions on a
 * grid), headings, quoted text (place, street and notification titles), addresses, web links and long hex strings (keys).
 */
object LogScrub {
    private const val MAX_CHARS = 400
    private val RULES = listOf(
        Regex("""https?://\S+""") to "<link>",
        Regex("""\b(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\b""") to "<address>",
        Regex("""(?i)\b(?:0x)?[0-9a-f]{16,}\b""") to "<hex>",
        Regex("""["“][^"”]*["”]""") to "<text>",
        Regex("""-?\d{1,3}[.,]\d{3,}""") to "<number>",
        // "heading.version.tu.tv" and "heading.version" in base 36.
        Regex("""(?<=tile )[0-9a-z]+\.[0-9a-z]+\.-?[0-9a-z]+\.-?[0-9a-z]+""") to "<tile>",
        Regex("""\b[0-9a-z]{1,2}\.[0-9a-z]{1,2}\.-?[0-9a-z]+\.-?[0-9a-z]+\b""") to "<tile>",
        Regex("""turn [0-9a-z]+\.[0-9a-z]+ -> [0-9a-z]+\.[0-9a-z]+""") to "turn",
    )

    fun clean(line: String): String =
        RULES.fold(line.replace('\n', ' ').replace('\r', ' ')) { s, (rule, by) -> rule.replace(s, by) }.take(MAX_CHARS)
}
