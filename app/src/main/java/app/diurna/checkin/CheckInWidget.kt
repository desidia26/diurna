package app.diurna.checkin

import android.appwidget.AppWidgetManager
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
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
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
import java.time.format.DateTimeFormatter

/** The clock for the widget's taps; tests swap it so a write's day can be checked. */
internal var widgetNow: () -> LocalDateTime = LocalDateTime::now

internal fun widgetToday(): LocalDate = widgetNow().toLocalDate()

private val HourMinute = DateTimeFormatter.ofPattern("HH:mm")

private val MetricId = ActionParameters.Key<Long>("metricId")
private val Answer = ActionParameters.Key<Boolean>("answer")
private val Amount = ActionParameters.Key<Double>("amount")

// Fixed heights, so the rows that fit can be counted from the widget's size.
private val Pad = 12.dp
private val HeaderHeight = 24.dp
private val RowHeight = 48.dp

// The app's theme colors (ui/theme/Theme.kt): Glance can't read MaterialTheme.
private val Ground = ColorProvider(Color(0xFF17171C))
private val Chip = ColorProvider(Color(0xFF26262D))
private val Purple = ColorProvider(Color(0xFFA78BFA))
private val OnPurple = ColorProvider(Color(0xFF1A1033))
private val White = ColorProvider(Color(0xFFECECF1))
private val Muted = ColorProvider(Color(0xFF9A9AA6))

/**
 * Home-screen Check-in: today's yes/no and tally metrics, one tap each.
 *
 * A plain Column, not a LazyColumn: Glance's lazy lists click through one mutable fill-in
 * PendingIntent template that a widget host could redirect, while plain clickables each get their
 * own immutable one. So it shows the rows that fit and links to the app for the rest.
 */
class CheckInWidget : GlanceAppWidget() {
    // Composed for the size the launcher gives it, so LocalSize is the widget's real size.
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val metrics = context.container.dailyMetrics
        provideContent { Live(metrics::observeWidgetRows) }
    }

    /** Only the header until the first rows arrive, so the empty-state hint never flashes. */
    @Composable
    private fun Live(rowsFor: (LocalDate) -> Flow<List<CheckInWidgetRows.Row>>) {
        val (today, rows) = liveRows(rowsFor, days())
        Content(rows, today)
    }

    @Composable
    internal fun Content(rows: List<CheckInWidgetRows.Row>?, today: LocalDate = widgetToday()) {
        val context = LocalContext.current
        Column(
            GlanceModifier.fillMaxSize().appWidgetBackground().background(Ground).cornerRadius(16.dp).padding(Pad),
        ) {
            Text(
                "Check-in · Today",
                GlanceModifier.height(HeaderHeight),
                style = TextStyle(color = Muted, fontSize = 13.sp),
                maxLines = 1,
            )
            if (rows == null) return@Column
            if (rows.isEmpty()) {
                Text(
                    CheckInWidgetRows.EMPTY,
                    GlanceModifier.fillMaxWidth().clickable(actionStartActivity(MainActivity.showSetupIntent(context, "checkin"))),
                    style = TextStyle(color = White, fontSize = 14.sp),
                )
            } else {
                val lines = ((LocalSize.current.height - Pad * 2 - HeaderHeight) / RowHeight).toInt()
                val (shown, hidden) = CheckInWidgetRows.fit(rows, lines)
                shown.forEach { row ->
                    when (row) {
                        is CheckInWidgetRows.YesNo -> YesNoRow(context, today, row)
                        is CheckInWidgetRows.Tally -> TallyRow(context, today, row)
                    }
                }
                if (hidden > 0) {
                    Row(
                        GlanceModifier.fillMaxWidth().height(RowHeight).clickable(openCheckIn(context, today, null)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(CheckInWidgetRows.more(hidden), style = TextStyle(color = Purple, fontSize = 14.sp), maxLines = 1)
                    }
                }
            }
        }
    }

    @Composable
    private fun YesNoRow(context: Context, today: LocalDate, row: CheckInWidgetRows.YesNo) {
        Row(GlanceModifier.fillMaxWidth().height(RowHeight), verticalAlignment = Alignment.CenterVertically) {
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
        Row(GlanceModifier.fillMaxWidth().height(RowHeight), verticalAlignment = Alignment.CenterVertically) {
            Row(GlanceModifier.defaultWeight().clickable(openCheckIn(context, today, row.metricId)), verticalAlignment = Alignment.CenterVertically) {
                Text(row.name, style = TextStyle(color = White, fontSize = 15.sp, fontWeight = FontWeight.Medium), maxLines = 1)
                Spacer(GlanceModifier.width(8.dp))
                Text(row.total, style = TextStyle(color = Muted, fontSize = 14.sp), maxLines = 1)
            }
            Button(
                row.addLabel,
                actionRunCallback<AddTallyAction>(actionParametersOf(MetricId to row.metricId, Amount to row.amount)),
                GlanceModifier.semantics { contentDescription = "Add ${row.addLabel.removePrefix("+")} to ${row.name}" },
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

/**
 * Only re-renders (the launcher's APPWIDGET_UPDATE); every write comes through the callbacks below.
 * Never use lambda `clickable {}` actions in this widget: Glance runs them from ACTION_TRIGGER_LAMBDA
 * on this receiver, which is exported, so any app could fire them.
 */
class CheckInWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CheckInWidget()

    // Re-armed here too: any app can send this exported receiver a spoofed APPWIDGET_DISABLED.
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        CheckInWidgetRefresh.scheduleMidnight(context)
    }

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
        val now = widgetNow()
        context.container.dailyMetrics.addTally(now.toLocalDate(), id, now.format(HourMinute), amount)
        CheckInWidget().update(context, glanceId)
    }
}
