package app.diurna.ui

import app.diurna.AppContainer
import app.diurna.data.MetricsRepository
import app.diurna.domain.Cardio
import app.diurna.domain.DailyMetrics
import app.diurna.domain.Metrics
import app.diurna.domain.DailyMicros
import app.diurna.domain.NutrientId
import app.diurna.domain.WhoAminoRefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

data class WeightCard(
    /** One entry per day of the range; null where nothing was logged. */
    val points: List<Double?>,
    val average: List<Double?>,
    val latestAverage: Double?,
    val change: Double?,
    val logged: Int,
    val days: Int,
    val low: Pair<Double, LocalDate>?,
    val high: Pair<Double, LocalDate>?,
    val latest: Double?,
)

data class DailyMetricCard(
    val def: DailyMetrics.Def,
    /**
     * Scale and number: one per day, or 7-day averages past 4 weeks, where daily values scribble.
     * Yes/no: yes days a week over the trailing 7 days, one per day at every range.
     */
    val series: List<Double?>,
    /** Mean of the logged days; for yes/no, yes days a week across the range's answers. */
    val average: Double?,
    val logged: Int,
    val days: Int,
    val smoothed: Boolean,
    /**
     * Log metrics only: entries in the range. Their [series] is entries per day, or per week past 4 weeks.
     * Tally metrics: adds in the range; [series] is each day's total, or the average a day per week past 4 weeks.
     */
    val entries: Int = 0,
    /** Yes/no only: one per day, true on yes days, drawn as ticks under the line. */
    val yesDays: List<Boolean> = emptyList(),
    /** Yes/no only: days since the latest yes up to the range's end; null when none. */
    val daysSinceYes: Int? = null,
)

data class MacroCard(
    /** One stack per day (4w) or per week (longer); null = gap (no food). Absolute kcal. */
    val stacks: List<Metrics.MacroStack?>,
    /** Same shape as [stacks], each bar scaled to 100; null when total is 0. */
    val percentStacks: List<Metrics.MacroStack?>,
    val mode: Metrics.MacroChartMode,
    /** Mean daily (or weekly-average) total macro kcal over non-gap bars. */
    val averageKcal: Double?,
    /** Mean split used for the headline percentages. */
    val average: Metrics.MacroStack?,
    val daysWithFood: Int,
    val periods: Int,
    /** Target kcal for the dashed line in kcal mode; null when no profile/weight. */
    val targetKcal: Int?,
    /** True when bars are days; false when they're week averages. */
    val daily: Boolean,
)

data class CarbDetailCard(
    /** One stack per day (4w) or week average; null = gap (no carb detail that period). */
    val stacks: List<Metrics.CarbStack?>,
    val average: Metrics.CarbStack?,
    val coverage: Metrics.DetailCoverage,
    val daily: Boolean,
    val splitFiber: Boolean,
    val showAdded: Boolean,
)

data class FatDetailCard(
    val stacks: List<Metrics.FatStack?>,
    val average: Metrics.FatStack?,
    val coverage: Metrics.DetailCoverage,
    val daily: Boolean,
)

data class LipidDetailCard(
    val summary: Metrics.LipidSummary,
)

data class MicroDetailCard(
    val day: DailyMicros,
)

data class AminoDetailCard(
    val summary: Metrics.AminoSummary,
    /** WHO TRS 935 adult requirement refs scaled by latest logged weight; null → hide lines. */
    val refs: WhoAminoRefs.Scaled? = null,
    val weightLb: Double? = null,
)

data class TrainingCard(
    val weeks: List<Metrics.WeekVolume>,
    val thisWeek: Double,
    /** This week against the average of the earlier non-deload weeks in the range, as a fraction (0.08 = +8%). */
    val vsEarlier: Double?,
    val workouts: Int,
    val prs: Int,
)

data class CardioCard(
    /** Weekly totals in [unit], oldest first: distance when anything had one, else minutes. */
    val weeks: List<Cardio.WeekTotal>,
    val weekly: List<Double>,
    /** "m", "km", "mi" or "min". */
    val unit: String,
    val thisWeek: Double,
    val sessions: Int,
    val prs: Int,
    /** Every cardio exercise done in the range, most sessions first. */
    val rows: List<CardioRow>,
)

data class CardioRow(val exerciseId: Long, val name: String, val last: String, val spark: List<Double?>)

/** What a cardio exercise's detail can chart; which ones it offers depends on its [Cardio.Style]. */
enum class CardioMetric { DISTANCE, PACE, POWER, TIME, KCAL }

/** "Split" for rowing, "Speed" for cycling, "Pace" for running. */
fun CardioMetric.label(style: Cardio.Style): String = when (this) {
    CardioMetric.DISTANCE -> "Distance"
    CardioMetric.PACE -> when {
        style == Cardio.Style.ROW -> "Split"
        style.pace.isSpeed -> "Speed"
        else -> "Pace"
    }
    CardioMetric.POWER -> "Power"
    CardioMetric.TIME -> "Time"
    CardioMetric.KCAL -> "Calories"
}

/** Lower is better only for a pace ("2:10/500m", "8:23/mi"); a speed is the other way up. */
fun CardioMetric.lowerIsBetter(style: Cardio.Style): Boolean = this == CardioMetric.PACE && !style.pace.isSpeed

data class CardioSessionRow(val date: LocalDate, val text: String, val format: String?, val value: String, val pr: Boolean)

data class CardioRecord(val label: String, val value: String, val date: LocalDate)

data class CardioDetail(
    val exerciseId: Long,
    val name: String,
    val style: Cardio.Style,
    /** The metrics this exercise offers, in chip order. */
    val metrics: List<CardioMetric>,
    val metric: CardioMetric,
    /** One value per session in the range, oldest first, in the shown unit (mi, s/mi, mph, W, min, kcal). */
    val values: List<Double?>,
    val first: LocalDate?,
    val last: LocalDate?,
    val current: Double?,
    val change: Double?,
    /** All-time, not just the range. */
    val records: List<CardioRecord>,
    /** Sessions in the range, newest first. */
    val sessions: List<CardioSessionRow>,
)

data class LiftRow(val exerciseId: Long, val name: String, val best: String?, val e1rm: Double?, val spark: List<Double?>, val change: Double?)

data class MetricsUi(
    val range: Metrics.Range,
    val from: LocalDate,
    val to: LocalDate,
    /** Daily dots get too dense past 12 weeks, so longer ranges show the average alone. */
    val showDots: Boolean,
    val weight: WeightCard,
    /** One per check-in metric that charts (not text), in Day-screen order; archived ones only while they have values in range. */
    val checkIn: List<DailyMetricCard>,
    /** Null until any food has ever been estimated, so people who don't log food never see it. */
    val macros: MacroCard?,
    /** Carb/fat/lipid breakdowns; null when Detailed nutrition is off or no sub-macro data in range. */
    val carbs: CarbDetailCard?,
    val fats: FatDetailCard?,
    val lipids: LipidDetailCard?,
    val aminos: AminoDetailCard?,
    val micros: MicroDetailCard?,
    val training: TrainingCard,
    /** Null until any cardio has ever been logged, so people who only lift never see the card. */
    val cardio: CardioCard?,
    /** Every exercise done in the range, most logged first; the card shows the top few. */
    val lifts: List<LiftRow>,
)

enum class LiftMetric(val label: String) { E1RM("e1RM"), VOLUME("Volume") }

data class SessionRow(
    val date: LocalDate, val sets: String, val e1rm: Double?, val volume: Double, val pr: Boolean, val deload: Boolean = false,
    /** First session after a form reset, which started its records over. */
    val afterReset: Boolean = false,
)

data class ResetRow(val id: Long, val date: LocalDate, val note: String?)

data class ExerciseDetail(
    val exerciseId: Long,
    val name: String,
    val metric: LiftMetric,
    /** One value per session in the range, oldest first. */
    val values: List<Double?>,
    val first: LocalDate?,
    val last: LocalDate?,
    val current: Double?,
    val change: Double?,
    /**
     * Indexes into [values] where a run after a form reset begins; e1RM only. The chart fades what
     * comes before the last one, and [current] and [change] only look at what comes after it.
     */
    val resetMarks: List<Int> = emptyList(),
    /** The latest form reset; records count from it. Null when never reset. */
    val recordsSince: LocalDate? = null,
    /** Every form reset, newest first. */
    val resets: List<ResetRow> = emptyList(),
    // Records are all-time (since the latest reset), not just the range.
    val bestE1rm: Pair<Double, LocalDate>?,
    val heaviest: Pair<String, LocalDate>?,
    val bestVolume: Pair<Double, LocalDate>?,
    /** Sessions in the range, newest first. */
    val sessions: List<SessionRow>,
)

@OptIn(ExperimentalCoroutinesApi::class)
class MetricsViewModel(private val c: AppContainer) : ScreenViewModel(c.actions) {
    private val today = minuteTicker.map { it.toLocalDate() }.distinctUntilChanged()

    private val snapshot = combine(c.settings.metricsRange, today, ::Pair)
        .flatMapLatest { (range, day) -> c.metrics.observe(range, day).map { range to it } }

    private val targets = today.flatMapLatest { c.nutrition.observeTargets(it) }

    private val micros = snapshot.mapLatest { (_, s) ->
        runCatching {
            c.nutrients.rangeTotals(s.from.toString(), s.to.toString())
        }.getOrNull()
    }

    val ui: StateFlow<MetricsUi?> = combine(
        snapshot, targets, c.settings.macroChartMode, c.settings.detailedNutrition, micros,
    ) { snap, t, mode, detailed, microDay ->
        val (range, s) = snap
        build(range, s, t?.kcal, mode, detailed, microDay)
    }.state(null)

    /** Null while sleep is off in Setup or nothing is stored for the range. */
    val sleep: StateFlow<app.diurna.domain.SleepMetrics.Card?> = c.settings.sleep.flatMapLatest { on ->
        if (!on) kotlinx.coroutines.flow.flowOf(null)
        else snapshot.flatMapLatest { (range, s) ->
            combine(c.sleep.observe(s.from, s.to), c.sleep.observeOrigin(c.settings.sleepOrigin)) { rows, origin ->
                val mornings = s.days.associate { LocalDate.parse(it.date) to app.diurna.domain.SleepMetrics.Morning(it.scheduledAlarm, it.scannedAt) }
                app.diurna.domain.SleepMetrics.card(rows, origin, s.from, s.to, mornings, s.deloads, daily = range == Metrics.Range.W4)
            }
        }
    }.state(null)

    /** Exercises with at least one session, so other screens can offer to open their detail. */
    val tracked: StateFlow<Set<Long>> = c.metrics.training
        .map { t -> (t.lifting.map { it.exerciseId } + t.cardio.map { it.exerciseId }).toSet() }
        .state(emptySet())

    private val openExercise = MutableStateFlow<Long?>(null)
    private val metric = MutableStateFlow(LiftMetric.E1RM)

    val detail: StateFlow<ExerciseDetail?> = combine(snapshot, openExercise, metric) { (_, s), id, m ->
        id?.let { detail(it, m, s) }
    }.state(null)

    private val openCardio = MutableStateFlow<Long?>(null)
    /** Null: the exercise's first metric (distance, or time for a time-only one). */
    private val cardioMetric = MutableStateFlow<CardioMetric?>(null)

    val cardioDetail: StateFlow<CardioDetail?> = combine(snapshot, openCardio, cardioMetric) { (_, s), id, m ->
        id?.let { cardioDetail(it, m, s) }
    }.state(null)

    fun openCardio(id: Long) { cardioMetric.value = null; openCardio.value = id }
    fun setCardioMetric(m: CardioMetric) { cardioMetric.value = m }

    fun setRange(range: Metrics.Range) = io("metrics.set_range") { c.settings.setMetricsRange(range) }
    fun setMacroChartMode(mode: Metrics.MacroChartMode) = io("metrics.set_macro_chart_mode") { c.settings.setMacroChartMode(mode) }
    fun openExercise(id: Long) { metric.value = LiftMetric.E1RM; openExercise.value = id }
    fun closeExercise() { openExercise.value = null; openCardio.value = null }
    fun setMetric(m: LiftMetric) { metric.value = m }
    fun markReset(exerciseId: Long, date: LocalDate, note: String) = io("metrics.mark_reset") { c.library.markReset(exerciseId, date, note) }
    fun removeReset(id: Long) = io("metrics.remove_reset") { c.library.removeReset(id) }

    private fun build(
        range: Metrics.Range,
        s: MetricsRepository.Snapshot,
        targetKcal: Int?,
        mode: Metrics.MacroChartMode,
        detailedNutrition: Boolean,
        microDay: DailyMicros?,
    ): MetricsUi {
        val dates = Metrics.days(s.from, s.to)
        val byDate = s.days.associateBy { LocalDate.parse(it.date) }
        val inRange = dates.map { byDate[it] }

        val weights = s.days.mapNotNull { d -> d.bodyWeight?.let { LocalDate.parse(d.date) to it } }.toMap()
        val points = dates.map { weights[it] }
        val average = Metrics.rollingAverage(weights, s.from, s.to)
        val logged = dates.filter { it in weights }
        val weight = WeightCard(
            points = points,
            average = average,
            latestAverage = average.lastOrNull { it != null },
            change = Metrics.change(average),
            logged = logged.size,
            days = dates.size,
            low = logged.minByOrNull { weights.getValue(it) }?.let { weights.getValue(it) to it },
            high = logged.maxByOrNull { weights.getValue(it) }?.let { weights.getValue(it) to it },
            latest = logged.lastOrNull()?.let { weights[it] },
        )

        val smoothed = range != Metrics.Range.W4
        val checkIn = s.checkIn.filter { it.kind != DailyMetrics.Kind.TEXT }.mapNotNull { def ->
            if (def.kind == DailyMetrics.Kind.LOG) {
                val entryDates = s.checkInEntries.filter { it.metricId == def.id }.map { LocalDate.parse(it.date) }.filter { it in s.from..s.to }
                if (def.archived && entryDates.isEmpty()) return@mapNotNull null
                return@mapNotNull DailyMetricCard(
                    def = def,
                    series = (if (smoothed) DailyMetrics.weeklyCounts(entryDates, s.from, s.to) else DailyMetrics.dailyCounts(entryDates, s.from, s.to))
                        .map { it.toDouble() },
                    average = entryDates.size * 7.0 / dates.size.coerceAtLeast(1),
                    logged = entryDates.distinct().size,
                    days = dates.size,
                    smoothed = smoothed,
                    entries = entryDates.size,
                )
            }
            if (def.kind == DailyMetrics.Kind.TALLY) {
                val adds = s.checkInEntries.filter { it.metricId == def.id && it.amount != null }
                    .map { LocalDate.parse(it.date) to it.amount!! }.filter { it.first in s.from..s.to }
                if (def.archived && adds.isEmpty()) return@mapNotNull null
                return@mapNotNull DailyMetricCard(
                    def = def,
                    series = if (smoothed) DailyMetrics.weeklyDailyAverages(adds, s.from, s.to) else DailyMetrics.dailyTotals(adds, s.from, s.to),
                    // Days with no adds are 0, so the average is over every day in the range.
                    average = adds.sumOf { it.second } / dates.size.coerceAtLeast(1),
                    logged = adds.map { it.first }.distinct().size,
                    days = dates.size,
                    smoothed = smoothed,
                    entries = adds.size,
                )
            }
            val values = s.checkInValues.filter { it.metricId == def.id && it.value != null }
                .associate { LocalDate.parse(it.date) to it.value!! }
            val inRange = dates.mapNotNull { values[it] }
            if (def.archived && inRange.isEmpty()) return@mapNotNull null
            val yesNo = def.kind == DailyMetrics.Kind.YES_NO
            DailyMetricCard(
                def = def,
                series = when {
                    yesNo -> DailyMetrics.rollingYesDays(values, s.from, s.to)
                    smoothed -> Metrics.rollingAverage(values, s.from, s.to)
                    else -> dates.map { values[it] }
                },
                average = inRange.takeIf { it.isNotEmpty() }?.let { v -> if (yesNo) 7.0 * v.count { it == 1.0 } / v.size else v.average() },
                logged = inRange.size,
                days = dates.size,
                smoothed = smoothed,
                yesDays = if (yesNo) DailyMetrics.yesDays(values, s.from, s.to) else emptyList(),
                daysSinceYes = if (yesNo) DailyMetrics.daysSinceYes(values, s.to) else null,
            )
        }

        val sessions = s.sessions.filter { it.date in s.from..s.to }
        val prs = Metrics.prs(s.sessions, s.resetDates).filter { it.session.date in s.from..s.to }
        val weeks = Metrics.weeklyVolume(s.sessions, s.from, s.to, s.deloads)
        val thisWeek = weeks.lastOrNull()?.volume ?: 0.0
        val training = TrainingCard(
            weeks = weeks,
            thisWeek = thisWeek,
            vsEarlier = Metrics.vsEarlier(weeks),
            workouts = sessions.map { it.date }.distinct().size,
            prs = prs.size,
        )

        val lifts = Metrics.mostLogged(s.sessions, s.from, s.to, n = Int.MAX_VALUE).map { u ->
            val own = sessions.filter { it.exerciseId == u.exerciseId }
            // The trend only covers the current run; what came before a reset isn't comparable.
            val since = s.resetDates[u.exerciseId]?.maxOrNull()
            val spark = own.map { x -> x.bestE1rm?.takeIf { since == null || x.date >= since } }
            LiftRow(
                exerciseId = u.exerciseId,
                name = u.name,
                best = own.lastOrNull()?.topSet?.let(::setText),
                e1rm = spark.lastOrNull { it != null },
                spark = spark,
                change = Metrics.change(spark),
            )
        }
        val macros = macroCard(range, s, targetKcal, mode).takeIf { s.hasEstimatedFood }
        val showDetail = detailedNutrition && s.macroGrams.values.any { it.hasAnyDetail }
        val carbs = if (showDetail) carbDetailCard(range, s) else null
        val fats = if (showDetail) fatDetailCard(range, s) else null
        val lipids = if (showDetail) lipidDetailCard(s) else null
        val aminos = if (showDetail) aminoDetailCard(s) else null
        val micros = if (detailedNutrition) microDay?.let(::MicroDetailCard) else null

        return MetricsUi(
            range, s.from, s.to, (range.days ?: Long.MAX_VALUE) <= 84,
            weight, checkIn, macros, carbs, fats, lipids, aminos, micros, training,
            cardioCard(s).takeIf { s.cardio.isNotEmpty() }, lifts,
        )
    }

    private fun macroCard(
        range: Metrics.Range,
        s: MetricsRepository.Snapshot,
        targetKcal: Int?,
        mode: Metrics.MacroChartMode,
    ): MacroCard {
        val daily = range == Metrics.Range.W4
        val stacks = if (daily) Metrics.dailyMacroStacks(s.macros, s.from, s.to)
        else Metrics.weeklyMacroAverages(s.macros, s.from, s.to)
        return MacroCard(
            stacks = stacks,
            percentStacks = stacks.map(Metrics::macroPercent),
            mode = mode,
            averageKcal = Metrics.averageMacroTotal(stacks),
            average = Metrics.averageMacroStack(stacks),
            daysWithFood = s.macros.size,
            periods = stacks.size,
            targetKcal = targetKcal,
            daily = daily,
        )
    }

    private fun carbDetailCard(range: Metrics.Range, s: MetricsRepository.Snapshot): CarbDetailCard? {
        val coverage = Metrics.carbCoverage(s.macroGrams)
        if (coverage.withDetail == 0) return null
        val daily = range == Metrics.Range.W4
        val stacks = if (daily) Metrics.dailyCarbStacks(s.macroGrams, s.from, s.to)
        else Metrics.weeklyCarbAverages(s.macroGrams, s.from, s.to)
        val known = stacks.filterNotNull()
        return CarbDetailCard(
            stacks = stacks,
            average = Metrics.averageCarbStack(known),
            coverage = coverage,
            daily = daily,
            splitFiber = known.any { it.splitFiber },
            showAdded = known.any { it.showAdded },
        )
    }

    private fun fatDetailCard(range: Metrics.Range, s: MetricsRepository.Snapshot): FatDetailCard? {
        val coverage = Metrics.fatCoverage(s.macroGrams)
        if (coverage.withDetail == 0) return null
        val daily = range == Metrics.Range.W4
        val stacks = if (daily) Metrics.dailyFatStacks(s.macroGrams, s.from, s.to)
        else Metrics.weeklyFatAverages(s.macroGrams, s.from, s.to)
        val known = stacks.filterNotNull()
        return FatDetailCard(
            stacks = stacks,
            average = Metrics.averageFatStack(known),
            coverage = coverage,
            daily = daily,
        )
    }

    private fun lipidDetailCard(s: MetricsRepository.Snapshot): LipidDetailCard? =
        Metrics.lipidSummary(s.macroGrams)?.let(::LipidDetailCard)

    private fun aminoDetailCard(s: MetricsRepository.Snapshot): AminoDetailCard? {
        val summary = Metrics.aminoSummary(s.macroGrams) ?: return null
        val weightLb = s.days.mapNotNull { d ->
            d.bodyWeight?.let { LocalDate.parse(d.date) to it }
        }.maxByOrNull { it.first }?.second
        return AminoDetailCard(summary, WhoAminoRefs.scaleLb(weightLb), weightLb)
    }

    private fun cardioCard(s: MetricsRepository.Snapshot): CardioCard {
        val ranged = s.cardio.filter { it.date in s.from..s.to }
        val weeks = Cardio.weeklyTotals(s.cardio, s.from, s.to)
        // Distance in the first non-metre style's unit (so runners see miles), metres for rowing alone.
        val withDistance = ranged.filter { it.style.hasDistance && (it.distanceM ?: 0) > 0 }
        val unitStyle = withDistance.firstOrNull { it.style != Cardio.Style.ROW }?.style ?: withDistance.firstOrNull()?.style
        val (unit, weekly) = if (unitStyle != null) {
            unitStyle.unitLabel to weeks.map { it.metres / unitStyle.unitM!! }
        } else {
            "min" to weeks.map { it.seconds / 60 }
        }
        val rows = ranged.groupBy { it.exerciseId }.values.sortedByDescending { it.size }.map { own ->
            val style = own.last().style
            CardioRow(
                exerciseId = own.first().exerciseId,
                name = own.last().name,
                last = own.last().let { Cardio.summary(style, it.distanceM, it.durationS, it.splitS, kcal = it.kcal) },
                spark = own.map { if (style.hasDistance) it.distanceM?.toDouble() else it.durationS },
            )
        }
        return CardioCard(
            weeks = weeks,
            weekly = weekly,
            unit = unit,
            thisWeek = weekly.lastOrNull() ?: 0.0,
            sessions = ranged.size,
            prs = Cardio.prs(s.cardio).count { it.session.date in s.from..s.to },
            rows = rows,
        )
    }

    private fun cardioDetail(id: Long, chosen: CardioMetric?, s: MetricsRepository.Snapshot): CardioDetail? {
        val all = s.cardio.filter { it.exerciseId == id }
        if (all.isEmpty()) return null
        val style = all.last().style
        val metrics = cardioMetrics(style, all)
        val metric = chosen?.takeIf { it in metrics } ?: metrics.first()
        val prs = Cardio.prs(s.cardio).filter { it.session.exerciseId == id }.associateBy { it.session.loggedId }
        val ranged = all.filter { it.date in s.from..s.to }
        val values = ranged.map { cardioShown(metric, style, it) }
        val records = listOfNotNull(
            all.filter { it.distanceM != null && style.hasDistance }.maxByOrNull { it.distanceM!! }
                ?.let { CardioRecord("Longest", Cardio.distanceText(it.distanceM!!, style), it.date) },
            all.filter { it.splitS != null && style.hasDistance }.minByOrNull { it.splitS!! }
                ?.let { CardioRecord("Best avg ${CardioMetric.PACE.label(style).lowercase()}", style.pace.text(it.splitS!!)!!, it.date) },
            all.filter { it.watts != null }.maxByOrNull { it.watts!! }?.let { CardioRecord("Best avg power", "${it.watts} W", it.date) },
            all.filter { it.durationS != null && !style.hasDistance }.maxByOrNull { it.durationS!! }
                ?.let { CardioRecord("Longest", Cardio.durationText(it.durationS!!), it.date) },
            all.filter { it.kcal != null && !style.hasDistance }.maxByOrNull { it.kcal!! }
                ?.let { CardioRecord("Most calories", "${it.kcal} kcal", it.date) },
        )
        return CardioDetail(
            exerciseId = id,
            name = all.last().name,
            style = style,
            metrics = metrics,
            metric = metric,
            values = values,
            first = ranged.firstOrNull()?.date,
            last = ranged.lastOrNull()?.date,
            current = values.lastOrNull { it != null },
            change = Metrics.change(values),
            records = records,
            sessions = ranged.reversed().map { x ->
                val pr = prs[x.loggedId]
                val starred = when (metric) {
                    CardioMetric.DISTANCE -> pr?.distance
                    CardioMetric.PACE -> pr?.split
                    CardioMetric.POWER -> pr?.watts
                    CardioMetric.KCAL -> pr?.kcal
                    // Longer isn't a PR within the same length; time-only sessions star for calories.
                    CardioMetric.TIME -> pr?.kcal
                } == true
                CardioSessionRow(
                    x.date,
                    Cardio.summary(style, x.distanceM, x.durationS, x.splitS, x.watts, x.kcal),
                    x.format?.label,
                    cardioShown(metric, style, x)?.let { cardioValue(metric, style, it) } ?: "—",
                    starred,
                )
            },
        )
    }

    private fun detail(id: Long, metric: LiftMetric, s: MetricsRepository.Snapshot): ExerciseDetail? {
        val every = s.sessions.filter { it.exerciseId == id }
        if (every.isEmpty()) return null
        val resetDates = s.resetDates[id].orEmpty()
        val all = Metrics.sinceReset(every, resetDates)
        val prDates = Metrics.prs(s.sessions, s.resetDates).filter { it.session.exerciseId == id }.map { it.session.loggedId }.toSet()
        val ranged = every.filter { it.date in s.from..s.to }
        val values = ranged.map { if (metric == LiftMetric.E1RM) it.bestE1rm else it.volume.takeIf { v -> v > 0 } }
        val marks = Metrics.resetMarks(ranged.map { it.date }, resetDates)
        val starts = Metrics.resetMarks(every.map { it.date }, resetDates).mapTo(mutableSetOf()) { every[it].loggedId }
        val trend = if (metric == LiftMetric.E1RM) values.drop(marks.lastOrNull() ?: 0) else values
        return ExerciseDetail(
            exerciseId = id,
            name = every.last().name,
            metric = metric,
            values = values,
            first = ranged.firstOrNull()?.date,
            last = ranged.lastOrNull()?.date,
            current = values.lastOrNull { it != null },
            change = Metrics.change(trend),
            resetMarks = if (metric == LiftMetric.E1RM) marks else emptyList(),
            recordsSince = resetDates.maxOrNull(),
            resets = s.resets[id].orEmpty().reversed().map { ResetRow(it.id, LocalDate.parse(it.date), it.note) },
            bestE1rm = all.filter { it.bestE1rm != null }.maxByOrNull { it.bestE1rm!! }?.let { it.bestE1rm!! to it.date },
            heaviest = all.filter { it.topSet != null }.maxByOrNull { it.topWeight!! }?.let { setText(it.topSet!!) to it.date },
            bestVolume = all.filter { it.volume > 0 }.maxByOrNull { it.volume }?.let { it.volume to it.date },
            sessions = ranged.reversed().map { x ->
                SessionRow(
                    x.date, x.sets.filter { it.reps != null }.joinToString(" · ", transform = ::setText), x.bestE1rm, x.volume,
                    x.loggedId in prDates, Metrics.weekOf(x.date) in s.deloads, afterReset = x.loggedId in starts,
                )
            },
        )
    }
}

/**
 * Distance and pace (or speed) for a distance style, power if it has it or any was logged; time
 * and calories for a time-only one.
 */
fun cardioMetrics(style: Cardio.Style, sessions: List<Cardio.Session>): List<CardioMetric> = buildList {
    if (style.hasDistance) { add(CardioMetric.DISTANCE); add(CardioMetric.PACE) }
    if (style.watts || sessions.any { it.watts != null }) add(CardioMetric.POWER)
    if (!style.hasDistance) { add(CardioMetric.TIME); add(CardioMetric.KCAL) }
}

/** A session's value in the unit it's shown in: mi or m, s/mi or mph, W, minutes, kcal. */
fun cardioShown(metric: CardioMetric, style: Cardio.Style, x: Cardio.Session): Double? = when (metric) {
    CardioMetric.DISTANCE -> x.distanceM?.let { m -> style.unitM?.let { m / it } }
    CardioMetric.PACE -> x.splitS?.let { style.pace.fromSplit(it) }
    CardioMetric.POWER -> x.watts?.toDouble()
    CardioMetric.TIME -> x.durationS?.let { it / 60 }
    CardioMetric.KCAL -> x.kcal?.toDouble()
}

/** A [cardioShown] value as text: "3,260 m", "3.1 mi", "2:10/500m", "16.2 mph", "158 W", "30 min", "250 kcal". */
fun cardioValue(metric: CardioMetric, style: Cardio.Style, v: Double): String = when (metric) {
    CardioMetric.DISTANCE -> Cardio.distanceText(((style.unitM ?: 1.0) * v).roundToInt(), style)
    CardioMetric.PACE -> if (style.pace.isSpeed) String.format(Locale.US, "%.1f %s", v, style.pace.label) else "${Cardio.clock(v)}${style.pace.label}"
    CardioMetric.POWER -> "${v.roundToInt()} W"
    CardioMetric.TIME -> Cardio.durationText(v * 60)
    CardioMetric.KCAL -> "${v.roundToInt()} kcal"
}

private fun setText(set: Metrics.SetEntry): String = "${set.weight?.fmt() ?: "—"} × ${set.reps ?: "—"}"
