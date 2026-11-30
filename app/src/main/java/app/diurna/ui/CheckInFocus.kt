package app.diurna.ui

/** What opening Day at the Check-in card (from the reminder or the widget) changes in the Day screen's folds. */
internal object CheckInFocus {
    const val KEY = "checkin"

    /** Check-in unfolded, other cards left as they were, and [tallyId]'s adds open when one was tapped. */
    fun reveal(folded: Set<String>, openTallies: Set<Long>, tallyId: Long?): Pair<Set<String>, Set<Long>> =
        (folded - KEY) to (if (tallyId == null) openTallies else openTallies + tallyId)
}
