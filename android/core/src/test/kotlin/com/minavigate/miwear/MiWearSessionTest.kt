package com.minavigate.miwear

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MiWearSessionTest {
    private val key = ByteArray(16) { (it * 13 + 5).toByte() }

    private fun rpk(pkg: String = "com.minavigate.app", filler: Int = 9000) = ByteArrayOutputStream().also { b ->
        ZipOutputStream(b).use { z ->
            z.putNextEntry(ZipEntry("manifest.json")); z.write("""{"package":"$pkg","name":"MiNavigate","versionCode":3}""".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("META-INF/CERT")); z.write(ByteArray(64)); z.closeEntry()
            z.putNextEntry(ZipEntry("app.js")); z.setMethod(ZipEntry.STORED).let { }; z.write(ByteArray(filler) { (it % 251).toByte() }); z.closeEntry()
        }
    }.toByteArray()

    private fun <T> withSession(band: MiWearTransport, k: ByteArray = key, block: suspend (MiWearSession) -> T): T = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val s = MiWearSession(band, k, scope, ackTimeoutMs = 400)
        s.start()
        try { withTimeout(30_000) { block(s) } } finally { s.close(); scope.cancel() }
    }

    @Test
    fun connectAuthenticatesAndLocksVelaCtr() {
        val band = FakeBand(key)
        val info = withSession(band) { it.connect().also { _ -> assertEquals(CipherMode.VELA_CTR, it.cipher) } }
        assertEquals("miwear.watch.n66gl", info.model)
        assertEquals("3.1.42", info.firmware)
        assertEquals(0, band.deviceTypeSeen, "SPP must announce Android")
    }

    @Test
    fun bleAnnouncesIos() {
        val band = FakeBand(key, kind = TransportKind.BLE)
        withSession(band) { it.connect() }
        assertEquals(1, band.deviceTypeSeen)
    }

    @Test
    fun wrongKeyFailsWithClearMessage() {
        val e = assertFailsWith<MiWearException> { withSession(FakeBand(key), ByteArray(16)) { it.connect() } }
        assertTrue(e.message!!.contains("does not match"))
    }

    @Test
    fun installUploadsAndVerifies() {
        val band = FakeBand(key)
        var progress = 0f
        val app = withSession(band) { it.connect(); it.install(rpk()) { p -> progress = p } }
        assertEquals("com.minavigate.app", app.packageName)
        assertEquals(1f, progress)
        assertEquals(listOf("com.minavigate.app"), band.installed)
    }

    @Test
    fun aBandThatHangsOnAPackageIsNotAskedToResume() {
        val e = assertFailsWith<MiWearException> { withSession(FakeBand(key, onPackage = FakeBand.OnPackage.HANG)) { it.connect(); it.install(rpk()) } }
        assertTrue(e is MiWearBandHungException, "$e")
    }

    @Test
    fun aCutOffDuringAPackageCanBeResumed() {
        assertFailsWith<MiWearLinkLostException> { withSession(FakeBand(key, onPackage = FakeBand.OnPackage.CUT)) { it.connect(); it.install(rpk()) } }
    }

    @Test
    fun installSurvivesDroppedFrames() {
        val band = FakeBand(key, dropEveryNthFrame = 4)
        val app = withSession(band) { it.connect(); it.install(rpk(filler = 20_000)) }
        assertEquals("com.minavigate.app", app.packageName)
    }

    @Test
    fun uninstallRemovesOnlyThatApp() {
        val band = FakeBand(key).also { it.installed += listOf("com.minavigate.app", "other.app") }
        assertTrue(withSession(band) { it.connect(); it.uninstall("com.minavigate.app") })
        assertEquals(listOf("other.app"), band.installed)
    }

    @Test
    fun uninstallOfAMissingAppIsFalse() =
        assertEquals(false, withSession(FakeBand(key)) { it.connect(); it.uninstall("com.minavigate.app") })

    @Test
    fun uninstallTheBandIgnoresIsReported() {
        val band = FakeBand(key, honoursUninstall = false).also { it.installed += "com.minavigate.app" }
        val e = assertFailsWith<MiWearException> { withSession(band) { it.connect(); it.uninstall("com.minavigate.app") } }
        assertTrue(e.message!!.contains("still lists"))
    }

    /** Must be retryable: on 2026-12-22 the band refused sessions for minutes and installs gave up at once. */
    @Test
    fun bandNotOpeningASessionIsRetryable() {
        assertFailsWith<MiWearBandBusyException> { withSession(FakeBand(key, opensSessions = false)) { it.connect() } }
    }

    @Test
    fun interconnectRoundTrip() {
        val band = FakeBand(key).also { it.installed += "com.minavigate.app" }
        val reply = withSession(band) { s ->
            s.connect()
            val ref = s.openInterconnect("com.minavigate.app")
            coroutineScope {
                val waiter = async(start = CoroutineStart.UNDISPATCHED) { s.appMessages.first() }
                s.sendToApp(ref, """{"t":"pi","s":1}""".toByteArray())
                waiter.await()
            }
        }
        assertEquals("com.minavigate.app", band.launched)
        assertEquals(1L, band.phoneStatus)
        assertEquals("com.minavigate.app", reply.first.packageName)
        assertEquals("""echo:{"t":"pi","s":1}""", String(reply.second))
    }

    @Test
    fun interconnectWithKnownRefSkipsTheAppList() {
        // The band lists nothing, so only the known ref can make this open succeed.
        val band = FakeBand(key)
        val known = RpkRef("com.minavigate.app", ByteArray(20) { 7 })
        val ref = withSession(band) { s ->
            s.connect()
            s.openInterconnect("com.minavigate.app", known).also {
                // A later round trip proves the band has handled 20/4 and 20/7 (it answers in order).
                assertTrue(s.listApps().isEmpty())
            }
        }
        assertSame(known, ref)
        assertEquals("com.minavigate.app", band.launched)
        assertEquals(1L, band.phoneStatus)
    }

    @Test
    fun interconnectNeedsTheAppInstalled() {
        val e = assertFailsWith<MiWearException> { withSession(FakeBand(key)) { it.connect(); it.openInterconnect("com.minavigate.app") } }
        assertTrue(e.message!!.contains("not installed"))
    }

    @Test
    fun bandClosingTheLinkFailsCleanly() {
        val band = FakeBand(key)
        val e = assertFailsWith<MiWearException> { withSession(band) { it.connect(); band.close(); it.listApps() } }
        assertTrue(e.message!!.contains("closed"))
    }

    @Test
    fun aDroppedLinkEndsAWaitAtOnce() {
        val band = FakeBand(key, replyToThirdParty = false)
        val ms = withSession(band) { s ->
            s.connect(withApps = false)
            coroutineScope {
                val list = async { runCatching { s.listApps() } }
                kotlinx.coroutines.delay(100)
                val t0 = System.nanoTime()
                band.close()
                assertTrue(list.await().exceptionOrNull() is MiWearLinkLostException)
                (System.nanoTime() - t0) / 1_000_000
            }
        }
        assertTrue(ms < 1_000, "$ms ms, the request timeout is 5 s")
    }

    /** On device a peer takeover shows up as "Broken pipe" from a retransmit; it must not escape the scope. */
    @Test
    fun brokenPipeDuringRetransmitFailsCleanly() {
        val band = FakeBand(key)
        var broken = false
        val pipe = object : MiWearTransport by band {
            override suspend fun write(bytes: ByteArray) {
                if (broken) throw java.io.IOException("Broken pipe")
                band.write(bytes)
            }
        }
        val e = assertFailsWith<MiWearException> { withSession(pipe) { it.connect(); broken = true; it.listApps() } }
        assertTrue(e.message!!.contains("Broken pipe"))
    }

    @Test
    fun firmwareWithoutAppServiceIsReported() {
        val e = assertFailsWith<MiWearException> { withSession(FakeBand(key, replyToThirdParty = false)) { it.connect() } }
        assertTrue(e.message!!.contains("type 20"))
    }
}
