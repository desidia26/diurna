package app.diurna.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CheckInFocusTest {
    @Test fun unfoldsCheckInAndKeepsOtherFolds() {
        val (folded, _) = CheckInFocus.reveal(setOf("checkin", "food"), emptySet(), null)
        assertEquals(setOf("food"), folded)
    }

    @Test fun opensTheTally() {
        val (_, open) = CheckInFocus.reveal(emptySet(), setOf(3L), 7L)
        assertEquals(setOf(3L, 7L), open)
    }

    @Test fun noTallyLeavesOpenTalliesAlone() {
        val (_, open) = CheckInFocus.reveal(setOf("checkin"), setOf(3L), null)
        assertEquals(setOf(3L), open)
    }
}
