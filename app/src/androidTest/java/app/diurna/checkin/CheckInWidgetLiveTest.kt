package app.diurna.checkin

import androidx.compose.ui.test.junit4.createComposeRule
import app.diurna.domain.CheckInWidgetRows
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * What the widget's session keeps drawing. Glance's own test harness takes one frame, so the
 * recomposition after a second tap or midnight is checked on [liveRows] in a plain composition.
 */
class CheckInWidgetLiveTest {
    @get:Rule val compose = createComposeRule()

    private val day = LocalDate.of(2026, 11, 29)
    private fun water(total: String) = listOf(CheckInWidgetRows.Tally(2, "Water", total, "+1", 1.0))

    private val realNow = widgetNow
    @Before fun pinToday() { widgetNow = { day.atTime(12, 0) } }
    @After fun restoreToday() { widgetNow = realNow }

    private var seen: Pair<LocalDate, List<CheckInWidgetRows.Row>?>? = null

    private fun show(rowsFor: (LocalDate) -> Flow<List<CheckInWidgetRows.Row>>, days: Flow<LocalDate>) {
        compose.setContent { seen = liveRows(rowsFor, days) }
        compose.waitForIdle()
    }

    /** A second tap in the same session: update() only recomposes, so rows read once would stay stale. */
    @Test fun eachChangeShows() {
        val rows = MutableStateFlow(water("1 / 8 gl"))
        show({ rows }, flowOf(day))
        assertEquals(water("1 / 8 gl"), seen?.second)
        rows.value = water("2 / 8 gl")
        compose.waitForIdle()
        assertEquals(water("2 / 8 gl"), seen?.second)
    }

    @Test fun nothingBeforeTheFirstRows() {
        show({ MutableSharedFlow() }, flowOf(day))
        assertNull(seen?.second)
    }

    /** After midnight both the rows and the day the row taps open move to the new day. */
    @Test fun followsTheDay() {
        val days = MutableStateFlow(day)
        val asked = mutableListOf<LocalDate>()
        show({ d -> asked += d; flowOf(water(d.toString())) }, days)
        assertEquals(day to water("2026-11-29"), seen)
        days.value = day.plusDays(1)
        compose.waitForIdle()
        assertEquals(day.plusDays(1) to water("2026-11-30"), seen)
        assertEquals(listOf(day, day.plusDays(1)), asked)
    }
}
