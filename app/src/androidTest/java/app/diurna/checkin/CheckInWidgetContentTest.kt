package app.diurna.checkin

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasContentDescriptionEqualTo
import androidx.glance.testing.unit.hasTextEqualTo
import androidx.test.platform.app.InstrumentationRegistry
import app.diurna.domain.CheckInWidgetRows
import org.junit.Test

/** The widget's layout from plain rows, no database: labels, selected answer, the cut and the empty state. */
class CheckInWidgetContentTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun yesNoRowShowsBothAnswers() = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable { CheckInWidget().Content(listOf(CheckInWidgetRows.YesNo(1, "Took meds", answer = true))) }
        onNode(hasTextEqualTo("Took meds")).assertExists()
        onNode(hasTextEqualTo("Yes")).assertExists()
        onNode(hasTextEqualTo("No")).assertExists()
        onNode(hasContentDescriptionEqualTo("Yes, selected")).assertExists()
        onNode(hasContentDescriptionEqualTo("No")).assertExists()
        onNode(hasContentDescriptionEqualTo("No, selected")).assertDoesNotExist()
    }

    @Test fun unansweredYesNoHasNothingSelected() = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable { CheckInWidget().Content(listOf(CheckInWidgetRows.YesNo(1, "Took meds", answer = null))) }
        onNode(hasContentDescriptionEqualTo("Yes")).assertExists()
        onNode(hasContentDescriptionEqualTo("No")).assertExists()
    }

    @Test fun tallyRowShowsTotalAndAddLabel() = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable { CheckInWidget().Content(listOf(CheckInWidgetRows.Tally(2, "Water", "5 / 8 gl", "+1", 1.0))) }
        onNode(hasTextEqualTo("Water")).assertExists()
        onNode(hasTextEqualTo("5 / 8 gl")).assertExists()
        onNode(hasTextEqualTo("+1")).assertExists()
        onNode(hasContentDescriptionEqualTo("Add 1 to Water")).assertExists()
    }

    private val five = (1L..5L).map { CheckInWidgetRows.YesNo(it, "Metric $it", answer = null) }

    @Test fun rowsThatDontFitBecomeAMoreLine() = runGlanceAppWidgetUnitTest {
        setContext(context)
        // 24dp padding + 24dp header + three 48dp lines: two rows and the "more" line.
        setAppWidgetSize(DpSize(300.dp, 192.dp))
        provideComposable { CheckInWidget().Content(five) }
        onNode(hasTextEqualTo("Metric 1")).assertExists()
        onNode(hasTextEqualTo("Metric 2")).assertExists()
        onNode(hasTextEqualTo("Metric 3")).assertDoesNotExist()
        onNode(hasTextEqualTo(CheckInWidgetRows.more(3))).assertExists()
    }

    @Test fun allRowsShowWhenTheyFit() = runGlanceAppWidgetUnitTest {
        setContext(context)
        setAppWidgetSize(DpSize(300.dp, 400.dp))
        provideComposable { CheckInWidget().Content(five) }
        onNode(hasTextEqualTo("Metric 5")).assertExists()
        onNode(hasTextEqualTo(CheckInWidgetRows.more(0))).assertDoesNotExist()
    }

    @Test fun headerOnlyBeforeRowsArrive() = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable { CheckInWidget().Content(null) }
        onNode(hasTextEqualTo("Check-in · Today")).assertExists()
        onNode(hasTextEqualTo(CheckInWidgetRows.EMPTY)).assertDoesNotExist()
    }

    @Test fun emptyRowsShowSetupHint() = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable { CheckInWidget().Content(emptyList()) }
        onNode(hasTextEqualTo(CheckInWidgetRows.EMPTY)).assertExists()
    }
}
