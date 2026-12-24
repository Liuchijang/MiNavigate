package com.minavigate.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BandBudgetTest {
    @Test fun mapStopsAtTheLimitAndComesBackOnlyAfterAReset() {
        val b = BandBudget(BandBudget.MAP_LIMIT_BYTES - 100)
        b.add(99)
        assertTrue(b.mapAllowed.value)
        b.add(1)
        assertFalse(b.mapAllowed.value)
        b.add(50)
        assertFalse(b.mapAllowed.value)
        b.reset()
        assertTrue(b.mapAllowed.value)
        assertEquals(0, b.used.value)
    }

    @Test fun detailStopsLongBeforeTheMapDoes() {
        val b = BandBudget(BandBudget.DETAIL_LIMIT_BYTES - 1)
        assertTrue(b.detailed)
        b.add(1)
        assertTrue(!b.detailed && b.mapAllowed.value)
    }

    @Test fun countSurvivesARestartOfThePhoneApp() {
        var stored = 0L
        val b = BandBudget { stored = it }
        repeat(1000) { b.add(3_650) }
        assertTrue(b.used.value - stored < BandBudget.SAVE_EVERY_BYTES)
        assertFalse(BandBudget(stored).mapAllowed.value)
        b.reset()
        assertEquals(0, stored)
    }
}
