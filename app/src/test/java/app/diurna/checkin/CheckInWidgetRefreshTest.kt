package app.diurna.checkin

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class CheckInWidgetRefreshTest {
    private val nextDay = LocalDateTime.of(2026, 11, 30, 0, 0)

    @Test fun justBeforeMidnightGoesToTheComingMidnight() {
        assertEquals(nextDay, CheckInWidgetRefresh.nextMidnight(LocalDateTime.of(2026, 11, 29, 23, 59)))
    }

    @Test fun midnightItselfGoesToTheNextOne() {
        assertEquals(nextDay, CheckInWidgetRefresh.nextMidnight(LocalDateTime.of(2026, 11, 29, 0, 0)))
    }

    @Test fun middayGoesToTheComingMidnight() {
        assertEquals(nextDay, CheckInWidgetRefresh.nextMidnight(LocalDateTime.of(2026, 11, 29, 12, 0)))
    }
}
