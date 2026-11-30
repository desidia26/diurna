package app.diurna.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The evening check-in's metrics: what a definition and a value may be, and how they read. */
object DailyMetrics {
    enum class Kind(val key: String, val label: String) {
        SCALE("scale", "Scale"), NUMBER("number", "Number"), YES_NO("yesno", "Yes / no"), TEXT("text", "Text"),
        /** Any number of timed entries a day (headaches, symptoms): logged as they happen, not rated. */
        LOG("log", "Log"),
        /** Timed adds with an amount, summed per day (water, coffees). A day with none is 0. */
        TALLY("tally", "Tally");

        companion object {
            // An unknown kind is shown as text: never charted, never holding up the reminder.
            fun of(key: String): Kind = entries.firstOrNull { it.key == key } ?: TEXT
        }
    }

    data class Def(
        val id: Long,
        val name: String,
        val kind: Kind,
        val scaleMax: Int = DEFAULT_STEPS,
        /** Scale only: empty, or one per step (blank where a step has no word). */
        val words: List<String> = emptyList(),
        /** Number and tally. */
        val unit: String? = null,
        val archived: Boolean = false,
        /** Tally only: the one-tap amount; null means 1. */
        val quickAdd: Double? = null,
        /** Tally only: a daily target, drawn as a bar on Day and a line on Metrics. */
        val goal: Double? = null,
    )

    data class Value(val value: Double? = null, val text: String? = null)

    /** One entry of a log metric: when it happened that day, and an optional note. */
    data class LogEntry(val id: Long, val time: String, val note: String? = null)

    /** One add to a tally metric: when, and how much. */
    data class TallyEntry(val id: Long, val time: String, val amount: Double)

    const val NAME_MAX = 40
    const val WORD_MAX = 16
    const val UNIT_MAX = 12
    const val TEXT_MAX = 2000
    /** A line or two about one entry; a log isn't a journal. */
    const val NOTE_MAX = 280
    private val TIME = Regex("([01]\\d|2[0-3]):[0-5]\\d")
    const val DEFAULT_STEPS = 5
    val SCALE_STEPS = 3..10
    /** Bigger than anything a person tracks daily; stops a stray paste becoming a chart's whole y-axis. */
    const val NUMBER_LIMIT = 1_000_000.0

    // The seeded two keep the words they've had since v5, so ratings mean the same thing over months.
    const val MOOD_KEY = "mood"
    const val ENERGY_KEY = "energy"
    val moodWords = listOf("rough", "meh", "fine", "good", "great")
    val energyWords = listOf("drained", "low", "okay", "good", "high")

    fun parseWords(stored: String?): List<String> =
        stored?.split('\n')?.map { it.trim() }?.takeIf { w -> w.any { it.isNotEmpty() } } ?: emptyList()

    /** Null when no step has a word. */
    fun joinWords(words: List<String>): String? =
        words.map { cleanLine(it) }.takeIf { w -> w.any { it.isNotEmpty() } }?.joinToString("\n")

    /** Trimmed, single-spaced, on one line. */
    fun cleanLine(s: String): String = s.trim().replace(Regex("\\s+"), " ")

    /** What's wrong with a definition, in plain words; null when it can be saved. */
    fun problem(def: Def, otherNames: Collection<String>): String? {
        val name = cleanLine(def.name)
        return when {
            name.isEmpty() -> "Give it a name."
            name.length > NAME_MAX -> "Keep the name to $NAME_MAX characters."
            otherNames.any { it.equals(name, ignoreCase = true) } -> "There's already a metric called $name."
            def.kind == Kind.SCALE && def.scaleMax !in SCALE_STEPS -> "A scale has ${SCALE_STEPS.first} to ${SCALE_STEPS.last} steps."
            def.kind == Kind.SCALE && def.words.isNotEmpty() && def.words.size != def.scaleMax -> "Give each step a word, or leave them all blank."
            def.kind == Kind.SCALE && def.words.any { cleanLine(it).length > WORD_MAX } -> "Keep each word to $WORD_MAX characters."
            (def.kind == Kind.NUMBER || def.kind == Kind.TALLY) && (def.unit?.let(::cleanLine)?.length ?: 0) > UNIT_MAX -> "Keep the unit to $UNIT_MAX characters."
            def.kind == Kind.TALLY && def.quickAdd != null && cleanAmount(def.quickAdd) == null -> "Quick add must be a number above 0."
            def.kind == Kind.TALLY && def.goal != null && cleanAmount(def.goal) == null -> "The goal must be a number above 0."
            else -> null
        }
    }

    /** A value that fits the metric, or null (stored as not filled in). */
    fun cleanValue(def: Def, v: Double?): Double? {
        if (v == null || !v.isFinite()) return null
        return when (def.kind) {
            Kind.SCALE -> v.roundToInt().takeIf { it in 1..def.scaleMax }?.toDouble()
            Kind.NUMBER -> v.takeIf { abs(it) <= NUMBER_LIMIT }
            Kind.YES_NO -> v.takeIf { it == 0.0 || it == 1.0 }
            Kind.TEXT, Kind.LOG, Kind.TALLY -> null
        }
    }

    /** A tally add, quick add or goal: above 0 and under [NUMBER_LIMIT]; null otherwise. */
    fun cleanAmount(v: Double?): Double? = v?.takeIf { it.isFinite() && it > 0 && it <= NUMBER_LIMIT }

    fun quickAmount(def: Def): Double = def.quickAdd ?: 1.0

    fun total(entries: List<TallyEntry>): Double = entries.sumOf { it.amount }

    /** "1500 ml", or "60" with no unit. */
    fun amount(def: Def, v: Double): String = listOfNotNull(number(v), def.unit?.ifBlank { null }).joinToString(" ")

    /** A tally row's second line: "4 adds · last 16:05", or "none yet" ("none" on a past day). */
    fun tallyLine(entries: List<TallyEntry>, today: Boolean): String {
        val last = entries.maxOfOrNull { it.time } ?: return if (today) "none yet" else "none"
        return "${entries.size} ${if (entries.size == 1) "add" else "adds"} · last $last"
    }

    /** Each day's total across [from]..[to], 0 on days with no adds; dates outside don't count. */
    fun dailyTotals(adds: List<Pair<LocalDate, Double>>, from: LocalDate, to: LocalDate): List<Double> {
        val byDay = adds.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        return days(from, to).map { byDay[it] ?: 0.0 }
    }

    /**
     * Per Monday-to-Sunday week touching [from]..[to], the average a day: its total over the days of
     * that week inside the range, so a part week at either end isn't diluted by days it doesn't show.
     */
    fun weeklyDailyAverages(adds: List<Pair<LocalDate, Double>>, from: LocalDate, to: LocalDate): List<Double> =
        days(from, to).zip(dailyTotals(adds, from, to)).groupBy({ Metrics.weekOf(it.first) }, { it.second })
            .toSortedMap().values.map { it.sum() / it.size }

    fun cleanText(s: String?): String? = s?.trim()?.take(TEXT_MAX)?.ifEmpty { null }

    fun filled(def: Def, v: Value?): Boolean = if (def.kind == Kind.TEXT) v?.text != null else v?.value != null

    fun word(def: Def, v: Double?): String? = v?.let { def.words.getOrNull(it.roundToInt() - 1) }?.ifEmpty { null }

    /** Up to two decimals, no trailing zeros: 7.5, 8, 0.25. */
    fun number(v: Double): String {
        val hundredths = (v * 100).roundToLong()
        if (hundredths % 100 == 0L) return (hundredths / 100).toString()
        return "%.2f".format(v).trimEnd('0')
    }

    /** "4 good", "7.5 h", "yes", or the text; null when not filled in. */
    fun display(def: Def, v: Value?): String? = when (def.kind) {
        Kind.TEXT -> v?.text
        else -> v?.value?.let { n ->
            when (def.kind) {
                Kind.SCALE -> listOfNotNull(n.roundToInt().toString(), word(def, n)).joinToString(" ")
                Kind.NUMBER -> listOfNotNull(number(n), def.unit?.ifBlank { null }).joinToString(" ")
                else -> if (n == 1.0) "yes" else "no"
            }
        }
    }

    /** "HH:mm" on the 24-hour clock, or null. */
    fun cleanTime(s: String?): String? = s?.trim()?.takeIf { TIME.matches(it) }

    /** Trimmed and capped at [NOTE_MAX]; null when blank. */
    fun cleanNote(s: String?): String? = s?.trim()?.take(NOTE_MAX)?.trimEnd()?.ifEmpty { null }

    /** Earliest first; entries at the same minute keep the order they were logged in. */
    fun ordered(entries: List<LogEntry>): List<LogEntry> = entries.sortedWith(compareBy({ it.time }, { it.id }))

    /** "09:12 · after coffee", or "14:40" with no note. */
    fun entryLine(e: LogEntry): String = listOfNotNull(e.time, e.note).joinToString(" · ")

    /** Entries per day across [from]..[to], zero on days with none; dates outside don't count. */
    fun dailyCounts(dates: List<LocalDate>, from: LocalDate, to: LocalDate): List<Int> {
        val byDay = dates.groupingBy { it }.eachCount()
        return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.map { byDay[it] ?: 0 }.toList()
    }

    /** Entries per Monday-to-Sunday week touching [from]..[to]; days outside the range don't count. */
    fun weeklyCounts(dates: List<LocalDate>, from: LocalDate, to: LocalDate): List<Int> {
        val byWeek = dates.filter { it in from..to }.groupingBy { Metrics.weekOf(it) }.eachCount()
        return generateSequence(Metrics.weekOf(from)) { it.plusWeeks(1) }.takeWhile { it <= to }.map { byWeek[it] ?: 0 }.toList()
    }

    /** Active metrics still waiting for a value. Text is optional, so it never holds the check-in open. */
    fun missing(defs: List<Def>, values: Map<Long, Value>): List<Def> =
        defs.filter { !it.archived && it.kind != Kind.TEXT && it.kind != Kind.LOG && it.kind != Kind.TALLY && !filled(it, values[it.id]) }

    fun complete(defs: List<Def>, values: Map<Long, Value>): Boolean = missing(defs, values).isEmpty()

    /** The folded card: "Mood 4 good · Energy not rated · Headache 2", or "Not rated yet". */
    fun summary(
        defs: List<Def>, values: Map<Long, Value>, logCounts: Map<Long, Int> = emptyMap(), tallyTotals: Map<Long, Double> = emptyMap(),
    ): String {
        val active = defs.filter { !it.archived }
        fun count(d: Def) = if (d.kind == Kind.LOG) logCounts[d.id] ?: 0 else 0
        fun tally(d: Def) = if (d.kind == Kind.TALLY) tallyTotals[d.id] ?: 0.0 else 0.0
        if (active.none { filled(it, values[it.id]) || count(it) > 0 || tally(it) > 0 }) return "Not rated yet"
        return active.mapNotNull { d ->
            val v = values[d.id]
            when {
                d.kind == Kind.LOG -> "${d.name} ${count(d)}".takeIf { count(d) > 0 }
                // Nothing added is a real 0, not a gap.
                d.kind == Kind.TALLY -> "${d.name} ${amount(d, tally(d))}"
                d.kind == Kind.TEXT -> "${d.name} written".takeIf { filled(d, v) }
                filled(d, v) -> "${d.name} ${display(d, v)}"
                else -> "${d.name} not rated"
            }
        }.joinToString(" · ")
    }

    /**
     * Per day across [from]..[to], yes days a week over the trailing 7 days: yes answers scaled by
     * 7 / answered, so a skipped check-in doesn't read as a no. Null while the window has fewer than
     * [Metrics.AVG_MIN_POINTS] answers. One point per day at every range, so it lines up with the
     * other check-in charts.
     */
    fun rollingYesDays(values: Map<LocalDate, Double>, from: LocalDate, to: LocalDate): List<Double?> =
        days(from, to).map { d ->
            val window = (0L until 7L).mapNotNull { values[d.minusDays(it)] }
            if (window.size >= Metrics.AVG_MIN_POINTS) 7.0 * window.count { it == 1.0 } / window.size else null
        }

    /** Per day across [from]..[to], whether it was answered yes. */
    fun yesDays(values: Map<LocalDate, Double>, from: LocalDate, to: LocalDate): List<Boolean> =
        days(from, to).map { values[it] == 1.0 }

    /** Days from the latest yes on or before [to] up to [to]; null when there's none. */
    fun daysSinceYes(values: Map<LocalDate, Double>, to: LocalDate): Int? =
        values.filter { it.value == 1.0 && it.key <= to }.keys.maxOrNull()
            ?.let { ChronoUnit.DAYS.between(it, to).toInt() }

    private fun days(from: LocalDate, to: LocalDate) = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.toList()
}
