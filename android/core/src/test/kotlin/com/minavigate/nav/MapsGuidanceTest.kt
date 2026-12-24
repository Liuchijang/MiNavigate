package com.minavigate.nav

import com.minavigate.protocol.Maneuver
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MapsGuidanceTest {
    private fun notice(title: String?, text: String? = null, sub: String? = null, progress: Int = 0, max: Int = 0) =
        GuidanceNotice(title, text, sub, progress = progress, progressMax = max, postedAtMs = 0)

    private fun active(title: String, text: String? = null) = assertIs<Guidance.Active>(MapsGuidance.parse(notice(title, text)))

    @Test
    fun readsTheMeasuredGoogleMapsNotification() {
        // Captured from Google Maps 26.50 on the test phone, 2026-12-21.
        val g = assertIs<Guidance.Active>(
            MapsGuidance.parse(notice("100 m · Turn left onto P. Đỗ Đức Dục", sub = "Arrive 01:37", progress = 219, max = 2219)),
        )
        assertEquals(Maneuver.LEFT, g.maneuver)
        assertEquals(100, g.distanceM)
        assertEquals("P. Đỗ Đức Dục", g.street)
        assertEquals(2000, g.remainingM)
    }

    @Test
    fun englishManeuvers() {
        assertEquals(Maneuver.RIGHT, active("50 m · Turn right onto Lê Lợi").maneuver)
        assertEquals(Maneuver.SLIGHT_LEFT, active("300 m · Slight left onto Trần Phú").maneuver)
        assertEquals(Maneuver.SLIGHT_RIGHT, active("1.2 km · Keep right at the fork").maneuver)
        assertEquals(Maneuver.SHARP_LEFT, active("80 m · Sharp left").maneuver)
        assertEquals(Maneuver.U_TURN, active("200 m · Make a U-turn").maneuver)
        assertEquals(Maneuver.ARRIVE, active("40 m · Destination will be on the right").maneuver)
        assertEquals(Maneuver.DEPART, active("Head north on Phạm Hùng").maneuver)
        assertEquals(Maneuver.CONTINUE, active("2 km · Continue onto QL1A").maneuver)
        // The first side word decides, not one inside the street name.
        assertEquals(Maneuver.LEFT, active("Turn left onto Right Bank Rd").maneuver)
    }

    @Test
    fun vietnameseManeuversMatchWithOrWithoutAccents() {
        assertEquals(Maneuver.RIGHT, active("150 m · Rẽ phải vào Láng Hạ").maneuver)
        assertEquals("Láng Hạ", active("150 m · Rẽ phải vào Láng Hạ").street)
        assertEquals(Maneuver.LEFT, active("Re trai vao Kim Ma").maneuver)
        assertEquals(Maneuver.SLIGHT_LEFT, active("Chếch sang trái vào Nguyễn Trãi").maneuver)
        assertEquals("Nguyễn Trãi", active("Chếch sang trái vào Nguyễn Trãi").street)
        assertEquals(Maneuver.U_TURN, active("Quay đầu").maneuver)
        assertEquals(Maneuver.ARRIVE, active("Điểm đến ở bên phải").maneuver)
    }

    @Test
    fun vietnameseMapsWithoutDistance() {
        // Captured with Google Maps' app language set to Vietnamese, phone standing still, 2026-12-21.
        val g = assertIs<Guidance.Active>(MapsGuidance.parse(notice("Hướng về Ng. 4 P. Đỗ Đức Dục", sub = "Đến nơi lúc 1:52")))
        assertEquals(Maneuver.DEPART, g.maneuver)
        assertEquals(-1, g.distanceM)
        assertEquals("Ng. 4 P. Đỗ Đức Dục", g.street)
    }

    @Test
    fun roundaboutExitNumber() {
        val en = active("400 m · At the roundabout, take the 2nd exit onto Xuân Thủy")
        assertEquals(Maneuver.ROUNDABOUT, en.maneuver)
        assertEquals(2, en.roundaboutExit)
        assertEquals(3, active("Tại vòng xuyến, đi theo lối ra thứ 3 vào Kim Mã").roundaboutExit)
    }

    @Test
    fun distanceUnitsAndOldLayout() {
        assertEquals(1200, MapsGuidance.parseDistanceM("1,2 km"))
        assertEquals(152, MapsGuidance.parseDistanceM("500 ft"))
        // Distance alone in the title, instruction in the text.
        val g = active("250 m", "Turn right onto Cầu Giấy")
        assertEquals(250, g.distanceM)
        assertEquals(Maneuver.RIGHT, g.maneuver)
    }

    @Test
    fun recalculatingKeepsThePreviousTurn() {
        assertIs<Guidance.Recalculating>(MapsGuidance.parse(notice("Rerouting...")))
        assertIs<Guidance.Recalculating>(MapsGuidance.parse(notice("Đang tìm tuyến đường tốt hơn")))
        assertIs<Guidance.Unknown>(MapsGuidance.parse(notice(null)))
    }

    @Test
    fun etaWrapsPastMidnight() {
        val utc = TimeZone.getTimeZone("UTC")
        val at2350 = 23L * 3600_000 + 50 * 60_000
        assertEquals(20 * 60, MapsGuidance.etaSeconds("Arrive 00:10", at2350, utc))
        assertEquals(5 * 60, MapsGuidance.etaSeconds("Arrive 11:55 PM", at2350, utc))
        assertEquals(0, MapsGuidance.etaSeconds("Đến lúc 23:50", at2350 + 20_000, utc))
    }
}
