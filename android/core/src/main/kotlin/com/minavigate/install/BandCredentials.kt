package com.minavigate.install

import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Credentials needed to talk to the band directly over Bluetooth. The key is the band's own
 * 16-byte auth key, which Mi Fitness writes into its exported diagnostic log as `encryptKey`.
 */
class BandCredentials(val did: String, val model: String, val name: String, val authKey: ByteArray) {
    init {
        require(authKey.size == 16) { "auth key must be 16 bytes" }
    }

    val authKeyHex: String get() = authKey.joinToString("") { "%02x".format(it) }

    // Never let the key reach logcat or crash reports by accident.
    override fun toString() = "BandCredentials(did=$did, model=$model, name=$name, key=****)"

    override fun equals(other: Any?) =
        other is BandCredentials && did == other.did && model == other.model && authKey.contentEquals(other.authKey)

    override fun hashCode() = did.hashCode()

    companion object {
        fun parseHexKey(hex: String): ByteArray? {
            val h = hex.trim()
            if (!KEY_HEX.matches(h)) return null
            return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }

        private val KEY_HEX = Regex("[0-9a-fA-F]{32}")
    }
}

/**
 * Reads band credentials out of a Mi Fitness log export (a zip in `Download/wearablelog`, produced by
 * tapping the About icon repeatedly). The device JSON is logged many times; the last copy wins.
 */
object WearableLogImporter {
    private val KEY = Regex(""""encryptKey"\s*:\s*"([0-9a-fA-F]{32})"""")
    private val DID = Regex(""""did"\s*:\s*"([^"]+)"""")
    private val MODEL = Regex(""""model"\s*:\s*"([^"]+)"""")
    private val NAME = Regex(""""name"\s*:\s*"([^"]+)"""")

    /** In the logged JSON, did/model/name follow the key within the same device object. */
    private const val LOOKAHEAD = 800

    fun parse(text: String): List<BandCredentials> {
        val byDid = LinkedHashMap<String, BandCredentials>()
        for (m in KEY.findAll(text)) {
            val tail = text.substring(m.range.last + 1, minOf(text.length, m.range.last + 1 + LOOKAHEAD))
            val did = DID.find(tail)?.groupValues?.get(1) ?: continue
            val model = MODEL.find(tail)?.groupValues?.get(1) ?: ""
            val name = NAME.find(tail)?.groupValues?.get(1)?.trim() ?: model
            val key = BandCredentials.parseHexKey(m.groupValues[1]) ?: continue
            byDid.remove(did)
            byDid[did] = BandCredentials(did, model, name, key)
        }
        return byDid.values.toList()
    }

    /** Scans every `.log` entry of the export zip. Entries can be large, so read them one at a time. */
    fun parseZip(input: InputStream): List<BandCredentials> {
        val all = LinkedHashMap<String, BandCredentials>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith(".log")) {
                    val text = zip.readBytes().toString(Charsets.UTF_8)
                    parse(text).forEach { all.remove(it.did); all[it.did] = it }
                }
            }
        }
        return all.values.toList()
    }

    /** Xiaomi wearable models are `miwear.watch.*`; prefer those over phones or other devices. */
    fun pickBand(found: List<BandCredentials>): BandCredentials? =
        found.lastOrNull { it.model.startsWith("miwear.") } ?: found.lastOrNull()
}
