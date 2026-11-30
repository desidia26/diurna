# Check-in widget — design

Status: draft for approval · 2026-11-29 · Branch `checkin-widget`, off `tally-metric` (needs Tally's schema v25 and repository)

## Why

Checking in means opening the app, landing at the top of Day, and scrolling past Morning, Workout and Food to the Check-in card. For things answered or counted through the day, that's too many steps for one tap's worth of data. The maintainer wants to **quick-tap** check-in metrics without opening the app.

## What it is

A home-screen widget, **Check-in**, listing today's yes/no and tally metrics with one-tap buttons:

```
┌ Check-in · Today ─────────────┐
│ Took meds        [Yes] [No]   │
│ Water  5 / 8 gl       [ +1 ]  │
│ Coffee  2             [ +1 ]  │
└───────────────────────────────┘
```

Plus a small fix to the 9pm reminder: tapping it lands on the Check-in card, not the top of Day.

### Goals

- Answer a yes/no or add to a tally in one tap from the home screen.
- See today's state at a glance (which yes/no are answered, each tally's total and goal), so a tap is never a guess.
- Stay in step with the app: a change in either place shows in the other.

### Non-goals

- Log metrics (timed entries with "Log now"). Same one-tap shape as Tally; a follow-up issue if wanted.
- Scale, number and text metrics (need a choice from many steps or a keyboard).
- Past days. The widget is always today.
- Editing or removing tally adds from the widget. Mistakes are fixed in the app.
- Per-widget configuration (choosing which metrics show).

### Anti-goals

- A tap that writes to the wrong day (e.g. a stale widget still showing yesterday after midnight).
- Any change to how Day, Setup or the reminder behave for someone who never adds the widget (apart from the reminder fix, which helps everyone).
- A way for other apps to write check-in data.

## Approaches considered

- **A. Home-screen widget (chosen).** Shows state and takes one-tap writes. Costs a new library (Jetpack Glance), sync work, and an exported receiver.
- **B. Launcher shortcuts** (long-press the icon). Cheapest, but shows no state, Android shows only about 4, and yes/no needs two each.
- **C. Notification buttons.** At most 3 buttons, and an all-day notification is clutter. Fine for answering the reminder, poor for tapping through the day.

The maintainer picked A: seeing the current state is what makes a quick tap safe.

## Decided with the maintainer

- **Home-screen widget**, built with Jetpack Glance.
- **Yes/no and tally only** for now; log metrics stay out.
- **Shows** every active (non-archived) yes/no and tally metric, in Setup's order. Adding the widget is the opt-in, so there's nothing to configure. It shows as many as fit the widget's size, then "N more · open app", which opens the Check-in card.
- **Yes/no row:** name, then `[Yes] [No]`. The chosen one is filled purple. Tapping it again clears it, the same as on Day.
- **Tally row:** name, the day's total (`5`, or `5 / 8 gl` with a goal and unit), then one button labelled with the quick-add amount (`+1` when none is set, `+250` otherwise) that adds it at the current time.
- **Tapping a row's name or total** opens the app on today's Check-in card, unfolded. For a tally row, that tally's list of adds opens too (`DayViewModel`'s open-tallies state), ready to fix or remove one. *(Builder's call.)*
- **Empty state** (no active yes/no or tally metric): "Add a yes/no or tally metric in Setup → Check-in". Tapping it opens Setup → Check-in & steps.
- **Reminder fix in the same PR:** the 9pm notification lands on Day scrolled to Check-in, unfolded.
- Dark only: grey, black, purple, white, matching the app.

## Behaviour

- **Which day:** every write goes to `LocalDate.now()` at the moment of the tap, never to a date baked into the widget. A widget left showing yesterday can only write to today. It then refreshes, so the anti-goal holds even if a midnight refresh is missed.
- **Midnight:** the widget re-renders just after 00:00 so yesterday's answers and totals don't linger. The midnight alarm is set only while at least one widget is placed (`onEnabled`/`onDisabled`). It's rescheduled on boot, time and time-zone changes, and app updates, by the existing `BootReceiver`.
- **In step with the app:** any change to today's check-in values, tally adds or metric definitions (added, renamed, archived, reordered, quick add or goal changed) re-renders the widget. That includes changes made in the app and taps on the widget itself.
- **Writes** go through `DailyMetricRepository`, the same as Day: `addTally` for tally, and for yes/no a new `toggleAnswer(date, metricId, answer)` that reads the stored value and sets or clears it in one transaction. Reading the stored value at the tap, not the value the widget last drew, means a stale widget or a near-simultaneous tap in the app can't flip the answer the wrong way. Day's `Mutex` lives in `DayViewModel` and doesn't cover the widget, so the repository transaction is what keeps the toggle safe. *(Builder's call.)*
- **Archived or deleted metrics:** the repository doesn't refuse writes to archived metrics. A tap on a stale widget row for an archived or deleted metric writes nothing and just refreshes the widget. *(Builder's call.)*
- **The 9pm reminder** is already withdrawn by `dailyMetrics.onValueChanged` (in `DiurnaApp.kt`) when a write completes the day, so widget writes get this for free.
- **Frozen days:** the widget writes only to today, so `DayFinalizer`'s frozen history is never touched.

## Security

- Every widget button is an immutable `PendingIntent` (Glance `actionRunCallback`) into a **non-exported** callback receiver, so other apps can't send write commands.
- **No lazy list.** Inside a Glance `LazyColumn`, clicks go through one `FLAG_MUTABLE` fill-in `PendingIntent` template (to Glance's trampoline activity, with `FILL_IN_COMPONENT`), which a widget host could redirect to unexported components. The widget is a plain `Column`, where each clickable gets its own `FLAG_IMMUTABLE` `PendingIntent`, and Glance's exported `GlanceRemoteViewsService` is removed from the manifest (`tools:node="remove"`).
- **No lambda actions** (`clickable {}`): Glance fires them from `ACTION_TRIGGER_LAMBDA` on the exported provider receiver, which any app can send.
- The widget provider receiver must be **exported** (the launcher sends it `APPWIDGET_UPDATE`). It only re-renders and never writes, so a spoofed broadcast can at most cause a refresh. Update `security/apk-baseline.txt` (`scripts/check-apk <apk> --write-baseline`) and give the reason in the PR description.
- The widget shows metric names and answers on the home screen, including the lock screen on devices with lock-screen widgets. That's the user's choice by placing it; note it in the What's new entry.
- New dependency: `androidx.glance:glance-appwidget` (and `glance-appwidget-testing` for tests). Check OSV, and run `scripts/smoke` on a minified build, since Glance brings its own keep rules.

## Code touch points

- `gradle/libs.versions.toml`, `app/build.gradle.kts`: Glance.
- `domain/CheckInWidget.kt` (new, pure): turns defs + today's values + tally adds into widget rows (kind, label, total text, selected answer, quick-add label), in Setup order and filtered to active yes/no and tally. Unit tests in `CheckInWidgetTest`.
- `checkin/CheckInWidget.kt` (new): `GlanceAppWidget`, receiver, action callbacks for Yes/No/+N, the midnight alarm.
- `data/DailyMetricRepository.kt`: `toggleAnswer` (transactional, skips archived metrics; `addTally` also gets the archived check), plus an observable "today's widget inputs" flow if the existing ones don't compose cleanly. All writes stay here.
- No schema change: no database version bump and no migration.
- `DiurnaApp.kt` / `AppContainer`: one collector in `appScope` that watches today's inputs and calls `updateAll` when they change. Writes only happen while the process is alive, so this catches app and widget changes alike.
- `res/xml/checkin_widget_info.xml`, a layout preview and description string, `AndroidManifest.xml` receiver entries.
- `MainActivity.kt`, `ui/DayScreen.kt`, `DayViewModel`: a "show check-in" request (from the widget or the reminder) scrolls Day's list to the Check-in card and unfolds it. Reuse `CheckInReminder.EXTRA_DATE`, or add a sibling extra, plus `showDayRequests`.
- `alarm/BootReceiver`: reschedule the widget's midnight alarm when widgets exist.
- `security/apk-baseline.txt`.
- README "How it works" check-in row; changelog entry `app/src/main/assets/changelog/yyyy-MM-dd-checkin-widget.md`.

## Tests (written first)

- Domain (`CheckInWidgetTest`): filters to active yes/no and tally; Setup order; archived hidden; yes/no selected state from 1.0 / 0.0 / null; tally total and `total / goal unit` text; quick-add label (`+1` when null, decimals via `DailyMetrics.number`); empty state when none qualify.
- Repository/action: `toggleAnswer` with Yes on an unanswered metric sets 1.0, Yes again clears, No after Yes sets 0.0; archived metrics are left untouched; `+N` adds `quickAdd ?: 1` at now; a tap writes to the tap's date, not a stale one (inject the clock).
- Glance (`glance-appwidget-testing` unit tests): rows render with the right labels and selected state; the empty state renders.
- Device: tapping the reminder or widget row intent opens Day scrolled to an unfolded Check-in card; a write in the app triggers a widget update.

## Left to the builder

- Glance version, as long as it fits the Compose BOM and minSdk 29; widget sizes, padding and resize steps.
- How the "open check-in" intent is shaped (reuse `EXTRA_DATE` or a new extra), as long as it doesn't count as a launcher open for What's new.
- How to compose the today flow (combine existing flows vs. a DAO query), and debouncing updates.
- The midnight alarm's mechanism (exact alarm like `CheckInReminder`, or `AlarmManager.setWindow`), as long as it's within a minute or so of midnight.
- Header text (`Check-in · Today` or the date).
