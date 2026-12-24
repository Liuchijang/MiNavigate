package com.minavigate.nav

import com.minavigate.nav.HapticCue.Stage
import com.minavigate.protocol.Maneuver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TurnHapticsTest {
    @Test
    fun prepareThenTurnOncePerTurn() {
        val h = TurnHaptics()
        assertNull(h.update(Maneuver.LEFT, 450, "Kim Mã"))
        assertEquals(HapticCue(Stage.PREPARE, 1, long = false), h.update(Maneuver.LEFT, 190, "Kim Mã"))
        assertNull(h.update(Maneuver.LEFT, 120, "Kim Mã"))
        assertEquals(HapticCue(Stage.TURN, 2, long = true), h.update(Maneuver.LEFT, 60, "Kim Mã"))
        assertNull(h.update(Maneuver.LEFT, 10, "Kim Mã"))
    }

    @Test
    fun firstSeenInsideTheTurnZoneSkipsPrepare() {
        val h = TurnHaptics()
        assertEquals(Stage.TURN, h.update(Maneuver.RIGHT, 30, "Láng")?.stage)
        assertNull(h.update(Maneuver.RIGHT, 20, "Láng"))
    }

    @Test
    fun nextTurnAndRearmAfterDistanceGrows() {
        val h = TurnHaptics()
        h.update(Maneuver.LEFT, 50, "A")
        assertEquals(Stage.TURN, h.update(Maneuver.RIGHT, 40, "B")?.stage)
        // Same turn but the distance jumped back up (reroute): buzz again when it comes near.
        assertNull(h.update(Maneuver.RIGHT, 400, "B"))
        assertEquals(Stage.PREPARE, h.update(Maneuver.RIGHT, 180, "B")?.stage)
    }

    @Test
    fun straightOnNeverBuzzes() {
        val h = TurnHaptics()
        assertNull(h.update(Maneuver.CONTINUE, 20, "QL1A"))
        assertNull(h.update(Maneuver.DEPART, 5, "QL1A"))
    }

    @Test
    fun distinctSidesOption() {
        val h = TurnHaptics(HapticSettings(distinctSides = true))
        assertEquals(1, h.update(Maneuver.LEFT, 150, "A")?.pulses)
        assertEquals(1, h.update(Maneuver.LEFT, 40, "A")?.pulses)
        assertEquals(2, h.update(Maneuver.SLIGHT_RIGHT, 150, "B")?.pulses)
        assertEquals(2, h.update(Maneuver.SLIGHT_RIGHT, 40, "B")?.pulses)
        assertEquals(3, h.update(Maneuver.U_TURN, 40, "C")?.pulses)
        assertEquals(HapticCue(Stage.ARRIVE, 3, long = true), h.update(Maneuver.ARRIVE, 20, ""))
    }

    @Test
    fun arrivalBuzzesOnce() {
        val h = TurnHaptics()
        assertNull(h.update(Maneuver.ARRIVE, 300, ""))
        assertEquals(HapticCue(Stage.ARRIVE, 2, long = true), h.update(Maneuver.ARRIVE, 30, ""))
        assertNull(h.update(Maneuver.ARRIVE, 5, ""))
        assertNull(h.arrival())
    }
}
