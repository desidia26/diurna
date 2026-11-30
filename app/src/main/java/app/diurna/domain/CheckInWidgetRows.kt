package app.diurna.domain

import app.diurna.domain.DailyMetrics.Kind

/** What the home-screen check-in widget shows: the active yes/no and tally metrics, nothing else. */
object CheckInWidgetRows {
    sealed interface Row { val metricId: Long; val name: String }

    /** [answer] is null until today's check-in has one. */
    data class YesNo(override val metricId: Long, override val name: String, val answer: Boolean?) : Row

    /** [total] reads "500 ml" or "5 / 8 gl"; [amount] is what the add button logs. */
    data class Tally(
        override val metricId: Long, override val name: String, val total: String, val addLabel: String, val amount: Double,
    ) : Row

    const val EMPTY = "Add a yes/no or tally metric in Setup → Check-in"

    /**
     * The rows that fit [maxLines] lines (at least one), and how many are left out. When some are,
     * the last line is kept for the "N more" link.
     */
    fun fit(rows: List<Row>, maxLines: Int): Pair<List<Row>, Int> {
        val lines = maxLines.coerceAtLeast(1)
        if (rows.size <= lines) return rows to 0
        val shown = rows.take(lines - 1)
        return shown to rows.size - shown.size
    }

    fun more(hidden: Int) = "$hidden more · open app"

    fun rows(
        defs: List<DailyMetrics.Def>,
        values: Map<Long, DailyMetrics.Value>,
        tallies: Map<Long, List<DailyMetrics.TallyEntry>>,
    ): List<Row> = defs.filter { !it.archived }.mapNotNull { d ->
        when (d.kind) {
            Kind.YES_NO -> YesNo(d.id, d.name, values[d.id]?.value?.let { it == 1.0 })
            Kind.TALLY -> {
                val sum = DailyMetrics.total(tallies[d.id].orEmpty())
                val total = d.goal?.let { "${DailyMetrics.number(sum)} / ${DailyMetrics.amount(d, it)}" } ?: DailyMetrics.amount(d, sum)
                val amount = DailyMetrics.quickAmount(d)
                Tally(d.id, d.name, total, "+${DailyMetrics.number(amount)}", amount)
            }
            else -> null
        }
    }
}
