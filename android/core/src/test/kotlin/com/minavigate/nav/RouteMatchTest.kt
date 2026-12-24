package com.minavigate.nav

import com.minavigate.nav.HapticCue.Stage
import com.minavigate.protocol.Maneuver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What went wrong on the rides of 2026-12-23 evening: jumps along the route, riding back unnoticed, one turn buzzing twice. */
class RouteMatchTest {
    private val origin = LatLon(21.0, 105.8)
    private fun at(eastM: Double, northM: Double) =
        LatLon(origin.lat + northM / 111_195.0, origin.lon + eastM / (111_195.0 * Math.cos(Math.toRadians(origin.lat))))

    /** East 100 m, north 40 m, then back west beside itself. */
    private val block = Route(listOf(at(0.0, 0.0), at(100.0, 0.0), at(100.0, 40.0), at(-300.0, 40.0)))
    private val straight = Route(listOf(at(0.0, 0.0), at(1_000.0, 0.0)))

    @Test fun crossingToALaterLegIsLeavingTheRouteNotAJump() {
        val g = RouteGuide(block)
        for (x in 0..50 step 6) g.update(at(x.toDouble(), 0.0), 5.0, 90.0)
        var state: RouteGuide.State? = null
        for (y in 6..54 step 6) {
            state = g.update(at(50.0, y.toDouble()), 5.0, 0.0)
            if (state is RouteGuide.State.OffRoute) break
            assertTrue(assertIs<RouteGuide.State.OnRoute>(state).alongM < 60, "jumped to ${state.alongM} m at $y m north")
        }
        assertIs<RouteGuide.State.OffRoute>(state)
    }

    @Test fun aShortCutOntoALaterLegIsTakenOnceRidingItsWay() {
        val g = RouteGuide(block)
        for (x in 0..50 step 6) g.update(at(x.toDouble(), 0.0), 5.0, 90.0)
        for (y in 6..36 step 6) g.update(at(50.0, y.toDouble()), 5.0, 0.0)
        val s = assertIs<RouteGuide.State.OnRoute>(g.update(at(44.0, 40.0), 5.0, 270.0))
        assertEquals(196.0, s.alongM, 3.0)
    }

    @Test fun aLongGapWithoutFixesStillFindsTheRider() {
        val f = RouteFollower(straight)
        f.update(at(10.0, 0.0))
        assertEquals(310.0, f.update(at(310.0, 5.0)).alongM, 2.0)
    }

    @Test fun ridingBackIsNoticedWithinSeconds() {
        val g = RouteGuide(straight)
        for (x in 380..464 step 4) g.update(at(x.toDouble(), 2.0), 9.0, 90.0)
        val noticed = (1..100).first { g.update(at(464.0 - 3.5 * it, 2.0), 9.0, 270.0).let { s -> s is RouteGuide.State.OffRoute && s.backwards } }
        assertTrue(noticed <= 10, "only after $noticed s")
        assertIs<RouteGuide.State.OnRoute>(g.update(at(420.0, 2.0), 9.0, 90.0), "turned round again")
    }

    @Test fun standingStillWithDriftingFixesIsNotRidingBack() {
        val g = RouteGuide(straight)
        for (x in 380..464 step 4) g.update(at(x.toDouble(), 2.0), 9.0, 90.0)
        repeat(60) { assertIs<RouteGuide.State.OnRoute>(g.update(at(464.0 - it, 4.0), 9.0, null)) }
    }

    @Test fun oneTurnBuzzesOnceThoughTheCurrentStreetChangesItsName() {
        val h = TurnHaptics()
        assertEquals(Stage.TURN, h.update(Maneuver.LEFT, 46, "Ngõ 1", turnAtM = 515)?.stage)
        assertNull(h.update(Maneuver.LEFT, 44, "Ngõ 2", turnAtM = 515))
        assertEquals(Stage.TURN, h.update(Maneuver.LEFT, 40, "Ngõ 2", turnAtM = 560)?.stage, "the next left, into another unnamed street")
    }
}
