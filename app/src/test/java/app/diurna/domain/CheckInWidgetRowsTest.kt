package app.diurna.domain

import app.diurna.domain.DailyMetrics.Def
import app.diurna.domain.DailyMetrics.Kind
import app.diurna.domain.DailyMetrics.TallyEntry
import app.diurna.domain.DailyMetrics.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckInWidgetRowsTest {
    private fun adds(vararg amounts: Double) = amounts.mapIndexed { i, a -> TallyEntry(i.toLong(), "09:0$i", a) }

    @Test fun onlyActiveYesNoAndTallyInDefinitionOrder() {
        val defs = listOf(
            Def(1, "Mood", Kind.SCALE), Def(2, "Meds", Kind.YES_NO), Def(3, "Headache", Kind.LOG),
            Def(4, "Water", Kind.TALLY), Def(5, "Old", Kind.YES_NO, archived = true), Def(6, "Notes", Kind.TEXT),
        )
        assertEquals(listOf(2L, 4L), CheckInWidgetRows.rows(defs, emptyMap(), emptyMap()).map { it.metricId })
    }

    @Test fun yesNoAnswerFromStoredValue() {
        val defs = listOf(Def(1, "A", Kind.YES_NO), Def(2, "B", Kind.YES_NO), Def(3, "C", Kind.YES_NO))
        val rows = CheckInWidgetRows.rows(defs, mapOf(1L to Value(1.0), 2L to Value(0.0)), emptyMap())
        assertEquals(listOf(true, false, null), rows.map { (it as CheckInWidgetRows.YesNo).answer })
    }

    @Test fun tallyTotalWithoutGoal() {
        fun total(unit: String?, vararg a: Double) = CheckInWidgetRows.rows(
            listOf(Def(1, "T", Kind.TALLY, unit = unit)), emptyMap(), mapOf(1L to adds(*a)),
        ).single().let { (it as CheckInWidgetRows.Tally).total }
        assertEquals("2", total(null, 1.0, 1.0))
        assertEquals("500 ml", total("ml", 250.0, 250.0))
        assertEquals("0", total(null))
    }

    @Test fun tallyTotalWithGoal() {
        val row = CheckInWidgetRows.rows(
            listOf(Def(1, "Water", Kind.TALLY, unit = "gl", goal = 8.0)), emptyMap(), mapOf(1L to adds(2.0, 3.0)),
        ).single() as CheckInWidgetRows.Tally
        assertEquals("5 / 8 gl", row.total)
    }

    @Test fun addLabelAndAmount() {
        fun row(q: Double?) = CheckInWidgetRows.rows(
            listOf(Def(1, "T", Kind.TALLY, quickAdd = q)), emptyMap(), emptyMap(),
        ).single() as CheckInWidgetRows.Tally
        assertEquals("+1", row(null).addLabel)
        assertEquals(1.0, row(null).amount, 0.0)
        assertEquals("+250", row(250.0).addLabel)
        assertEquals("+0.5", row(0.5).addLabel)
    }

    @Test fun noQualifyingMetricsGivesNoRows() {
        val defs = listOf(Def(1, "Mood", Kind.SCALE), Def(2, "Notes", Kind.TEXT))
        assertTrue(CheckInWidgetRows.rows(defs, emptyMap(), emptyMap()).isEmpty())
    }

    private fun yesNos(n: Int) = (1..n).map { CheckInWidgetRows.YesNo(it.toLong(), "M$it", null) }

    @Test fun fitKeepsAllRowsThatFit() {
        val rows = yesNos(3)
        assertEquals(rows to 0, CheckInWidgetRows.fit(rows, 3))
        assertEquals(rows to 0, CheckInWidgetRows.fit(rows, 5))
    }

    @Test fun fitLeavesRoomForTheMoreLine() {
        val rows = yesNos(5)
        assertEquals(rows.take(2) to 3, CheckInWidgetRows.fit(rows, 3))
    }

    @Test fun fitShowsAtLeastOneLine() {
        val rows = yesNos(4)
        assertEquals(rows.take(1) to 0, CheckInWidgetRows.fit(rows.take(1), 0))
        assertEquals(emptyList<CheckInWidgetRows.Row>() to 4, CheckInWidgetRows.fit(rows, 0))
        assertEquals(emptyList<CheckInWidgetRows.Row>() to 4, CheckInWidgetRows.fit(rows, 1))
    }
}
