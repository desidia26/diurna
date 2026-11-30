package app.diurna.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import app.diurna.container
import app.diurna.checkin.CheckInReminder
import app.diurna.checkin.CheckInWidget
import app.diurna.checkin.CheckInWidgetRefresh
import app.diurna.domain.AlarmReschedule
import app.diurna.steps.StepSampling
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Fired by AlarmManager: start ringing, then arm the following alarm. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val service = Intent(context, AlarmService::class.java)
            .putExtra(AlarmService.EXTRA_DATE, intent.getStringExtra(AlarmService.EXTRA_DATE))
            .putExtra(AlarmService.EXTRA_TEST, intent.getBooleanExtra(AlarmService.EXTRA_TEST, false))
        ContextCompat.startForegroundService(context, service)
        rescheduleAsync(context)
    }
}

/** Alarms don't survive reboots, and clock changes shift them, so re-arm on both. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Exported for the system broadcasts below; ignore anything else another app might send.
        if (AlarmReschedule.shouldReschedule(intent.action)) {
            val clockChanged = intent.action == AlarmReschedule.ACTION_TIME_CHANGED ||
                intent.action == AlarmReschedule.ACTION_TIMEZONE_CHANGED
            rescheduleAsync(context, alsoWallpaper = true, redrawWidget = clockChanged)
        }
    }
}

private fun BroadcastReceiver.rescheduleAsync(context: Context, alsoWallpaper: Boolean = false, redrawWidget: Boolean = false) {
    val pending = goAsync()
    val c = context.container
    c.appScope.launch {
        try {
            c.finalizer.catchUp()
            c.scheduler.reschedule()
            // The wallpaper's 10pm/midnight ticks are alarms too, and the date may have changed.
            if (alsoWallpaper) {
                // A reboot resets the step sensor; look now so the new baseline is caught early.
                c.stepCounter.sample()
                StepSampling.scheduleBeforeMidnight(context)
                CheckInReminder.schedule(context)
                c.lockWallpaper.refresh()
                // Last and guarded: a widget hiccup mustn't crash boot or skip the re-arming above.
                runCatching {
                    if (CheckInWidgetRefresh.hasWidgets(context)) {
                        CheckInWidgetRefresh.scheduleMidnight(context)
                        // A manual date change moves today, so the widget's rows are another day's now.
                        if (redrawWidget) CheckInWidget().updateAll(context)
                    }
                }.onFailure {
                    if (it is CancellationException) throw it
                    Log.w("Diurna", "Check-in widget reschedule failed", it)
                }
            }
        } finally {
            pending.finish()
        }
    }
}
