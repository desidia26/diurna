package app.diurna.ui

import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.diurna.domain.DailyMetrics
import app.diurna.domain.DailyMetrics.TallyEntry
import app.diurna.ui.theme.DiurnaTheme
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** CI emulator only, like the other device tests. */
class TallyMetricRowTest {
    @get:Rule val compose = createComposeRule()
    private val water = DailyMetrics.Def(7, "Water", DailyMetrics.Kind.TALLY, unit = "ml", quickAdd = 250.0, goal = 2000.0)
    private val adds = listOf(TallyEntry(1, "08:10", 500.0), TallyEntry(2, "11:45", 250.0), TallyEntry(3, "16:05", 250.0))

    @Before fun emulatorOnly() {
        assumeTrue(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("Emulator") || Build.MODEL.contains("sdk"))
    }

    private val added = mutableListOf<Double>()
    private val amounts = mutableListOf<Pair<Long, Double>>()
    private val deleted = mutableListOf<Long>()
    private var toggles = 0

    private fun show(entries: List<TallyEntry>, open: Boolean, today: Boolean = true, def: DailyMetrics.Def = water) = compose.setContent {
        DiurnaTheme {
            TallyMetricRow(
                def, entries, today = today, open = open, onToggle = { toggles++ }, onAdd = { added += it },
                onSetAmount = { id, a -> amounts += id to a }, onSetTime = { _, _ -> }, onDelete = { deleted += it },
            )
        }
    }

    @Test fun foldedShowsTheTotalAndAddsInOneTap() {
        show(adds, open = false)
        compose.onNodeWithText("1000 / 2000 ml").assertIsDisplayed()
        compose.onNodeWithText("3 adds · last 16:05").assertIsDisplayed()
        compose.onNodeWithText("+250").performClick()
        assertEquals(listOf(250.0), added)
        compose.onNodeWithText("3 adds · last 16:05").performClick()
        assertEquals("the row opens the list", 1, toggles)
    }

    @Test fun openListEditsAndRemoves() {
        show(adds, open = true)
        compose.onNodeWithContentDescription("Remove the 16:05 add").performClick()
        assertEquals(listOf(3L), deleted)
        compose.onNodeWithContentDescription("Amount at 11:45").performTextReplacement("300")
        compose.onNodeWithContentDescription("Amount at 11:45").performTextReplacement("0")
        assertEquals("0 doesn't write", listOf(2L to 300.0), amounts)
    }

    @Test fun plusTypesAnyAmount() {
        show(adds, open = true)
        compose.onNodeWithContentDescription("Add another amount").performClick()
        compose.onNodeWithContentDescription("New amount").performTextInput("125")
        compose.onNodeWithContentDescription("New amount").performImeAction()
        assertEquals(listOf(125.0), added)
    }

    @Test fun emptyPastDayAndNoQuickAdd() {
        show(emptyList(), open = false, today = false, def = water.copy(quickAdd = null, goal = null, unit = null))
        compose.onNodeWithText("none").assertIsDisplayed()
        compose.onNodeWithText("0").assertIsDisplayed()
        compose.onNodeWithText("+1").performClick()
        assertEquals(listOf(1.0), added)
    }
}
