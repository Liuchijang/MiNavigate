package com.minavigate.log

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CappedLogTest {
    private val dir = Files.createTempDirectory("ridelog").toFile().apply { deleteOnExit() }

    @Test fun neverGrowsPastItsLimitAndKeepsTheNewest() {
        for (restart in 0 until 5) {
            val log = CappedLog(dir, maxFileBytes = 1_000, maxFiles = 3)
            for (i in 0 until 100) {
                log.write("t", "run $restart line $i")
                assertTrue(log.files().sumOf { it.length() } <= 3_000)
            }
            log.close()
        }
        val files = CappedLog(dir, 1_000, 3).files()
        assertEquals(3, files.size)
        assertTrue(files.last().readText().endsWith("run 4 line 99\n"))
    }

    @Test fun sensitiveTextIsTakenOut() {
        val cases = mapOf(
            "adb command: nav-route:21.0398,105.8440,21.0330,105.8545,12" to listOf("21.03", "105.8"),
            "tile k.1.26iz.-6c0f 1111 B render 503 ms, receipt none" to listOf("26iz", "6c0f"),
            "tile 1b.1.-60rf.2xmy.1 102 B" to listOf("60rf", "2xmy"),
            "band: rc 3.1.6hzk.1mct" to listOf("6hzk"),
            "turn k.1 -> 3.1 after 0 ms, ready=true" to listOf("k.1", "3.1"),
            "Guidance: unreadable notification \"Về nhà · 12 Phố Huế\"" to listOf("nhà", "Huế"),
            "Unable to reach https://example.org/api?lat=21.03&lon=105.85" to listOf("example", "lat"),
            "device 02:00:5E:10:AB:CD" to listOf("02:00", "AB:CD"),
            "key 00112233445566778899aabbccddeeff" to listOf("0011", "eeff"),
        )
        for ((line, secrets) in cases) for (s in secrets) assertFalse(s in LogScrub.clean(line), "$s in ${LogScrub.clean(line)}")
    }

    @Test fun whatTheTestsNeedStays() {
        for (s in listOf(
            "band: stall 442 ride: step x1 0, stored x1 438", "Band app 1.8.10 can: tile, hap, patch, ahead",
            "patch p959174 25x48 249 B, 132 ms ok=true", "Session up in 756 ms (retake 1)", "gps 4 m, 11.8 m/s, along 1234 m, off 3 m",
        )) assertEquals(s, LogScrub.clean(s))
        assertEquals("tile <tile> 1111 B render 503 ms", LogScrub.clean("tile k.1.26iz.-6c0f 1111 B render 503 ms"))
        assertEquals("a b", LogScrub.clean("a\nb"))
    }
}
