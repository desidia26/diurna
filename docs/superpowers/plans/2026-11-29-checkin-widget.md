# Check-in widget Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A home-screen widget that answers today's yes/no metrics and adds to today's tallies in one tap, plus the 9pm reminder (and the widget) opening Day scrolled to an unfolded Check-in card.

**Architecture:** A pure `CheckInWidgetRows` in `domain/` turns definitions, today's values and tally adds into rows. `DailyMetricRepository` gains a transactional `toggleAnswer` and a `observeWidgetRows(date)` flow. A Glance widget in `checkin/` renders those rows, and its buttons write through the repository via `ActionCallback`s. Refreshes come from a Room `InvalidationTracker` observer on the three check-in tables, plus a midnight alarm while any widget is placed. A shared "show check-in" intent extra makes `MainActivity` switch to Day, scroll to Check-in, unfold it and optionally open one tally.

**Tech Stack:** Kotlin, Jetpack Glance (`glance-appwidget`, `glance-appwidget-testing`), Room, Compose, JUnit4, AndroidX test.

**Spec:** [docs/superpowers/specs/2026-11-29-checkin-widget-design.md](../specs/2026-11-29-checkin-widget-design.md)

## Global Constraints

- Branch `checkin-widget`, stacked on `tally-metric`. No schema change: don't touch `AppDatabase` version or `app/schemas/`.
- Widget shows only active (non-archived) `Kind.YES_NO` and `Kind.TALLY` metrics, in `definitions` order (Setup's). Log, scale, number and text never appear.
- Yes = `1.0`, No = `0.0`. Tapping the stored answer again clears it (`null`).
- Tally button label is `"+" + DailyMetrics.number(DailyMetrics.quickAmount(def))`. It adds that amount at `LocalTime.now().format(HourMinute)`.
- Tally total text is `DailyMetrics.amount(def, total)`, or with a goal `number(total) + " / " + amount(def, goal)` (e.g. `5 / 8 gl`).
- Every write uses the date at the moment of the tap (`LocalDate.now()` from an injectable clock), never a date stored in the widget.
- Empty-state copy, exactly: `Add a yes/no or tally metric in Setup → Check-in`.
- Widget buttons are immutable `PendingIntent`s into Glance's non-exported callback receiver. The provider receiver is exported only for `APPWIDGET_UPDATE` and never writes.
- Dark only: grey, black, purple (selected), white.
- The open-check-in intent must not count as a launcher open (What's new shows only on `ACTION_MAIN`).
- Ship with: `security/apk-baseline.txt` regenerated (`scripts/check-apk <apk> --write-baseline`), README "How it works" check-in row updated, `app/src/main/assets/changelog/2026-11-29-checkin-widget.md`, and a `scripts/smoke` pass on a minified build.

## Review Focus

- **A widget still showing yesterday after midnight:** a tap writes to today and the widget re-renders. Pinned in Task 2 (`toggleAnswerUsesTheDateItIsGiven`) and Task 4 (callbacks read the clock at the tap).
- **A metric archived or deleted while the widget still shows it:** a tap writes nothing. Pinned in Task 2 (`archivedMetricsIgnoreWidgetWrites`).
- **A metric's kind no longer matching the row**, e.g. a deleted id reused or the row data out of date: `toggleAnswer` on a non-yes/no writes nothing. Pinned in Task 2.
- **Rename, reorder, a quick-add or goal change in Setup:** the widget picks it up. Pinned in Task 5 (the observer watches `daily_metric` too).
- **The reminder opened after midnight:** it still opens the day it was about, not today. Already true via `EXTRA_DATE`; Task 3 must keep `openCheckInIfAsked`'s `goTo(day)` before `showCheckIn`, checked in its step 5.

---

### Task 1: Widget rows (pure)

**Files:**
- Create: `app/src/main/java/app/diurna/domain/CheckInWidgetRows.kt`
- Test: `app/src/test/java/app/diurna/domain/CheckInWidgetRowsTest.kt`

**Interfaces — Produces:**
```kotlin
object CheckInWidgetRows {
    sealed interface Row { val metricId: Long; val name: String }
    data class YesNo(override val metricId: Long, override val name: String, val answer: Boolean?) : Row
    data class Tally(override val metricId: Long, override val name: String, val total: String, val addLabel: String, val amount: Double) : Row
    fun rows(defs: List<DailyMetrics.Def>, values: Map<Long, DailyMetrics.Value>, tallies: Map<Long, List<DailyMetrics.TallyEntry>>): List<Row>
    const val EMPTY = "Add a yes/no or tally metric in Setup → Check-in"
}
```
`Tally.amount` is the quick-add amount the button adds.

- [ ] **Step 1: Write failing tests** in `CheckInWidgetRowsTest`:
  - `onlyActiveYesNoAndTallyInDefinitionOrder`: defs [Mood scale, Meds yes/no, Headache log, Water tally, Old yes/no archived, Notes text] → ids [Meds, Water].
  - `yesNoAnswerFromStoredValue`: value 1.0 → `true`, 0.0 → `false`, missing → `null`.
  - `tallyTotalWithoutGoal`: unit `null`, adds 1+1 → total `"2"`; unit `"ml"`, adds 250+250 → `"500 ml"`; no adds → `"0"`.
  - `tallyTotalWithGoal`: unit `"gl"`, goal 8, adds summing 5 → `"5 / 8 gl"`.
  - `addLabelAndAmount`: quickAdd null → `"+1"`, amount 1.0; quickAdd 250 → `"+250"`; quickAdd 0.5 → `"+0.5"`.
  - `noQualifyingMetricsGivesNoRows`: only scale and text → empty list.
- [ ] **Step 2: Run them and see them fail.** `./gradlew testDebugUnitTest --tests 'app.diurna.domain.CheckInWidgetRowsTest'` fails with an unresolved reference.
- [ ] **Step 3: Implement** using `DailyMetrics.total`, `amount`, `number` and `quickAmount`.
- [ ] **Step 4: Run and see them pass.** Same command passes.
- [ ] **Step 5: Commit.** `Check-in widget: rows`

### Task 2: Repository writes and flow

**Files:**
- Modify: `app/src/main/java/app/diurna/data/DailyMetricRepository.kt`
- Test: `app/src/androidTest/java/app/diurna/data/DailyMetricRepositoryTest.kt`

**Interfaces — Consumes:** Task 1's `CheckInWidgetRows.rows`. **Produces:**
- `suspend fun toggleAnswer(date: LocalDate, metricId: Long, answer: Boolean)`: in one `db.withTransaction`, it reads the stored value. If it equals the answer's value it clears it, otherwise it sets it. It does nothing unless the metric exists, isn't archived and is `YES_NO`. It calls `onValueChanged(date)` after a write, like `setValue`.
- `addTally` also returns `null` (no write) for an archived metric.
- `fun observeWidgetRows(date: LocalDate): Flow<List<CheckInWidgetRows.Row>>` combines `definitions`, `observeValues(date)` and `observeTallies(date)`.

- [ ] **Step 1: Write failing device tests:**
  - `toggleAnswerSetsClearsAndSwitches`: Yes → `1.0`; Yes again → no value; No → `0.0`; Yes → `1.0`.
  - `toggleAnswerUsesTheDateItIsGiven`: a toggle on `tue` leaves `mon` empty.
  - `toggleAnswerIgnoresOtherKinds`: on the seeded Mood (scale) nothing is stored.
  - `archivedMetricsIgnoreWidgetWrites`: archive a yes/no and a tally; `toggleAnswer` stores nothing and `addTally` returns `null` with no adds.
  - `widgetRowsFollowValuesAndAdds`: `observeWidgetRows(mon).first()` reflects a toggle and an add.
- [ ] **Step 2: Run and see them fail.** `scripts/test` (emulator) fails on these.
- [ ] **Step 3: Implement** `toggleAnswer`, the archived check in `addTally`, and `observeWidgetRows`.
- [ ] **Step 4: Run and see them pass.** `scripts/test` passes.
- [ ] **Step 5: Commit.** `Check-in widget: repository toggle and rows flow`

### Task 3: Open Day at Check-in (reminder and widget)

**Files:**
- Modify: `app/src/main/java/app/diurna/MainActivity.kt`, `app/src/main/java/app/diurna/ui/DayViewModel.kt`, `app/src/main/java/app/diurna/ui/DayScreen.kt`, `app/src/main/java/app/diurna/ui/SetupScreen.kt`, `app/src/main/java/app/diurna/checkin/CheckInReminder.kt`
- Create: `app/src/main/java/app/diurna/ui/CheckInFocus.kt`
- Test: `app/src/test/java/app/diurna/ui/CheckInFocusTest.kt`

**Interfaces — Produces:**
- `MainActivity.Companion.showCheckInIntent(context: Context, date: LocalDate, tallyId: Long? = null): Intent`. It carries `CheckInReminder.EXTRA_DATE` plus a new `EXTRA_TALLY` (`Long`, optional), with `FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_SINGLE_TOP` and no `ACTION_MAIN`. `CheckInReminder.show` builds its intent from this.
- `MainActivity.Companion.showSetupIntent(context: Context, page: String): Intent` with a `EXTRA_SETUP_PAGE` extra. `page` must be in `SetupPages`.
- `internal object CheckInFocus { fun reveal(folded: Set<String>, openTallies: Set<Long>, tallyId: Long?): Pair<Set<String>, Set<Long>> }`: removes `"checkin"` from `folded`, and adds `tallyId` when it's not null.
- `DayViewModel.showCheckIn(tallyId: Long?)`: applies `CheckInFocus.reveal` and bumps `val checkInScroll: StateFlow<Int>`.
- `DayScreen` holds a `rememberLazyListState()`. When `checkInScroll` changes and the Check-in item exists, it animates the scroll to that item. Give the item `key = "checkin"` and find its index in `layoutInfo` or count the items before it.
- `SetupScreen(vm, library, contentPadding, requestedPage: String? = null)` sets `page` from `requestedPage` when it changes.

- [ ] **Step 1: Write failing tests** in `CheckInFocusTest`:
  - `unfoldsCheckInAndKeepsOtherFolds`: `{"checkin","food"}` → `{"food"}`.
  - `opensTheTally`: tally 7 → openTallies has 7.
  - `noTallyLeavesOpenTalliesAlone`.
  - In `SetupPagesTest`: `"checkin"` is in `SetupPages`, which guards the empty-state link.
- [ ] **Step 2: Run and see them fail.** `./gradlew testDebugUnitTest --tests 'app.diurna.ui.CheckInFocusTest'` fails.
- [ ] **Step 3: Implement.** `openCheckInIfAsked` keeps going to the date and switching to Day, then calls `dayVm.showCheckIn(tallyId)`. Hold the request in a `mutableStateOf` that `setContent` reads, since `dayVm` lives in composition. The Setup extra switches to the Setup tab with `requestedPage`.
- [ ] **Step 4: Run and see them pass.** Same command passes.
- [ ] **Step 5: Check on the emulator.**
  - Fold Food and Workout, then post the reminder (`adb shell am broadcast -n app.daybook/app.diurna.checkin.CheckInReceiver` with a metric missing). Tapping it shows Day scrolled to an unfolded Check-in card. Back from Setup to Day if needed.
  - Tap a widget tally name: that tally's adds are open.
  - Open the app from the launcher after an update: What's new still shows. Open it from the reminder: What's new doesn't show.
- [ ] **Step 6: Commit.** `Check-in: reminder and widget open Day at the Check-in card`

### Task 4: The Glance widget

**Files:**
- Modify: `gradle/libs.versions.toml` (add `glance`, the latest stable 1.x that builds with AGP 9.5 and Compose BOM 2026.09.00), `app/build.gradle.kts` (`implementation(libs.androidx.glance.appwidget)`, `androidTestImplementation(libs.androidx.glance.appwidget.testing)`)
- Create: `app/src/main/java/app/diurna/checkin/CheckInWidget.kt` (the `GlanceAppWidget`, `CheckInWidgetReceiver : GlanceAppWidgetReceiver`, `ToggleAnswerAction`, `AddTallyAction`)
- Create: `app/src/main/res/xml/checkin_widget_info.xml`, a description string in `res/values/strings.xml`, and the receiver entry in `AndroidManifest.xml` (exported, `APPWIDGET_UPDATE` filter, `android.appwidget.provider` meta-data)
- Test: `app/src/androidTest/java/app/diurna/checkin/CheckInWidgetContentTest.kt`

**Interfaces — Consumes:** Task 1's rows; Task 2's `toggleAnswer`, `addTally` and `observeWidgetRows`; Task 3's `MainActivity.showCheckInIntent(context, date, tallyId)`. **Produces:**
- `class CheckInWidget : GlanceAppWidget` with `@Composable internal fun Content(rows: List<CheckInWidgetRows.Row>)` split out, so it can be tested without a database.
- Action parameter keys `metricId: Long`, `answer: Boolean`, `amount: Double`.
- A clock seam: `internal var widgetToday: () -> LocalDate = LocalDate::now` (top-level in `CheckInWidget.kt`), which both actions use.

Steps:
- [ ] **Step 1: Write failing Glance tests** (`runGlanceAppWidgetUnitTest { provideComposable { Content(rows) } }`):
  - `yesNoRowShowsBothAnswers`: a node with text `Took meds`, plus `Yes` and `No`, with `Yes` marked selected when `answer = true` (assert on a content description or test tag, whichever Glance testing exposes).
  - `tallyRowShowsTotalAndAddLabel`: `Water`, `5 / 8 gl` and `+1` all present.
  - `emptyRowsShowSetupHint`: the text equals `CheckInWidgetRows.EMPTY`.
- [ ] **Step 2: Run and see them fail.** `scripts/test` fails with an unresolved reference.
- [ ] **Step 3: Implement.** `provideGlance` loads `container.dailyMetrics.observeWidgetRows(widgetToday()).first()` and calls `provideContent { Content(rows) }`. The header reads `Check-in · Today`; rows sit in a `LazyColumn`.
  - Yes/No buttons run `ToggleAnswerAction`, which calls `toggleAnswer(widgetToday(), id, answer)`.
  - The `+N` button runs `AddTallyAction`, which calls `addTally(widgetToday(), id, now, amount)`.
  - Both actions finish with `CheckInWidget().update(context, glanceId)`.
  - A row's name or total runs `actionStartActivity(MainActivity.showCheckInIntent(...))`, passing the tally id for tally rows. The empty state opens `MainActivity.showSetupIntent(context, "checkin")` (Task 3).
- [ ] **Step 4: Run and see them pass.** `scripts/test` passes.
- [ ] **Step 5: Check the APK.** `./gradlew assembleRelease`, then `scripts/check-apk <apk>`.
  - Expect exactly one new line, `exported receiver app.diurna.checkin.CheckInWidgetReceiver`. Anything else needs a look before going on: Glance's own callback receiver must not show as exported.
  - Then run `scripts/check-apk <apk> --write-baseline`.
- [ ] **Step 6: Commit.** `Check-in widget: Glance widget and actions`

### Task 5: Keeping the widget fresh

**Files:**
- Create: `app/src/main/java/app/diurna/checkin/CheckInWidgetRefresh.kt`
- Modify: `app/src/main/java/app/diurna/DiurnaApp.kt` (start the observer), `app/src/main/java/app/diurna/alarm/Receivers.kt` (`rescheduleAsync` calls `CheckInWidgetRefresh.scheduleMidnight` when widgets exist), `CheckInWidget.kt` (`onEnabled` schedules, `onDisabled` cancels), `AndroidManifest.xml` (`CheckInWidgetMidnightReceiver`, `exported="false"`)
- Test: `app/src/test/java/app/diurna/checkin/CheckInWidgetRefreshTest.kt`

**Interfaces — Produces:**
```kotlin
object CheckInWidgetRefresh {
    val TABLES = arrayOf("daily_metric", "daily_metric_value", "metric_log_entry")
    fun nextMidnight(now: LocalDateTime): LocalDateTime   // the next 00:00 strictly after now
    fun start(container: AppContainer)                      // InvalidationTracker observer → debounced updateAll
    suspend fun hasWidgets(context: Context): Boolean
    fun scheduleMidnight(context: Context)                  // RTC (non-waking) setExact, falling back to set; like LockWallpaper.scheduleNextTick
    fun cancelMidnight(context: Context)
}
class CheckInWidgetMidnightReceiver : BroadcastReceiver()   // updateAll, then scheduleMidnight
```

- [ ] **Step 1: Write failing tests:** `nextMidnight` gives 23:59 → the next day at 00:00, 00:00 exactly → the next day at 00:00, and 12:00 → the next day at 00:00.
- [ ] **Step 2: Run and see them fail.** `./gradlew testDebugUnitTest --tests 'app.diurna.checkin.CheckInWidgetRefreshTest'` fails.
- [ ] **Step 3: Implement.** The observer sends invalidations into a conflated channel, collected in `appScope` with roughly a 300 ms debounce, then calls `CheckInWidget().updateAll(appContext)`. Skip the update when `hasWidgets` is false. Start it from the same `DiurnaApp` block that sets `dailyMetrics.onValueChanged`.
- [ ] **Step 4: Run and see them pass.** Same command passes.
- [ ] **Step 5: Check on the emulator.** Place the widget, tap Yes in the app, and confirm the widget shows it within a second. Rename the metric in Setup, and confirm the widget shows the new name. Use `scripts/screenshot`.
- [ ] **Step 6: Commit.** `Check-in widget: refresh on change and at midnight`

### Task 6: Ship checklist

**Files:**
- Create: `app/src/main/assets/changelog/2026-11-29-checkin-widget.md`
- Modify: `README.md` ("How it works" check-in row: widget, file names `checkin/CheckInWidget.kt`, `domain/CheckInWidgetRows.kt`)

- [ ] **Step 1: Write the changelog entry.**
  - Title: `Check-in widget`.
  - Body: add it from your home screen's widget list, then answer yes/no metrics and add to tallies in one tap. It always shows today, and tapping a name opens the Check-in card. The reminder now opens straight to Check-in. Anyone who sees your home screen sees the widget's answers.
- [ ] **Step 2: Update the README row.** The check-in row mentions the widget and that the reminder opens on the Check-in card.
- [ ] **Step 3: Run `scripts/smoke` on a minified build.** `./gradlew assembleRelease -PsmokeTest`, then `scripts/smoke <apk>`, exits 0.
- [ ] **Step 4: Check dependencies.** Run osv-scanner (as CI does) on the new Glance dependency; no new advisories.
- [ ] **Step 5: Run everything.** `scripts/test` exits 0.
- [ ] **Step 6: Commit.** `Check-in widget: README and What's new`
