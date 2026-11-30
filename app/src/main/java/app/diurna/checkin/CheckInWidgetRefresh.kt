package app.diurna.checkin

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.room.InvalidationTracker
import app.diurna.AppContainer
import app.diurna.container
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Re-renders the Check-in widget when no Glance session is open to notice by itself: after any
 * check-in write (app or widget) or metric edit in Setup, and at midnight, when today's rows reset.
 */
object CheckInWidgetRefresh {
    val TABLES = arrayOf("daily_metric", "daily_metric_value", "metric_log_entry")

    fun nextMidnight(now: LocalDateTime): LocalDateTime = now.toLocalDate().plusDays(1).atStartOfDay()

    @OptIn(FlowPreview::class)
    fun start(container: AppContainer) {
        val changes = Channel<Unit>(Channel.CONFLATED)
        container.db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(TABLES) {
            override fun onInvalidated(tables: Set<String>) {
                changes.trySend(Unit)
            }
        })
        val context = container.appContext
        container.appScope.launch {
            // A tally tap or a Setup edit can touch several tables at once; draw once for them.
            changes.receiveAsFlow().debounce(300).collect {
                try {
                    if (hasWidgets(context)) CheckInWidget().updateAll(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Diurna", "Check-in widget refresh failed", e)
                }
            }
        }
    }

    suspend fun hasWidgets(context: Context): Boolean =
        GlanceAppWidgetManager(context).getGlanceIds(CheckInWidget::class.java).isNotEmpty()

    /** Not a wakeup alarm: a sleeping phone shows no home screen, and it fires as soon as one wakes. */
    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is granted at install
    fun scheduleMidnight(context: Context) {
        val at = nextMidnight(LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val alarms = context.getSystemService(AlarmManager::class.java)
        try {
            alarms.setExact(AlarmManager.RTC, at, midnightIntent(context))
        } catch (e: SecurityException) {
            alarms.set(AlarmManager.RTC, at, midnightIntent(context))
        }
    }

    fun cancelMidnight(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(midnightIntent(context))
    }

    private fun midnightIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, CheckInWidgetMidnightReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class CheckInWidgetMidnightReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        context.container.appScope.launch {
            try {
                // A spoofed APPWIDGET_UPDATE can arm this with no widget placed; the chain ends here.
                // If the check itself fails, keep going: a missed redraw is worse than a spare alarm.
                if (!runCatching { CheckInWidgetRefresh.hasWidgets(context) }.getOrDefault(true)) return@launch
                // Re-armed first so a failed draw doesn't end the nightly refresh.
                CheckInWidgetRefresh.scheduleMidnight(context)
                try {
                    CheckInWidget().updateAll(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Diurna", "Check-in widget midnight refresh failed", e)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
