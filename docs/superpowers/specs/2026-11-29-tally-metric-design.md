# Tally check-in metric — design

Status: draft for approval · 2026-11-29 · Mockups: [canvas](https://claude.ai/artifact/SsM8p926Q11GQy5eXriBCd) ("B · Day: compact Tally row" is current; the older B boards still show notes and an editor sheet, which were dropped)

## Why

A Number metric holds one value a day, and typing replaces it. Things that build up through the day (water, coffees, push-ups, pages) need adding to, not overwriting, and for some of them (caffeine, doses) when each add happened matters.

## What it is

A new check-in metric type, **Tally**, beside Scale, Number, Yes / no, Text and Log. A tally is a list of timed adds, each with an amount; the day's value is their sum.

### Goals

- Add to a day's total in one tap from the check-in card.
- See and fix the day's history: change an add's time or amount, or remove it.
- Chart daily totals like other numeric metrics.

### Non-goals

- Turning an existing Number metric into a Tally. Types lock once logged; a new Tally starts empty.
- Notes on adds, or an editor sheet (Log has those; Tally doesn't).
- Goals as limits ("at most 3"). A goal is a target only for now; limits can be a follow-up issue.
- Negative amounts. Undo an add by removing it.

### Anti-goals

- A Tally row that takes up much space when nothing is being tallied.
- Any change to how existing metric types look or behave.

## Decided with the maintainer

- **Separate type**, not an option on Number (each add is kept, with its time).
- **A day with no adds is 0**, not a gap: charts plot 0, and a Tally never holds up the 9pm reminder (it is never "missing").
- **Day screen row, folded by default**, two lines:
  - line 1: `Water  1500 / 2000 ml` (total, then `/ goal` when there is one, then unit);
  - line 2: `4 adds · last 16:05`, or `none yet` (on a past day: `none`);
  - on the right: a button for the first quick-add amount (`+250`; `+1` when none are set) and a `+` button;
  - with a goal, a thin progress bar along the row's bottom edge (full at or past the goal);
  - tapping anywhere on the row outside the two buttons opens or folds the list. No chevron (it overflowed). The open/folded choice is remembered the way Day card folds are.
- **Open list** = the day's history, in time order. Each row: the time as a button (opens a time picker), the amount as an editable field with the unit as suffix, and a bin button that removes the add. No notes, no editor sheet.
- **Every new add starts at the current time**, on past days too; the user changes it in the list if needed. A quick-add button adds its amount immediately. `+` opens the list and appends a new row at the current time with its amount field focused and empty; a row left empty is not saved.
- **Goal stays a target.**

## Setup (metric editor)

Choosing Tally shows:

- hint: "Adds up through the day, like glasses of water or coffees. Each add keeps its time."
- **Unit** (optional), same rules as Number (`UNIT_MAX`).
- **Quick adds**: up to three amounts; all blank means a single `+1`. Only the first gets a button on the Day row in this version (the row has no room for more); the other two are stored for a later use, or — builder's call — drop slots two and three and keep just one quick-add amount. *(My call: keep one slot; it's what the row shows, and adding slots later is a cheap migration.)*
- **Daily goal** (optional), a positive number.

Type locks once the metric has any adds, like other types. Unit, quick add and goal stay editable.

## Data

Schema version 25 (current is 24). One `AutoMigration(24 → 25)` plus a `MigrationTest` case. Check open PRs for a competing v25 before starting.

- `daily_metric`: new nullable columns `quick_add REAL` and `goal REAL`. Used only by Tally (null for other kinds), cleaned like Number values (finite, `> 0`, `≤ NUMBER_LIMIT`).
- `metric_log_entry`: new nullable column `amount REAL`. A Tally's adds are its rows (amount set, note null); Log rows keep amount null.
- Kind key `"tally"` in `DailyMetrics.Kind`; label "Tally".
- Amounts: finite, `> 0`, `≤ NUMBER_LIMIT`, decimals allowed (shown with `DailyMetrics.number`). An edit to 0 or blank leaves the stored amount unchanged (removing is the bin's job).
- Adds stay editable after the day is finalized, like other check-in values.

Why an `amount` column instead of a separate table (changed while planning): rows already belong to one metric, and a metric has one kind, so Log and Tally rows can't mix; reusing the table reuses its day counts (which lock the kind), cascade delete, range queries and indices instead of duplicating them. Log's flows filter to `amount IS NULL` as a guard.

## Where it shows

- **Day → Check-in card**: the row above, for each active Tally metric.
- **Folded check-in summary**: `Water 1500 ml` (`0 ml` with no adds).
- **9pm reminder**: never lists a Tally as missing.
- **Metrics**: a card per Tally metric: daily totals for the last 4 weeks, then the average per day for each Monday-to-Sunday week before that (mirroring Number's daily / 7-day split), with the goal as a horizontal line when set. Days with no adds are 0.
- **Setup → Check-in & steps**: the metric list shows `tally (ml)` like `number (h)`.

## Code touch points

- `domain/DailyMetrics.kt`: `Kind.TALLY`, def fields `quickAdd` / `goal`, cleaning, `problem()` rules, totals, display/summary, `missing()` excludes Tally. Unit tests in `DailyMetricsTest`.
- `data/Entities.kt`, `Daos.kt`, `AppDatabase.kt` (v25 + AutoMigration), new schema `25.json`, `MigrationTest`.
- `data/DailyMetricRepository.kt`: add / update time / update amount / remove; all writes here.
- `data/MetricsRepository.kt`, `ui/MetricsViewModel.kt`, `ui/MetricsScreen.kt`: the Tally card.
- `ui/DayScreen.kt` + `DayViewModel`: `TallyMetricRow`, fold state.
- `ui/SetupCheckIn.kt`: editor fields.
- `checkin/CheckInReminder.kt`: via `missing()`.
- README "How it works" check-in and Metrics rows; changelog entry `app/src/main/assets/changelog/yyyy-MM-dd-tally-metric.md`.

## Tests (written first)

- Domain: cleaning amounts / quick add / goal; totals per day; 0 for empty days; weekly averages; summary text; Tally never missing.
- Migration: 24 → 25 keeps existing metrics, values and log entries; new columns null.
- Device: add via quick add, `+` then type, edit time and amount, remove; total and `last` line update; fold state persists.

## Left to the builder

- Exact spacing, the time picker component (reuse whatever Log's entry sheet uses), animation of fold.
- Whether `+` on an empty new row cancels on fold or on focus loss.
- Chart drawing details within the existing `Charts.kt` style.
