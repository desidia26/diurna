package app.diurna.data

import app.diurna.domain.Cardio
import app.diurna.domain.DailyMetrics
import app.diurna.domain.Metrics
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.LocalDate

/** Read-only source for the Metrics tab. Nothing is stored for metrics: they're worked out from current data. */
class MetricsRepository(db: AppDatabase) {
    private val days = db.dayDao()
    private val workouts = db.workoutDao()
    private val food = db.foodDao()
    private val dailyMetrics = db.dailyMetricDao()
    private val deloads = db.deloadDao()
    private val resets = db.exerciseResetDao()

    /** The range's days, plus the 6 before [from] so the first 7-day averages have a full window. */
    data class Snapshot(
        val from: LocalDate,
        val to: LocalDate,
        val days: List<DayEntity>,
        val sessions: List<Metrics.Session>,
        val cardio: List<Cardio.Session> = emptyList(),
        /** Form resets per exercise, oldest first. */
        val resets: Map<Long, List<ExerciseResetEntity>> = emptyMap(),
        /** Estimated food macros in the range, keyed by day. Empty when nothing was logged. */
        val macros: Map<LocalDate, Metrics.MacroStack> = emptyMap(),
        /** Same days as [macros], with gram totals including optional sub-macros (null = unknown). */
        val macroGrams: Map<LocalDate, Metrics.DayMacroGrams> = emptyMap(),
        /** True once any food entry has ever been estimated; hides the macros card until then. */
        val hasEstimatedFood: Boolean = false,
        /** Every check-in metric, archived ones too, in Day-screen order. */
        val checkIn: List<DailyMetrics.Def> = emptyList(),
        /** Check-in values over the same days as [days]. */
        val checkInValues: List<DailyMetricValueEntity> = emptyList(),
        /** Log metrics' entries over the same days as [checkInValues]. */
        val checkInEntries: List<MetricLogEntryEntity> = emptyList(),
        /** Mondays of deload weeks touching the range. */
        val deloads: Set<LocalDate> = emptySet(),
    ) {
        val resetDates: Map<Long, List<LocalDate>> = resets.mapValues { (_, r) -> r.map { LocalDate.parse(it.date) } }
    }

    data class Training(
        val lifting: List<Metrics.Session>,
        val cardio: List<Cardio.Session>,
        /** Form resets per exercise, oldest first. */
        val resets: Map<Long, List<ExerciseResetEntity>> = emptyMap(),
    ) {
        val resetDates: Map<Long, List<LocalDate>> = resets.mapValues { (_, r) -> r.map { LocalDate.parse(it.date) } }
    }

    /** Every lifting session ever logged; PRs are judged against all of it. */
    val sessions: Flow<List<Metrics.Session>> get() = training.map { it.lifting }

    /** Lifting and cardio sessions, each judged against all of their own history. */
    val training: Flow<Training> = combine(workouts.observeSetRows(), resets.observeAll()) { rows, r ->
        split(rows).copy(resets = r.groupBy { it.exerciseId })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(range: Metrics.Range, today: LocalDate): Flow<Snapshot> =
        days.observeFirstDate().map { it?.let(LocalDate::parse) }.distinctUntilChanged().flatMapLatest { first ->
            val from = range.start(today, first)
            val checkIn = combine(
                dailyMetrics.observeAll(),
                dailyMetrics.observeValuesRange(from.minusDays(6).key(), today.key()),
                dailyMetrics.observeEntriesRange(from.key(), today.key()),
            ) { defs, values, entries -> Triple(defs.map { it.def() }, values, entries) }
            val deloadWeeks = deloads.observeRange(Metrics.weekOf(from).key(), today.key())
                .map { w -> w.mapTo(mutableSetOf(), LocalDate::parse) }
            combine(
                combine(days.observeRange(from.minusDays(6).key(), today.key()), checkIn, deloadWeeks, ::Triple),
                training,
                food.observeMacros(from.key(), today.key()),
                food.observeEstimatedFoodCount(),
            ) { (rows, checkIn, deloadSet), t, macros, foodCount ->
                Snapshot(
                    from, today, rows, t.lifting, t.cardio, t.resets,
                    macros = macros.associate { row ->
                        val d = LocalDate.parse(row.date)
                        d to Metrics.macroKcal(
                            d, row.proteinG, row.carbsG, row.fatG,
                            row.fiberG, row.solubleFiberG, row.insolubleFiberG,
                        )
                    },
                    macroGrams = macros.associate { row ->
                        val d = LocalDate.parse(row.date)
                        d to Metrics.DayMacroGrams(
                            date = d,
                            proteinG = row.proteinG, carbsG = row.carbsG, fatG = row.fatG,
                            fiberG = row.fiberG, solubleFiberG = row.solubleFiberG, insolubleFiberG = row.insolubleFiberG,
                            sugarsG = row.sugarsG, addedSugarsG = row.addedSugarsG, starchG = row.starchG,
                            satFatG = row.satFatG, monoFatG = row.monoFatG, polyFatG = row.polyFatG, transFatG = row.transFatG,
                            cholesterolMg = row.cholesterolMg,
                            omega3G = row.omega3G, omega6G = row.omega6G, omega9G = row.omega9G,
                            hisMg = row.hisMg, ileMg = row.ileMg, leuMg = row.leuMg, lysMg = row.lysMg,
                            metMg = row.metMg, pheMg = row.pheMg, thrMg = row.thrMg, trpMg = row.trpMg,
                            valMg = row.valMg, cysMg = row.cysMg, tyrMg = row.tyrMg,
                            aminoPartial = row.aminoPartial,
                        )
                    },
                    hasEstimatedFood = foodCount > 0,
                    checkIn = checkIn.first,
                    checkInValues = checkIn.second,
                    checkInEntries = checkIn.third,
                    deloads = deloadSet,
                )
            }
        }

    companion object {
        fun split(rows: List<SetRow>): Training {
            val lifting = Metrics.sessions(rows.map {
                Metrics.SetEntry(LocalDate.parse(it.date), it.exerciseId, it.name, it.loggedId, it.weight, it.reps, cardio = it.kind == ExerciseEntity.KIND_CARDIO)
            })
            val cardio = Cardio.sessions(rows.filter { it.kind == ExerciseEntity.KIND_CARDIO }.map {
                Cardio.Piece(
                    LocalDate.parse(it.date), it.exerciseId, it.name, it.loggedId,
                    it.distanceM, it.durationS, it.splitS, it.bestSplitS, it.watts, it.kcal, it.avgHr,
                    Cardio.Style.of(it.cardioStyle),
                )
            })
            return Training(lifting, cardio)
        }
    }
}
