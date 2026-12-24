package com.minavigate.nav

import com.minavigate.protocol.MapSpace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrailEraserTest {
    // 1 km north, then 500 m east.
    private val route = Route(listOf(LatLon(21.0, 105.8), LatLon(21.009, 105.8), LatLon(21.009, 105.805)))
    private val plan = HeadingPlan(route)
    private val z = 183
    private fun spot(m: Double) = RouteSpot(route, m)
    private fun spaceAt(m: Double) = MapSpace(plan.headingAt(m), 1)

    @Test fun everyDrivenMetreIsCoveredInItsOwnView() {
        val e = TrailEraser(z)
        val patches = ArrayList<TrailEraser.Patch>()
        for (m in 0..route.lengthM.toInt()) e.next(spaceAt(m.toDouble()), plan, spot(m.toDouble()))?.let { e.done(it); patches += it }
        for (m in 5..950 step 5) {
            val (u, v) = TilePlanner.grid(spaceAt(0.0), route.pointAt(m.toDouble()), z)
            assertTrue(patches.any { u >= it.left + 9 && u <= it.left + it.width - 9 && v >= it.top && v <= it.top + it.height }, "$m m")
        }
        assertTrue(patches.size in 60..115, "${patches.size} patches")
        assertTrue(patches.all { it.width * it.height < 80 * 80 }, "small pictures only")
    }

    @Test fun aheadOfTheRiderPatchesReachTheCornerButNotPastIt() {
        val e = TrailEraser(z)
        val corner = plan.nextTurnM(0.0)!!
        var clean = 0.0
        var n = 0
        for (m in 0 until corner.toInt()) {
            val p = e.next(spaceAt(0.0), plan, spot(m.toDouble()), TrailEraser.LONG_STEP_M + 16) ?: continue
            e.done(p); n++
            assertTrue(p.toM <= corner)
            clean = p.toM
            assertTrue(clean >= minOf(m + 20.0, corner - 3), "clean to $clean at $m m")
        }
        assertTrue(clean >= corner - 3, "$clean of $corner")
        assertTrue(n < 35, "$n patches")
    }

    @Test fun aPatchThatGotLostIsAskedForAgain() {
        val e = TrailEraser(z)
        assertNull(e.next(spaceAt(0.0), plan, spot(0.0)))
        val p = assertNotNull(e.next(spaceAt(0.0), plan, spot(30.0)))
        assertEquals(p, e.next(spaceAt(0.0), plan, spot(30.0)))
        e.done(p)
        assertNull(e.next(spaceAt(0.0), plan, spot(30.0)))
    }

    @Test fun roadDrivenWhileTheFirstTilesWereOnTheirWayIsErasedToo() {
        val e = TrailEraser(z)
        e.tileDrawn(spaceAt(0.0), 10.0)
        e.tileDrawn(spaceAt(0.0), 60.0)
        val p = assertNotNull(e.next(spaceAt(0.0), plan, spot(60.0)))
        val (_, v) = TilePlanner.grid(spaceAt(0.0), route.pointAt(10.0), z)
        assertTrue(v <= p.top + p.height && v >= p.top)
    }

    @Test fun roadAheadOfTheCornerIsNeverErased() {
        val e = TrailEraser(z)
        val corner = plan.nextTurnM(0.0)!!
        for (m in 0..(corner - 1).toInt()) e.next(spaceAt(0.0), plan, spot(m.toDouble()))?.let { assertTrue(it.toM <= corner); e.done(it) }
    }

    @Test fun afterALongTextViewOnlyWhatIsOnScreenIsCleaned() {
        val e = TrailEraser(z)
        e.next(spaceAt(0.0), plan, spot(0.0))
        var n = 0
        while (true) { e.done(e.next(spaceAt(0.0), plan, spot(800.0)) ?: break); n++ }
        assertTrue(n in 3..5, "$n")
    }
}
