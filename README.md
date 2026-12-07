# Diurna

> An Android app for getting up on time, getting outside and keeping an honest record of each day. Open source under [MIT](LICENSE); bugs and plans are [GitHub issues](https://github.com/desidia26/diurna/issues).

*Diurna* is Latin for "daily things": Rome's *Acta Diurna* were public notices of each day's events. The app was called Daybook at first. The code package is now `app.diurna`, but the app id stays `app.daybook` (changing it would make Android treat it as a different app, with none of the old one's data), as do the database and backup file names.

## Mission

**Get up at the same time every morning, get outside, and keep an honest record of each day.**

Diurna treats a *day* as the basic unit: each day has a morning, the food eaten, maybe a workout, a step count and an evening check-in. The alarm stops only when you scan a QR code on the porch, so being up and being outside become one action that can't be faked from bed. Everything else is a fast log that builds into a history worth looking back on.

### Principles

- **The day is the record.** Days roll over at midnight. The weekly routine is a template laid over each day; once you start logging a day, it owns its data, and editing the routine never rewrites the past.
- **Hard to cheat, easy to plan.** You can change or turn off an alarm until 10pm the night before; after that it's locked. There's no snooze and no emergency exit. Turning the alarm off ahead of time is fine, and those days don't count against you.
- **Honest data.** Manual mornings are marked as manual. Backfilled food is tagged. A day with the alarm off is excluded from scoring instead of counting as missed.
- **Low-friction logging.** Food is free text, a saved meal, a barcode scan or a photo of the packages that went into it. Sets are pre-filled from last time, and the keyboard's Next key walks through them.
- **Local and private.** No account and no server of its own; everything lives on the phone. Its network calls are few and each one is yours: food you log and package photos you take go to the AI provider you pick (Claude or Grok) with *your own* API key; barcode numbers and product names go to [Open Food Facts](https://world.openfoodfacts.org) and, if you add a key, [USDA FoodData Central](https://fdc.nal.usda.gov); a recipe link you paste is fetched from its site.

## Screenshots

Demo data on an emulator (`scripts/demo-data` fills one); none of it is real.

<table>
  <tr>
    <td align="center"><img src="assets/screenshots/day.png" width="250" alt="Day screen: the morning alarm, scanned on time, weight and porch scan"><br><sub><b>Morning:</b> on time, locked alarm, porch scan</sub></td>
    <td align="center"><img src="assets/screenshots/workout.png" width="250" alt="Workout: sets with last time's numbers and grey hints"><br><sub><b>Workout:</b> last time's sets as hints</sub></td>
    <td align="center"><img src="assets/screenshots/food.png" width="250" alt="Food: calories and macros against daily targets"><br><sub><b>Food:</b> intake against targets</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="assets/screenshots/estimates.png" width="250" alt="Food entries: AI estimates with their assumptions, and saved meals"><br><sub><b>Estimates:</b> AI ranges with assumptions, exact saved meals</sub></td>
    <td align="center"><img src="assets/screenshots/week.png" width="250" alt="Week view: mornings, workouts, steps and calories per day"><br><sub><b>Week:</b> mornings, workouts, steps, calories</sub></td>
    <td align="center"><img src="assets/screenshots/routine.png" width="250" alt="Routine: alarm time and workout for each weekday"><br><sub><b>Routine:</b> the weekly template</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="assets/screenshots/metrics.png" width="250" alt="Metrics: body weight with a 7-day average, mood and energy over 12 weeks"><br><sub><b>Metrics:</b> weight trend, mood and energy</sub></td>
    <td align="center"><img src="assets/screenshots/training.png" width="250" alt="Metrics: weekly training volume bars and the most-logged lifts by estimated 1RM"><br><sub><b>Training:</b> weekly volume, lifts by e1RM</sub></td>
    <td align="center"><img src="assets/screenshots/lift.png" width="250" alt="One lift: estimated 1RM per session and records"><br><sub><b>Lift:</b> e1RM per session, records</sub></td>
  </tr>
</table>

## How it works

| Area | Where |
|---|---|
| Alarm rules (lock time, which alarm applies, next alarm, scoring) | `domain/AlarmRules.kt`, plain Kotlin with unit tests |
| Storage (Room/SQLite; dates `yyyy-MM-dd`, times `HH:mm`, both local) | `data/Entities.kt`, `data/Daos.kt`, `data/*Repository.kt` |
| Settings (porch code secret, profile, step goal, lock-screen toggle, position and text size; DataStore) | `data/SettingsStore.kt` |
| Alarm: one exact `setAlarmClock` alarm, a foreground service that rings the phone's default alarm sound, a full-screen scan screen | `alarm/` |
| Porch QR: generate (ZXing) and scan (CameraX + ML Kit, offline) | `scan/Qr.kt` |
| Lock-screen summary: drawn as a lock-only wallpaper, centred and split around the fingerprint sensor (the day's lines just above it, the week's dots below), lines wrapping, position and text size adjustable in Setup with a live preview, redrawn when its content or settings change, at 10pm and at midnight | `wallpaper/`, `ui/SetupLockScreen.kt` |
| Targets: Mifflin–St Jeor × activity + goal, macros from body weight and fat % | `domain/Targets.kt` |
| Food estimates: one AI call per entry (structured JSON) when logged, when its text changes, or when its photos are added, removed or reordered (`data/EditReestimate.kt`), to the provider picked in Setup: Claude (`claude-haiku-5-5`, the default), Grok (`grok-4.20-non-reasoning` via xAI's chat completions), or an OpenAI-compatible gateway (user base URL + model + optional key); optional Anthropic/xAI endpoint overrides; retried in the background by WorkManager, capped at 8 tries; every API error mapped to a plain message (`ai/EstimateErrors.kt`); keys encrypted with the Android Keystore | `ai/` |
| Meal photos: optional photos on a food entry (a gallery, kept in order) from the camera (`TakePicture` into a FileProvider scratch file) or the system photo picker, so no storage permission; decoded straight to at most 1568 px, saved as JPEG under 3.5 MB in `files/food-photos`, every photo sent with the text, in gallery order and up to 5, as base64 images (Claude image blocks, xAI `image_url` data URIs). Kept out of cloud backup (its 25 MB cap), mirrored into self-backups; unused files swept at startup | `data/FoodPhotos.kt`, `data/PhotoImporter.kt`, `domain/PhotoSizing.kt`, `ai/EntryPhotos.kt`, `ui/FoodPhotoUi.kt` |
| Food card: one line per entry (time, name, kcal; `~` marks an AI estimate, a plain number a saved meal), tap to open its numbers, assumption, photos and actions; swipe left or Delete hides it for 5 s with Undo before the real delete, so an app killed in that window keeps the entry; one + for photos, barcode scans and Meal from photo (the packages in one photo, checked like recipe ingredients and logged as one entry with their exact numbers added up, optionally saved as a recipe); a typed link goes to recipe import (recipe editor, save to Library, then servings), never to the AI as text, and a failed import offers an estimate only from words in the link; a pasted meal as JSON (`"diurna_meal": 1`; Library → Meals copies a prompt that asks an AI chat for it) is saved as a plain meal with its numbers as sent (strict types, capped, unknown keys ignored; calories far from the macros get a warning; optional vitamins and minerals are kept per serving as `json`-source `nutrient_value` rows and copied to entries × servings; a re-paste can replace a saved plain meal of the same name, micros included), then servings | `ui/FoodCard.kt`, `domain/FoodLine.kt`, `ui/PendingDelete.kt`, `ui/MealFromPhoto.kt`, `domain/FoodLink.kt`, `ui/FoodLinkImport.kt`, `data/MealJson.kt`, `ui/MealJsonImport.kt` |
| Detailed nutrition (optional; Setup → Food → "Detailed nutrition"): an open food row shows protein/carbs/fat tiles with the energy split, then Carbs, Fats and Vitamins & minerals sections (only known values) and amino acids folded to one line. The Food card gets a Nutrition detail line that opens in place: Get enough (furthest short first), Keep under (sodium, saturated fat, added sugars, cholesterol; furthest over first) and an amounts-only Breakdown, then a nutrient's top three entries. An open entry flags a keep-under nutrient that already reaches half that day's limit. % Daily Value comes from the FDA label, the label scaled to each day's kcal target (fiber, saturated fat, added sugars; cholesterol stays 300 mg), or adult US recommended amounts by age and sex (under 19 uses the FDA values); it's a view, so changing it re-reads every day. Unknown is never zero: each nutrient says how many entries it's known for. Nothing extra is stored | `domain/DailyValues.kt`, `domain/DayNutrition.kt`, `ui/NutritionDetail.kt` |
| Barcode scanning: saved app-private photo with five bounded cleanup retries; a retained valid live read requires confirmation if the photo fails; Play Services digit OCR (confirmed before lookup; model downloads when first needed for sideloaded installs), EAN/UPC check-digit validation, tap-to-focus and light control; codes looked up on Open Food Facts (a 12-digit UPC also under its own spelling), telling a product that isn't there from one without usable nutrition, and checked in the meal form before saving; rescans come from the library and work offline. Answers are treated as untrusted: HTTPS only, no redirects, size and time caps, sanity limits on numbers, plain short text | `domain/BarcodeDecode.kt`, `scan/ProductScanner.kt`, `scan/BarcodeImage.kt`, `data/BarcodeLookup.kt`, `ui/BarcodeScanDialog.kt` |
| Recipes (Library): import from a schema.org link (the first 2 MB of the page is read; HTML character references like `&amp;` are decoded) or build by hand; ingredient lines convert volume/`each` to grams via USDA FoodData Central portions when a key is set, else a short AI density estimate, with a shared Room cache and WorkManager backfill; AI estimates are marked; manual density is never overwritten | `domain/IngredientDensity.kt`, `data/density/`, `ai/DensityPrompt.kt`, `data/recipe/`, `ui/RecipeEditor.kt` |
| Package photo (recipe editor, and Meal from photo): one photo of one or more packages. On the phone, ML Kit finds the barcode and, when there are several packages, each package, and crops it from the full-size photo. Each crop is read in two passes by the AI provider: which product it is, then its Nutrition Facts and ingredients with the Open Food Facts and USDA branded (GTIN or name) records quoted as data. Fields are merged per value with their source (manual > label > USDA branded > Open Food Facts), disagreements kept and flagged; label values become per 100 g only with a known serving weight; unknown stays null, never 0. Unclear panels get a question, and answers or corrections are revisions you can step back through. Guessed matches are shown but never used as values. A decision log of sources and choices is saved with the ingredient (schema v21). The photo is deleted once read | `scan/PackageDetector.kt`, `ai/PackageCrops.kt`, `ai/PackageTwoPass.kt`, `ai/PackageReader.kt`, `data/OnePhotoCapture.kt`, `data/PackageSources.kt`, `domain/PackageMerge.kt`, `data/CapturedFacts.kt`, `data/DecisionLog.kt`, `ui/OnePhotoDialog.kt`, `ui/OnePhotoLine.kt` |
| Library: saved meals (exact numbers, tap to log, servings, optional barcode) and the exercise catalog (seeded with common lifts and a typical Planet Fitness lineup; rename, add a note, hide, delete if unused), under Setup → Food and Setup → Training | `data/LibraryRepository.kt`, `data/ExerciseSeed.kt`, `ui/LibraryScreens.kt` |
| Cardio (optional; Setup → Training → "Cardio exercises"): exercises of kind `cardio` are logged as pieces instead of weight × reps, every field optional (distance, time, avg pace, best split, avg W, Cal, avg HR). Each has a style (`Cardio.Style`: rowing /500m, run or walk /km or /mi, cycling km/h or mph, time and calories) that picks the fields and units; pace is stored as seconds per 500 m and converted for display. "Log from photo" sends a machine or app summary screen to the selected AI provider (strict JSON with units, 0 = not shown, values capped) and shows the numbers to check before saving. The reply lists the screen's stat tiles before the time, and the time is kept only if one of those tiles shows it, so a workout's planned length ("22 MIN" in its title) is never logged as how long it took; with no readable time the field stays blank and the dialog asks for it. With the setting off, cardio stays out of suggestions and the exercise list; kept out of lifting volume and e1RM | `domain/Cardio.kt`, `ai/CardioReader.kt`, `ui/CardioUi.kt` |
| Workout logging: Enter walks weight → reps → next set; an empty field's grey hint (the set above, else last time) is accepted with Enter; exercises can be moved or removed; tapping an exercise name folds it to one line, and finished exercises turn green; a day whose every set is done opens with the Workout card folded; each exercise can carry a standing note (seat height, cues) shown under its name in every workout and edited there or in Library | `ui/DayScreen.kt`, `domain/SetHints.kt`, `domain/ExerciseNote.kt`, `domain/WorkoutFold.kt` |
| Steps: counted from the phone's hardware step sensor (running total since boot), checked every 15 minutes, at 23:59 and at boot; the rules for reboots and midnight are in `domain/StepMath.kt`; shown against a goal and frozen per day | `steps/`, `data/StepCounter.kt` |
| Evening check-in: daily metrics defined in Setup → Check-in & steps, each a scale (3–10 steps, optional word per step), number (optional unit), yes/no, text, log (any number of timed entries a day with an optional note: Log now on today, Add entry on past days, tap to edit; never holds up the reminder), or tally (timed adds with an amount, summed per day, a day with none is 0: a two-line row with the total, "4 adds · last 16:05", a quick-add button and + for any amount, and a goal bar if set; tap the row for the day's adds, each with its time and amount editable in place and a bin; never holds up the reminder); Mood and Energy are seeded and can be renamed or archived like the rest. A metric's type and steps lock once it has values; archiving hides it and keeps them. A 9pm reminder names what's still missing and skips complete days (text is optional), and opens Day on the Check-in card, unfolded. A home-screen Check-in widget (Glance) shows today's yes/no metrics (Yes/No buttons; tap the answer again to clear) and tallies (total, goal, quick-add button), active ones in Setup's order, as many as fit and then "N more · open app", with an empty-state hint; each tap writes with the date at that moment, it refreshes on change and at midnight, and tapping a name opens Day at the Check-in card (not counted as a launcher open) | `checkin/`, `checkin/CheckInWidget.kt`, `checkin/CheckInWidgetRefresh.kt`, `domain/CheckInWidgetRows.kt`, `domain/DailyMetrics.kt`, `data/DailyMetricRepository.kt`, `ui/SetupCheckIn.kt`, `ui/TallyRow.kt` |
| Health Connect (read-only; Setup → Data → Health Connect): lists the last 7 days of sleep, heart rate, HRV, breathing rate, SpO2 and resting HR records by source app, with counts, newest time, stages per night and samples per record, read only when asked and never stored; no readings are shown or copied. The permission screen's privacy link opens a static note. Its Health Connect setup is shared with sleep below, and later cardio import (#77) | `data/health/HealthConnect.kt`, `domain/HealthInventory.kt`, `ui/SetupHealthConnect.kt`, `HealthPermissionsActivity.kt` |
| Sleep (optional; Setup → Sleep, off by default): read from Health Connect when the app opens and hourly in the background (when Health Connect supports background reads), from two days before the last read (sources sync late), within Health Connect's 30 days. Each session becomes a `sleep_period` row (schema v24) for its wake day: main night or nap, bed start, woke (end of the last sleep stage), out of bed (session end), stage totals, time to fall asleep, efficiency from bed to woke, wakes of 10 minutes or more, overnight HR/HRV as 5-minute points, breathing rate and SpO2 when a device writes them. Rows from every app are kept and Setup picks whose show (Oura first, else most nights). A night can change for 3 days after its wake date, then it's frozen. Values are untrusted: checked ranges, capped lists, unknown stays null | `domain/SleepRules.kt`, `domain/SleepJson.kt`, `data/SleepRepository.kt`, `data/health/HealthConnectSleep.kt`, `sleep/SleepSync.kt`, `ui/SetupSleep.kt` |
| Sleep on screen (only with Sleep on): the Morning card's Sleep row (asleep, a stage strip, bed → woke · up, naps; "Not synced yet" until the source sends last night), a night's detail (stage chart with the woke → up tail faded, stage totals, latency, efficiency, wakes, overnight HR with the lowest marked and HRV, lines breaking where nothing was sent), an hours-asleep chip per day on Week, and a Metrics Sleep card: stages per night (weekly averages past 4 weeks, deload weeks outlined), bed and wake against the alarm and porch scan, lowest HR and average HRV. Worked out from `sleep_period` on the fly; missing nights are gaps, never zeros | `domain/SleepView.kt`, `domain/SleepMetrics.kt`, `ui/SleepUi.kt` |
| Week view: each day's morning, workout, steps and calories | `ui/WeekScreen.kt` |
| Deload weeks: any Monday-to-Sunday week can be marked from the Week view (one `deload_week` row per Monday). Its sessions aren't "last time" for later weeks (hints, blank-set counts and Same as last fall back to them only when there's nothing else), though they still are inside the deload week itself; its days say so under the date, and Metrics outlines its volume bar, leaves it out of "vs earlier weeks" and tags its sessions | `data/DayRepository.kt`, `data/Daos.kt`, `ui/WeekScreen.kt`, `domain/Metrics.kt` |
| Form reset: "Reset form…" on a lift's Metrics screen marks the day its form changed (one `exercise_reset` row per exercise and day, with an optional note). Records and PR stars start over from the latest reset, with the first session after it as the new baseline; earlier PRs keep their stars. The e1RM chart fades runs before the last reset behind a dashed marker, and its change and the lift's sparkline only look at the current run. Volume, set hints and other exercises don't change; removing the reset undoes it | `domain/Metrics.kt`, `data/LibraryRepository.kt`, `data/MetricsRepository.kt`, `ui/MetricsScreen.kt` |
| Metrics: weight with a 7-day average, a card per check-in metric (scale and number: daily, or 7-day averages past 4 weeks; yes/no: yes days a week over each trailing 7 days, with a mark on each yes day; log: entries per day, or per week past 4 weeks; tally: each day's total, or the average a day per week past 4 weeks, with the goal as a dashed line; text isn't charted), a Macros card once any food is estimated (stacked kcal from protein/carbs/fat, kcal/% toggle, optional target line), weekly training volume and PRs, lifts by estimated 1RM (Epley up to 12 reps, then Lombardi scaled to meet it, sets of up to 30 reps) with a per-exercise screen (also opened from an exercise's ⋮ menu on Day, where back returns to Day); a Cardio card once any cardio is logged: weekly distance (or minutes) and per-exercise distance and pace or speed, power, or time and calories, PRs only against earlier sessions of the same length (rounded minutes, else distance). Worked out from current data on the fly; nothing extra is stored. Charts are drawn with Compose `Canvas` | `domain/Metrics.kt`, `data/MetricsRepository.kt`, `ui/MetricsScreen.kt`, `ui/Charts.kt` |
| Finalizing days: once a day ends, its alarm, planned workout, targets and steps are frozen so later routine or profile edits don't rewrite history | `data/DayFinalizer.kt` |
| Self-backups: a consistent copy of the database and settings daily (keeps 14) in the app's shared-storage folder, readable over `adb`; meal photos mirrored once into `backups/food-photos` | `data/Backups.kt` |
| Export and import: Setup → Data → Backups writes one zip (manifest, a consistent database copy, settings with the porch code, meal photos; never API keys or AI provider settings) wherever the person picks, and imports one on a fresh install. Imports are checked entry by entry (known names only, size caps, `integrity_check`, schema no newer than the app), staged, backed up against, then swapped in at the next start before anything opens the database; older exports migrate as usual. Export can also take a range (4w / 12w / 1y presets or picked dates): the copy has every row dated outside it deleted, keeps the library, routine and meals, leaves settings out and holds only its days' photos. Its manifest is format 2 with `from`/`to`, which import refuses as partial (and older apps as newer), so it can't replace everything with a few weeks | `domain/ExportArchive.kt`, `data/DataTransfer.kt` |
| Shared one-line summaries for the Day screen and lock screen | `domain/DayText.kt` |
| What's new: user-facing notes, one file per change in `assets/changelog` (`yyyy-MM-dd-short-name.md`: title line, then body), so parallel PRs never conflict and there's nothing to number. Shown once as a dialog on the first launcher open after an update (not from the check-in notification or the alarm); a fresh install starts caught up. Settings keep the set of entry names already shown, so an entry that merges late still appears; installs from when entries were numbered carry over. Setup → Data lists recent entries. CI (`changelog.yml`) asks app-changing PRs for an entry or the `no-changelog` label | `domain/Changelog.kt`, `data/ChangelogFiles.kt`, `ui/WhatsNew.kt` |
| Debug reports: opt-in Redux-style action journal with a no-op reducer; independent typed-text consent, private 20 MB / 7-day retention, reviewed ZIPs with captured images/barcodes, manual sharing only | `debug/`, [API and coverage](docs/debug-actions.md) |
| Setup: an index of five groups (Alarm, Food, Training, Check-in & steps, Data), each a page with a one-line status on its row; long forms (Targets, Food estimates, USDA, filling in past entries) get a page of their own, and Back goes up one level. A Needs attention box on top lists only what stops the alarm or risks data (porch code not scanned, a missing permission, no backup in 3 days, since backups run daily), each with a button that fixes it; optional extras like AI keys show as status instead, so nobody is nagged for skipping them | `ui/SetupScreen.kt`, `ui/SetupIndex.kt`, `domain/SetupAttention.kt` |
| UI: Compose, five tabs (Day, Week, Metrics, Routine, Setup), one ViewModel per screen | `ui/` |

Key data rules:
- A day's alarm is its override if set (a time or `off`), otherwise the routine. Once the day locks, the time that was armed (`day.scheduled_alarm`) is frozen.
- Workouts copy the template's exercises onto the day. Each exercise has `sets[]` of weight and reps; the set count is just the number of rows. A cardio exercise's rows are pieces: the same `exercise_set` table, using the distance/time/split columns instead; an exercise's kind is fixed once it has history.
- Exercise names are one shared catalog, matched without regard to case.
- Food text is the source of truth. Estimates (calorie range, macros, assumptions, model) are derived from it and, when attached, its photos; editing the text or adding, removing or reordering photos re-estimates (a saved meal's entry keeps its exact numbers when only its photos change). Photos need text with them; where they disagree, the model is told the text wins.
- A saved meal's numbers are copied onto the entry when it's logged (× servings), so editing or deleting the meal never changes past days. Changing a meal entry's text turns it back into an AI entry.
- Every schema change ships with a migration test (`MigrationTest`); never a destructive fallback.

## Installing and updating

Releases are published from `main` once a day (when something changed and the tests passed) on the [Releases page](https://github.com/desidia26/diurna/releases), signed with Diurna's release key.

1. Install [Obtainium](https://github.com/ImranR98/Obtainium).
2. In Obtainium, **Add app** → `https://github.com/desidia26/diurna`, then install. Obtainium checks for new releases and offers each update.

**Moving from a build signed with another key** (an older build, or one you built yourself): Android only installs an update signed with the key the app already has, so this is a reinstall, once. In the old app, **Setup → Backups → Export everything** (in newer builds, **Setup → Data → Backups**) and save the file somewhere that survives uninstalling (Downloads or a cloud drive). Uninstall it, install from Obtainium, then **Setup → Data → Backups → Import…** and pick the file. API keys and the AI provider aren't in the export, so set them up again under Setup → Food → Food estimates, and fix what Setup lists under Needs attention.

## Building it yourself

Requires JDK 17 and the Android SDK at `~/Android/Sdk` (platform 37), or `sdk.dir` in `local.properties`.

- **Debug builds need no setup:** `./gradlew assembleDebug`, or `scripts/install` with a device connected.
- **Release builds need your own signing key.** Create a keystore in `signing/` (git-ignored) and a `signing/keystore.properties` next to it:
  ```properties
  storeFile=daybook.keystore   # relative to signing/
  storePassword=…
  keyAlias=…
  keyPassword=…
  ```
  Back the keystore up somewhere safe: Android only installs updates signed with the same key, so losing it means uninstalling (and losing the app's data) to install a new build.
- **In the app:** open **Setup**, fix everything under **Needs attention**, add a Claude API key for food estimates, or pick Grok and add an xAI key (a separate workspace or team with a spend limit is a good idea), print the porch code and scan it once to arm alarms, then try **Test alarm in 1 minute**.


## Local or LAN model servers

Setup → Food → Food estimates → **OpenAI-compatible** can point at a server you run (Ollama, LM Studio, llama.cpp, LiteLLM, and similar `/v1/chat/completions` hosts).

- **On the phone or emulator:** plain `http` is allowed for `localhost`, `127.0.0.1`, and the emulator’s host alias `10.0.2.2` (traffic to the machine running the emulator).
- **On another machine on your LAN:** use **HTTPS**. Plain `http` to a LAN address is rejected (platform cleartext stays off outside those localhost aliases). Practical options include Tailscale HTTPS certificates via [`tailscale serve`](https://tailscale.com/kb/1242/tailscale-serve), or a reverse proxy such as [Caddy](https://caddyserver.com/) that terminates TLS in front of the model server.

## Scripts

Day-to-day work goes through `scripts/`. Anything that touches a device picks the plugged-in phone first, then a running emulator; set `ANDROID_SERIAL` to choose one yourself.

| Command | What it does |
|---|---|
| `scripts/release` | **Ship to the phone:** tests, release build, backup, install as an update, check no data was lost, check the alarm, tag `release-N` and push the tag. Warns if the app changed but no `assets/changelog` entry was added. Needs a clean working tree. |
| `scripts/install` | Build, install and open a **debug** build (`--no-launch` to skip opening) |
| `scripts/test` | Unit tests, plus device tests if an emulator is running (`unit` or `device` for just one) |
| `scripts/emulator` | Start the emulator and wait until it's ready (`--headless` for no window, `--stop` to shut it down) |
| `scripts/logs` | Follow the app's log live (`--crash` for recent crashes) |
| `scripts/screenshot` | Capture the device screen to `~/Downloads` (`--last` copies the newest screenshot taken on the phone) |
| `scripts/demo-data` | **Emulator only:** clear the app's data and fill it with 12 weeks of made-up history (or `scripts/demo-data <weeks>`), for screenshots |
| `scripts/backup-db` | Copy the database off the device into `backups/<timestamp>/`, which git ignores |
| `scripts/new-release-key` | **Once, ever:** create the release key in `signing/` and store it in the GitHub environments `release` and `release-held` (the one a held night waits in) for the nightly workflow (refuses if it exists) |
| `scripts/smoke <apk>` | **Emulator only:** install a minified build (`./gradlew assembleRelease -PsmokeTest`, which adds x86_64) and make the test alarm go off with the screen asleep, failing if the app crashes. The tests never run R8's output; this does |
| `scripts/backup-signing-keys` | Encrypt `signing/` (both keys and their passwords) with a passphrase into `~/diurna-signing-keys-<date>.tar.gz.gpg`, and check it opens again; keep the file off this machine |
| `scripts/alarm-check` | Show the armed alarm and permissions (`--doze` or `--reboot` to stress-test it) |
| `scripts/security-gate` | Scan the libraries that ship in the APK for known vulnerabilities (OSV-Scanner, today's data); fails on high or critical ones that aren't waived. See [Security](#security) |
| `scripts/check-apk <apk>` | Compare a built APK's permissions, exported components, debug flags and cleartext hosts with `security/apk-baseline.txt` (`--write-baseline` to update it after a deliberate change) |
| `LIVE_API=1 ./gradlew testDebugUnitTest --tests '*LiveApiErrorTest*'` | Check a real API error end to end, using a deliberately invalid key (free) |

**Release builds** are shrunk with R8 (about 25 MB, versus about 80 MB for debug) and not debuggable. `versionCode` is the git commit count, so every release is newer than the last.

**Device tests never run on a real phone.** Gradle uninstalls the app after them, which deletes all of Diurna's data, so `scripts/test` refuses anything but the emulator. Run `./gradlew connectedDebugAndroidTest` by hand only if you know which device it will hit.

**CI:** `.github/workflows/tests.yml` runs the unit tests and the device tests (on an API 33 emulator) for every pull request and every push to `main`. It needs no `signing/` or `local.properties`: debug builds use the standard debug key. `.github/workflows/nightly.yml` runs from `main` daily at 04:00 UTC (midnight Eastern, away from morning alarms): it first runs `scripts/smoke` on the minified build in an emulator, then builds the release, checks its certificate against `RELEASE_CERT_SHA256`, its version, its CPU type (arm64 only) and its size (40 MB at most), and publishes it as `v0.N` with the new What's new entries as release notes. It only runs on `main` and is the only job given the release key. Before publishing it runs the security checks below. `.github/workflows/security.yml` runs the vulnerability scan, CodeQL, workflow lint and an AI review on every pull request.

**Wireless debugging** works with the scripts too: pair once in Developer options → Wireless debugging, and `adb` reconnects whenever it's turned on. Keep it on trusted networks only, and off when not in use.

## Security

The nightly only publishes what passes these checks, and every pull request runs them too.

| Check | What it looks at | On a problem |
|---|---|---|
| Known vulnerabilities (`scripts/security-gate`) | Every library in the APK (the release runtime classpath), against the OSV database on the day | **Blocks** on CVSS 7.0+ or high/critical. Medium and low are listed in the run summary |
| CodeQL | The Kotlin source, with GitHub's security-extended queries | **Blocks** the nightly while a high or critical alert is open on `main` |
| Lint (`app/lint.xml`) | Android's security checks: TLS and hostname verification, exported components, implicit intents, WebViews, world-readable files, weak randomness | **Fails** the PR. `app/lint-baseline.xml` holds older non-security findings; it should only shrink |
| APK surface (`scripts/check-apk`) | Permissions, exported components and what guards them, debug flags, cleartext hosts | **Blocks** anything not in `security/apk-baseline.txt`; a deliberate change updates the baseline in its PR |
| Workflow lint (zizmor) and wrapper validation | GitHub Actions workflows and `gradle-wrapper.jar` | Findings in the Security tab; a bad wrapper fails the PR |
| AI review (Claude) | The diff: a PR's, or everything since the last release for the nightly | Advisory comment on PRs. In the nightly, a high or critical finding **holds** the release in the `release-held` environment until someone approves it |

When the nightly is blocked, its autofix job gives Claude the findings. Claude may edit the code and build files, but not workflows, scripts, the Gradle wrapper, signing or `security/`. The job then runs the unit tests, lint and the vulnerability scan itself, with only a read-only GitHub token. A second job on a fresh machine checks which files the patch touches, without running any of it, and files an issue (or comments on the open one) with the checked patch, or with why there's no fix. A person applies the patch and opens the PR; autofix can't push, open PRs or start workflows. Claude runs once per new set of findings, not every blocked night. A crashed AI review holds the night rather than passing it. Nothing ships until a person merges the fix. AI can hold a release or propose a fix; it never clears a release or merges anything.

Build tooling (AGP, Gradle plugins) never reaches a phone, so its advisories don't block; Dependabot still raises them. An advisory that can't affect the app is waived in `security/osv-scanner.toml` with a reason and an `ignoreUntil` date, in a reviewed PR, and blocks again once the date passes.

**Setup (once).** The AI parts stay off until these exist, and the rest works without them.

- `CLAUDE_REVIEW_KEY`: repository secret, an Anthropic API key with a spend limit, for PR reviews. Anyone who can push a branch here could read it through a workflow, so keep the limit low.
- `CLAUDE_AUTOFIX_KEY`: a secret in an environment named `security`, with deployments limited to `main`, for the nightly's review and autofix. Pull request code can't read it.
- An environment named `release-held` with you as required reviewer, deployments limited to `main`, and the same four `RELEASE_*` secrets as `release` (`RELEASE_CERT_SHA256` is a repo variable, so it already applies). A held night waits there for approval. `scripts/new-release-key` sets up both environments, so a new key reaches both.

## Issues

Bugs, features and tech debt are [GitHub issues](https://github.com/desidia26/diurna/issues), labelled `bug`, `enhancement` or `tech-debt` and P1 (next), P2 (soon) or P3 (someday).

Debug reports are opt-in under Setup → Data. Review captured images and logs before using Flag failure → Share ZIP. See [debug action API](docs/debug-actions.md).
