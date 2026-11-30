package app.diurna.checkin

import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasContentDescriptionEqualTo
import androidx.glance.testing.unit.hasTextEqualTo
import androidx.test.platform.app.InstrumentationRegistry
import app.diurna.domain.CheckInWidgetRows
import org.junit.Test

/** The widget's layout from plain rows, no database: labels, selected answer and the empty state. */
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
    }

    @Test fun emptyRowsShowSetupHint() = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable { CheckInWidget().Content(emptyList()) }
        onNode(hasTextEqualTo(CheckInWidgetRows.EMPTY)).assertExists()
    }
}
