package com.minavigate.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NavFramerTest {
    private var now = 0L
    private val framer = NavFramer { now }
    private fun nav(d: Int, street: String = "Le Loi", m: Maneuver = Maneuver.RIGHT) =
        NavFramer.Nav(m, d, street, 1000, 300)

    @Test
    fun firstFrameIsKeyThenDeltas() {
        val k = assertIs<NavKey>(framer.frame(nav(200)))
        now = 1_000
        val d = assertIs<NavDelta>(framer.frame(nav(190)))
        assertEquals(k.key, d.baseKey)
        assertEquals(emptyMap(), d.changed)
    }

    @Test
    fun warmupForcesKeyAfter2500ms() {
        framer.frame(nav(200))
        now = 2_600
        assertIs<NavKey>(framer.frame(nav(180)))
    }

    @Test
    fun steadyStateAllowsDeltaUpTo20s() {
        framer.frame(nav(200))
        now = 20_000
        framer.frame(nav(150)) // key refresh after warmup window
        now = 39_000
        assertIs<NavDelta>(framer.frame(nav(100)))
        now = 41_000
        assertIs<NavKey>(framer.frame(nav(90)))
    }

    @Test
    fun whatTheBandCountsByItselfIsNotSent() {
        fun at(d: Int, rd: Int, v: Int = 80, rt: Int = 300) = NavFramer.Nav(Maneuver.RIGHT, d, "Le Loi", rd, rt, v)
        assertFalse(framer.known(at(400, 1000)))
        framer.frame(at(400, 1000))
        now = 2_000
        assertTrue(framer.known(at(384, 984)))
        assertFalse(framer.known(at(370, 970)), "faster than told")
        assertFalse(framer.known(at(384, 984, v = 0)), "a stop is told")
        assertFalse(framer.known(at(384, 984, rt = 200)), "other minutes")
        assertFalse(framer.known(at(384, 984).copy(street = "Hai Ba Trung")))
        now = 6_000
        assertFalse(framer.known(at(352, 952)), "said again now and then")
        framer.frame(at(105, 700))
        now = 7_000
        assertFalse(framer.known(at(97, 692)), "every second near the turn")
    }

    @Test
    fun deltaCarriesChangedFields() {
        framer.frame(nav(200))
        now = 500
        val d = assertIs<NavDelta>(framer.frame(nav(20, street = "Hai Ba Trung", m = Maneuver.LEFT)))
        assertEquals(mapOf("m" to "2", "st" to "Hai Ba Trung"), d.changed)
    }

    @Test
    fun longChangeFallsBackToKey() {
        framer.frame(nav(200))
        now = 500
        assertIs<NavKey>(framer.frame(nav(20, street = "x".repeat(200))))
    }
}
