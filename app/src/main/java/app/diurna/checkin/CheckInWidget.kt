package app.diurna.checkin

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.ButtonDefaults
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.diurna.MainActivity
import app.diurna.container
import app.diurna.domain.CheckInWidgetRows
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Today for the widget's taps; tests swap it so a write's day can be checked. */
internal var widgetToday: () -> LocalDate = LocalDate::now

private val HourMinute = DateTimeFormatter.ofPattern("HH:mm")

private val MetricId = ActionParameters.Key<Long>("metricId")
private val Answer = ActionParameters.Key<Boolean>("answer")
private val Amount = ActionParameters.Key<Double>("amount")

// The app's theme colors (ui/theme/Theme.kt): Glance can't read MaterialTheme.
private val Ground = ColorProvider(Color(0xFF17171C))
private val Chip = ColorProvider(Color(0xFF26262D))
private val Purple = ColorProvider(Color(0xFFA78BFA))
private val OnPurple = ColorProvider(Color(0xFF1A1033))
private val White = ColorProvider(Color(0xFFECECF1))
private val Muted = ColorProvider(Color(0xFF9A9AA6))

/** Home-screen Check-in: today's yes/no and tally metrics, one tap each. */
class CheckInWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val metrics = context.container.dailyMetrics
        provideContent { Live(metrics::observeWidgetRows) }
    }

    /** Nothing is drawn until the first rows arrive, so the empty-state hint never flashes. */
    @Composable
    private fun Live(rowsFor: (LocalDate) -> Flow<List<CheckInWidgetRows.Row>>) {
        val (today, rows) = liveRows(rowsFor, days())
        rows?.let { Content(it, today) }
    }

    @Composable
    internal fun Content(rows: List<CheckInWidgetRows.Row>, today: LocalDate = widgetToday()) {
        val context = LocalContext.current
        Column(
            GlanceModifier.fillMaxSize().appWidgetBackground().background(Ground).cornerRadius(16.dp).padding(12.dp),
        ) {
            Text("Check-in · Today", GlanceModifier.padding(bottom = 6.dp), style = TextStyle(color = Muted, fontSize = 13.sp))
            if (rows.isEmpty()) {
                Text(
                    CheckInWidgetRows.EMPTY,
                    GlanceModifier.fillMaxWidth().clickable(actionStartActivity(MainActivity.showSetupIntent(context, "checkin"))),
                    style = TextStyle(color = White, fontSize = 14.sp),
                )
            } else {
                LazyColumn(GlanceModifier.fillMaxSize()) {
                    items(rows, itemId = { it.metricId }) { row ->
                        when (row) {
                            is CheckInWidgetRows.YesNo -> YesNoRow(context, today, row)
                            is CheckInWidgetRows.Tally -> TallyRow(context, today, row)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun YesNoRow(context: Context, today: LocalDate, row: CheckInWidgetRows.YesNo) {
        Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.name,
                GlanceModifier.defaultWeight().clickable(openCheckIn(context, today, null)),
                style = TextStyle(color = White, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
            AnswerButton("Yes", row, true)
            Spacer(GlanceModifier.width(6.dp))
            AnswerButton("No", row, false)
        }
    }

    @Composable
    private fun AnswerButton(label: String, row: CheckInWidgetRows.YesNo, answer: Boolean) {
        val selected = row.answer == answer
        Button(
            label,
            actionRunCallback<ToggleAnswerAction>(actionParametersOf(MetricId to row.metricId, Answer to answer)),
            GlanceModifier.semantics { contentDescription = if (selected) "$label, selected" else label },
            colors = if (selected) ButtonDefaults.buttonColors(Purple, OnPurple) else ButtonDefaults.buttonColors(Chip, White),
        )
    }

    @Composable
    private fun TallyRow(context: Context, today: LocalDate, row: CheckInWidgetRows.Tally) {
        Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(GlanceModifier.defaultWeight().clickable(openCheckIn(context, today, row.metricId)), verticalAlignment = Alignment.CenterVertically) {
                Text(row.name, style = TextStyle(color = White, fontSize = 15.sp, fontWeight = FontWeight.Medium), maxLines = 1)
                Spacer(GlanceModifier.width(8.dp))
                Text(row.total, style = TextStyle(color = Muted, fontSize = 14.sp), maxLines = 1)
            }
            Button(
                row.addLabel,
                actionRunCallback<AddTallyAction>(actionParametersOf(MetricId to row.metricId, Amount to row.amount)),
                colors = ButtonDefaults.buttonColors(Chip, White),
            )
        }
    }

    // Glance gives each clickable its own data Uri, so two rows' intents never collapse into one.
    private fun openCheckIn(context: Context, today: LocalDate, tallyId: Long?) =
        actionStartActivity(MainActivity.showCheckInIntent(context, today, tallyId))
}

/**
 * Today, again whenever it changes. Checked at least once a minute rather than slept until midnight,
 * so a clock or time-zone change while the session is open is caught too.
 */
private fun days(): Flow<LocalDate> = flow {
    while (true) {
        emit(widgetToday())
        val untilMidnight = Duration.between(LocalDateTime.now(), LocalDate.now().plusDays(1).atStartOfDay()).toMillis()
        delay(untilMidnight.coerceIn(1_000, 60_000))
    }
}.distinctUntilChanged()

/**
 * Today and its rows, collected in the composition rather than loaded once in provideGlance: while
 * Glance's session is alive, update() only recomposes, so rows read up front would stay as they
 * were after the first tap. Rows are null until the day's first arrive.
 */
@Composable
internal fun liveRows(
    rowsFor: (LocalDate) -> Flow<List<CheckInWidgetRows.Row>>,
    days: Flow<LocalDate>,
): Pair<LocalDate, List<CheckInWidgetRows.Row>?> {
    val today by remember { days }.collectAsState(widgetToday())
    val rows by remember(today) { rowsFor(today) }.collectAsState(null)
    return today to rows
}

/** Only re-renders (the launcher's APPWIDGET_UPDATE); every write comes through the callbacks below. */
class CheckInWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CheckInWidget()

    // The first widget placed starts the midnight redraw; removing the last one stops it.
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        CheckInWidgetRefresh.scheduleMidnight(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        CheckInWidgetRefresh.cancelMidnight(context)
    }
}

/** Yes or No on today's metric; the repository reads the stored answer, so tapping it again clears it. */
class ToggleAnswerAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[MetricId] ?: return
        val answer = parameters[Answer] ?: return
        context.container.dailyMetrics.toggleAnswer(widgetToday(), id, answer)
        CheckInWidget().update(context, glanceId)
    }
}

/** Adds the tally's quick amount to today, at the time of the tap. */
class AddTallyAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[MetricId] ?: return
        val amount = parameters[Amount] ?: return
        context.container.dailyMetrics.addTally(widgetToday(), id, LocalTime.now().format(HourMinute), amount)
        CheckInWidget().update(context, glanceId)
    }
}
