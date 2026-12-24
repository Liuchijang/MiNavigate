package com.minavigate.install

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearableLogImporterTest {
    // Synthetic keys only — never a real device key in tests.
    private val keyA = "00112233445566778899aabbccddeeff"
    private val keyB = "ffeeddccbbaa99887766554433221100"

    private fun deviceJson(key: String, did: String, model: String = "miwear.watch.n66gl", name: String = "Xiaomi Smart Band 9   ") =
        """12-20 22:00:00 I/RRLog: {"alias": null, "device": {"alias": "", "detail": {"authKey": null, """ +
            """"beaconKey": "0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f", "encryptKey": "$key", "mac": "AB:CD", "token": "$key"}, """ +
            """"did": "$did", "extraValues": {}, "identifier": "$did", "model": "$model", "name": "$name", "status": 1}}"""

    @Test
    fun parsesKeyDidModelName() {
        val c = WearableLogImporter.parse(deviceJson(keyA, "869720103")).single()
        assertEquals("869720103", c.did)
        assertEquals("miwear.watch.n66gl", c.model)
        assertEquals("Xiaomi Smart Band 9", c.name)
        assertEquals(keyA, c.authKeyHex)
    }

    @Test
    fun lastCopyWinsPerDevice() {
        val text = listOf(deviceJson(keyA, "1"), "noise", deviceJson(keyB, "1")).joinToString("\n")
        assertEquals(keyB, WearableLogImporter.parse(text).single().authKeyHex)
    }

    @Test
    fun ignoresNullOrMalformedKeys() {
        val text = """{"encryptKey": null, "did": "1"} {"encryptKey": "abc", "did": "2"}"""
        assertTrue(WearableLogImporter.parse(text).isEmpty())
    }

    @Test
    fun toStringNeverLeaksKey() {
        val c = WearableLogImporter.parse(deviceJson(keyA, "1")).single()
        assertFalse(c.toString().contains(keyA))
    }

    @Test
    fun parsesZipAndPrefersWearable() {
        val bytes = ByteArrayOutputStream().also { bos ->
            ZipOutputStream(bos).use { z ->
                z.putNextEntry(ZipEntry("XiaomiFit.main.log"))
                z.write((deviceJson(keyB, "9", model = "xiaomi.phone.x") + "\n" + deviceJson(keyA, "1")).toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("readme.txt"))
                z.write(deviceJson(keyB, "2").toByteArray())
                z.closeEntry()
            }
        }.toByteArray()
        val found = WearableLogImporter.parseZip(ByteArrayInputStream(bytes))
        assertEquals(2, found.size, "non-.log entries are skipped")
        assertEquals("1", WearableLogImporter.pickBand(found)?.did)
    }

    @Test
    fun hexKeyValidation() {
        assertNull(BandCredentials.parseHexKey("xyz"))
        assertEquals(16, BandCredentials.parseHexKey(keyA)?.size)
    }
}
