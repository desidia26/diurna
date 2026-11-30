package app.diurna

import android.content.Context
import android.content.Intent
import android.os.Bundle
import app.diurna.checkin.CheckInReminder
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import java.time.LocalDate
import app.diurna.alarm.AlarmActivity
import app.diurna.alarm.AlarmService
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Icon
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.diurna.ui.DayScreen
import app.diurna.ui.DayViewModel
import app.diurna.ui.LibraryViewModel
import app.diurna.ui.RoutineViewModel
import app.diurna.ui.SetupViewModel
import app.diurna.ui.WeekViewModel
import app.diurna.ui.WhatsNewDialog
import app.diurna.ui.WhatsNewViewModel
import app.diurna.ui.MetricsScreen
import app.diurna.ui.MetricsViewModel
import app.diurna.ui.containerViewModel
import app.diurna.ui.RoutineScreen
import app.diurna.ui.SetupScreen
import app.diurna.ui.SetupPages
import app.diurna.ui.WeekScreen
import app.diurna.ui.theme.DiurnaTheme

private enum class Tab(val label: String, @DrawableRes val icon: Int) {
    Day("Day", R.drawable.ic_day),
    Week("Week", R.drawable.ic_week),
    Metrics("Metrics", R.drawable.ic_metrics),
    Routine("Routine", R.drawable.ic_routine),
    Setup("Setup", R.drawable.ic_setup),
}

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_TALLY = "checkin_tally"
        const val EXTRA_SETUP_PAGE = "setup_page"

        /** Day at [date]'s Check-in card, with [tallyId]'s adds open. Not ACTION_MAIN, so it doesn't count as a launcher open. */
        fun showCheckInIntent(context: Context, date: LocalDate, tallyId: Long? = null): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(CheckInReminder.EXTRA_DATE, date.toString())
                .apply { if (tallyId != null) putExtra(EXTRA_TALLY, tallyId) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Setup at [page], one of [SetupPages]. */
        fun showSetupIntent(context: Context, page: String): Intent {
            require(page in SetupPages) { "Not a Setup page: $page" }
            return Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_SETUP_PAGE, page)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openIfAsked(intent)
    }

    /** A request to show Check-in; [n] makes a repeat of the same request a new one. */
    private data class CheckInRequest(val n: Int, val tallyId: Long?)
    private data class SetupRequest(val n: Int, val page: String)

    // Held here and applied in setContent, where the ViewModels live.
    private var checkInRequest by mutableStateOf<CheckInRequest?>(null)
    private var setupRequest by mutableStateOf<SetupRequest?>(null)

    /**
     * The check-in notification and widget open the day they were about at its Check-in card, even
     * after midnight; the widget's empty state opens a Setup page. Extras are checked, since any app can send them.
     */
    private fun openIfAsked(intent: Intent?) {
        intent ?: return
        // Reopened from Recents, the launch intent comes back with yesterday's date and Setup page.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        intent.getStringExtra(EXTRA_SETUP_PAGE)?.takeIf { it in SetupPages }?.let {
            setupRequest = SetupRequest((setupRequest?.n ?: 0) + 1, it)
            return
        }
        val date = intent.getStringExtra(CheckInReminder.EXTRA_DATE) ?: return
        val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return
        val tallyId = if (intent.hasExtra(EXTRA_TALLY)) intent.getLongExtra(EXTRA_TALLY, 0) else null
        // The date first, so Day scrolls the asked-for day's list.
        container.selectedDate.goTo(day)
        checkInRequest = CheckInRequest((checkInRequest?.n ?: 0) + 1, tallyId)
    }

    /** If the alarm is ringing (say its notification was swiped away), opening the app leads back to it. Sleep reads here too. */
    override fun onResume() {
        super.onResume()
        app.diurna.sleep.SleepSync.onAppOpen(container)
        if (AlarmService.ringing.value != null) {
            startActivity(Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so keep system bar icons light regardless of the phone's setting.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val c = container
        if (savedInstanceState == null) openIfAsked(intent)
        // Only an open from the launcher shows what's new, not the check-in notification or a script.
        val launcherOpen = savedInstanceState == null && intent?.action == Intent.ACTION_MAIN
        val freshInstall = packageManager.getPackageInfo(packageName, 0).let { it.firstInstallTime == it.lastUpdateTime }
        setContent {
            DiurnaTheme {
                val dayVm = containerViewModel(c) { DayViewModel(it) }
                val weekVm = containerViewModel(c) { WeekViewModel(it) }
                val metricsVm = containerViewModel(c) { MetricsViewModel(it) }
                val routineVm = containerViewModel(c) { RoutineViewModel(it) }
                val setupVm = containerViewModel(c) { SetupViewModel(it) }
                val libraryVm = containerViewModel(c) { LibraryViewModel(it) }
                val whatsNewVm = containerViewModel(c) { WhatsNewViewModel(it, freshInstall) }
                var showWhatsNew by rememberSaveable { mutableStateOf(launcherOpen) }
                if (showWhatsNew) WhatsNewDialog(whatsNewVm) { showWhatsNew = false }
                var tab by rememberSaveable { mutableStateOf(Tab.Day) }
                LaunchedEffect(tab) { c.actions.dispatch(app.diurna.debug.Action.Event(app.diurna.debug.Screen.valueOf(tab.name.uppercase()), "navigation.tab")) }
                LaunchedEffect(checkInRequest) { checkInRequest?.let { dayVm.showCheckIn(it.tallyId); tab = Tab.Day } }
                LaunchedEffect(setupRequest) { if (setupRequest != null) tab = Tab.Setup }
                // An exercise opened from Day's menu goes back to Day, not to the Metrics list.
                var backToDay by rememberSaveable { mutableStateOf(false) }
                val tracked by metricsVm.tracked.collectAsStateWithLifecycle()
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            Tab.entries.forEach { t ->
                                NavigationBarItem(
                                    selected = tab == t,
                                    // A tab picked by hand shows Setup's index, not the page last asked for.
                                    onClick = { tab = t; backToDay = false; setupRequest = null },
                                    icon = { Icon(painterResource(t.icon), contentDescription = null) },
                                    label = { Text(t.label) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    // Screens end at the top of the tab bar, or of the keyboard when it's taller.
                    // The padding is applied here rather than inside each list: as list content
                    // padding, the tab bar's space stayed reserved even with the keyboard covering
                    // it, so lists stopped scrolling one bar-height short of the keyboard.
                    val debugScreen by c.debug.currentScreen.collectAsStateWithLifecycle()
                    app.diurna.debug.DebugHost(c, if (tab == Tab.Setup && debugScreen == app.diurna.debug.Screen.LIBRARY) debugScreen else app.diurna.debug.Screen.valueOf(tab.name.uppercase())) {
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                        val inner = PaddingValues()
                        when (tab) {
                            Tab.Day -> DayScreen(dayVm, inner, tracked) { id, cardio ->
                                if (cardio) metricsVm.openCardio(id) else metricsVm.openExercise(id)
                                backToDay = true
                                tab = Tab.Metrics
                            }
                            Tab.Week -> WeekScreen(weekVm, inner) { weekVm.goTo(it); tab = Tab.Day }
                            Tab.Metrics -> MetricsScreen(metricsVm, inner) {
                                metricsVm.closeExercise()
                                if (backToDay) { backToDay = false; tab = Tab.Day }
                            }
                            Tab.Routine -> RoutineScreen(routineVm, inner)
                            // Keyed on the request so asking again for the page shown before still opens it.
                            Tab.Setup -> key(setupRequest?.n) { SetupScreen(setupVm, libraryVm, inner, setupRequest?.page) }
                        }
                    }
                    }
                }
            }
        }
    }
}
