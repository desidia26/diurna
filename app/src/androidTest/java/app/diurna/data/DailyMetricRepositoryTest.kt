package app.diurna.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.diurna.data.LibraryRepository.Result
import app.diurna.domain.DailyMetrics
import app.diurna.domain.DailyMetrics.Def
import app.diurna.domain.DailyMetrics.Kind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DailyMetricRepositoryTest {
    private val t = TestDb()
    private val mon = t.mon
    private val repo = t.dailyMetrics

    @After fun tearDown() = t.close()

    private suspend fun defs() = repo.definitions.first()
    private suspend fun named(name: String) = defs().first { it.name == name }
    private suspend fun values() = repo.observeValues(mon).first()

    @Test fun newInstallsStartWithMoodAndEnergy() = runTest {
        val d = defs()
        assertEquals(listOf("Mood", "Energy"), d.map { it.name })
        assertTrue(d.all { it.kind == Kind.SCALE && it.scaleMax == 5 })
        assertEquals(DailyMetrics.moodWords, d[0].words)
    }

    @Test fun valuesSaveClearAndStayEditableOnFinalizedDays() = runTest {
        val changed = mutableListOf<java.time.LocalDate>()
        repo.onValueChanged = { changed += it }
        val mood = named("Mood").id
        val energy = named("Energy").id
        repo.setValue(mon, mood, 4.0)
        assertFalse("energy still missing", repo.isComplete(mon))
        assertEquals(listOf("Energy"), repo.missing(mon).map { it.name })
        repo.setValue(mon, energy, 5.0)
        assertTrue(repo.isComplete(mon))
        assertTrue("the day exists for Metrics' All range", t.days.observeDay(mon).first() != null)

        t.db.dayDao().finalize(mon.toString(), "06:00", null, null, null, null, null, null)
        repo.setValue(mon, mood, null)
        assertNull(values()[mood])
        assertEquals(5.0, values()[energy]!!.value!!, 0.0)
        repo.setValue(mon, energy, 9.0)
        assertNull("off the scale clears rather than clamps", values()[energy])
        assertEquals(listOf(mon, mon, mon, mon), changed)
    }

    @Test fun eachKindStoresItsOwnValue() = runTest {
        assertEquals(Result.Ok, repo.add(Def(0, "Sleep", Kind.NUMBER, unit = " h ")))
        assertEquals(Result.Ok, repo.add(Def(0, "Meds", Kind.YES_NO)))
        assertEquals(Result.Ok, repo.add(Def(0, "Journal", Kind.TEXT)))
        val sleep = named("Sleep")
        assertEquals("h", sleep.unit)
        assertEquals("added at the end", listOf("Mood", "Energy", "Sleep", "Meds", "Journal"), defs().map { it.name })

        repo.setValue(mon, sleep.id, 7.25)
        repo.setValue(mon, named("Meds").id, 0.0)
        repo.setText(mon, named("Journal").id, "  long walk ")
        repo.setValue(mon, named("Journal").id, 3.0)
        repo.setText(mon, sleep.id, "not a number")
        val v = values()
        assertEquals(7.25, v[sleep.id]!!.value!!, 0.0)
        assertEquals(0.0, v[named("Meds").id]!!.value!!, 0.0)
        assertEquals("long walk", v[named("Journal").id]!!.text)
        assertNull(v[named("Journal").id]!!.value)
        assertNull(v[sleep.id]!!.text)
    }

    @Test fun namesAreUniqueIgnoringCase() = runTest {
        assertTrue(repo.add(Def(0, "mood", Kind.NUMBER)) is Result.Problem)
        assertTrue(repo.add(Def(0, "", Kind.NUMBER)) is Result.Problem)
        val energy = named("Energy")
        assertTrue(repo.update(energy.copy(name = "MOOD")) is Result.Problem)
        assertEquals(Result.Ok, repo.update(energy.copy(name = "Vigour")))
    }

    @Test fun typeAndStepsLockOnceLoggedButRenamingAndRewordingDont() = runTest {
        val mood = named("Mood")
        assertEquals("unlogged: anything goes", Result.Ok, repo.update(mood.copy(scaleMax = 7, words = emptyList())))
        assertEquals(Result.Ok, repo.update(named("Mood").copy(scaleMax = 5, words = DailyMetrics.moodWords)))
        repo.setValue(mon, mood.id, 3.0)
        assertTrue(repo.update(mood.copy(scaleMax = 10, words = emptyList())) is Result.Problem)
        assertTrue(repo.update(mood.copy(kind = Kind.NUMBER)) is Result.Problem)
        val words = listOf("awful", "low", "ok", "good", "great")
        assertEquals(Result.Ok, repo.update(mood.copy(name = "Feeling", words = words)))
        val after = named("Feeling")
        assertEquals(words, after.words)
        assertEquals("history kept", 3.0, values()[after.id]!!.value!!, 0.0)
        assertEquals(1, repo.rows.first().first { it.def.id == mood.id }.days)
    }

    @Test fun archiveHidesFromTheCheckInAndDeleteTakesTheValues() = runTest {
        val mood = named("Mood")
        val energy = named("Energy")
        repo.setValue(mon, mood.id, 3.0)
        repo.setValue(mon, energy.id, 3.0)
        repo.setArchived(energy.id, true, mon)
        assertTrue(named("Energy").archived)
        assertEquals("archived values stay", 3.0, values()[energy.id]!!.value!!, 0.0)
        repo.setValue(t.mon.plusDays(1), mood.id, 4.0)
        assertTrue("archived ones don't hold the check-in open", repo.isComplete(t.mon.plusDays(1)))

        repo.delete(mood.id, mon)
        assertEquals(listOf("Energy"), defs().map { it.name })
        assertNull(values()[mood.id])
        assertEquals(0, t.db.dailyMetricDao().valueCount(mood.id))
    }

    @Test fun moveSwapsNeighbours() = runTest {
        repo.add(Def(0, "Sleep", Kind.NUMBER))
        repo.move(named("Sleep").id, up = true)
        assertEquals(listOf("Mood", "Sleep", "Energy"), defs().map { it.name })
        repo.move(named("Mood").id, up = true)
        assertEquals("nothing above the top", listOf("Mood", "Sleep", "Energy"), defs().map { it.name })
        repo.delete(named("Sleep").id, mon)
        repo.move(named("Energy").id, up = true)
        assertEquals(listOf("Energy", "Mood"), defs().map { it.name })
    }

    // Log metrics.

    private suspend fun addHeadache(): Long {
        assertEquals(Result.Ok, repo.add(Def(0, "Headache", Kind.LOG)))
        return named("Headache").id
    }

    private suspend fun entries(date: java.time.LocalDate = mon) = repo.observeEntries(date).first()

    @Test fun entriesLogManyTimesADayEarliestFirst() = runTest {
        val h = addHeadache()
        val a = repo.addEntry(mon, h, "14:40", null)!!
        val b = repo.addEntry(mon, h, "09:12", "  behind the eyes ")!!
        repo.addEntry(mon.plusDays(1), h, "08:00", null)
        val today = entries()[h]!!
        assertEquals(listOf(b, a), today.map { it.id })
        assertEquals("behind the eyes", today[0].note)
        assertNull(today[1].note)
        assertEquals("the next day's are its own", 1, entries(mon.plusDays(1))[h]!!.size)
        assertTrue("the day exists for Metrics' All range", t.days.observeDay(mon).first() != null)
        assertNull("no value row for a log", values()[h])
    }

    @Test fun entriesOnlyGoOnLogMetricsWithAValidTime() = runTest {
        val h = addHeadache()
        assertNull("mood isn't a log", repo.addEntry(mon, named("Mood").id, "09:00", null))
        assertNull(repo.addEntry(mon, h, "25:00", null))
        assertNull(repo.addEntry(mon, 9999, "09:00", null))
        assertTrue(entries().isEmpty())
        repo.setValue(mon, h, 3.0)
        repo.setText(mon, h, "no")
        assertNull("a log takes no value or text", values()[h])
    }

    @Test fun entriesEditAndDeleteAndStayEditableOnFinalizedDays() = runTest {
        val h = addHeadache()
        val id = repo.addEntry(mon, h, "09:12", null)!!
        t.db.dayDao().finalize(mon.toString(), "06:00", null, null, null, null, null, null)
        assertTrue(repo.updateEntry(id, "10:30", "worse after lunch"))
        assertEquals(DailyMetrics.LogEntry(id, "10:30", "worse after lunch"), entries()[h]!!.single())
        assertFalse("bad time leaves it", repo.updateEntry(id, "10:3", null))
        assertEquals("10:30", entries()[h]!!.single().time)
        val late = repo.addEntry(mon, h, "22:00", null)
        assertTrue("forgot one: finalized days take late entries", late != null)
        repo.deleteEntry(id)
        assertEquals(listOf(late), entries()[h]!!.map { it.id })
        assertFalse("gone", repo.updateEntry(id, "11:00", null))
    }

    @Test fun logsNeverHoldTheCheckInOpen() = runTest {
        val h = addHeadache()
        repo.setValue(mon, named("Mood").id, 3.0)
        repo.setValue(mon, named("Energy").id, 3.0)
        assertTrue("no entries is an answer", repo.isComplete(mon))
        repo.addEntry(mon, h, "09:00", null)
        assertTrue(repo.isComplete(mon))
    }

    @Test fun setupCountsDaysWithEntriesAndLocksTheKind() = runTest {
        val h = addHeadache()
        assertEquals("unlogged: kind can change", Result.Ok, repo.update(named("Headache").copy(kind = Kind.NUMBER)))
        assertEquals(Result.Ok, repo.update(named("Headache").copy(kind = Kind.LOG)))
        repo.addEntry(mon, h, "09:00", null)
        repo.addEntry(mon, h, "15:00", null)
        repo.addEntry(mon.plusDays(2), h, "07:00", null)
        assertEquals("days, not entries", 2, repo.rows.first().first { it.def.id == h }.days)
        assertTrue(repo.update(named("Headache").copy(kind = Kind.TEXT)) is Result.Problem)
        assertEquals(Result.Ok, repo.update(named("Headache").copy(name = "Migraine")))
        assertEquals("history kept", 2, entries()[h]!!.size)
    }

    @Test fun deletingALogTakesItsEntries() = runTest {
        val h = addHeadache()
        repo.addEntry(mon, h, "09:00", null)
        repo.delete(h, mon)
        assertTrue(entries().isEmpty())
        assertEquals(0, t.db.dailyMetricDao().entryCount(h))
    }

    @Test fun tallyAddsEditAndRemove() = runTest {
        assertEquals(Result.Ok, repo.add(Def(0, "Water", Kind.TALLY, unit = "ml", quickAdd = 250.0, goal = 2000.0)))
        val w = named("Water")
        assertEquals(250.0, w.quickAdd!!, 0.0)
        assertEquals(2000.0, w.goal!!, 0.0)
        assertEquals("ml", w.unit)
        suspend fun adds() = repo.observeTallies(mon).first()[w.id].orEmpty()

        val a = repo.addTally(mon, w.id, "16:05", 250.0)!!
        repo.addTally(mon, w.id, "08:10", 500.0)!!
        assertNull("above 0 only", repo.addTally(mon, w.id, "09:00", 0.0))
        assertNull("HH:mm only", repo.addTally(mon, w.id, "9am", 100.0))
        assertNull("mood isn't a tally", repo.addTally(mon, named("Mood").id, "09:00", 1.0))
        assertEquals(listOf("08:10", "16:05"), adds().map { it.time })
        assertEquals(750.0, DailyMetrics.total(adds()), 0.0)
        assertTrue("tally adds aren't log entries", repo.observeEntries(mon).first()[w.id].isNullOrEmpty())
        assertTrue("never holds up the check-in", repo.missing(mon).none { it.id == w.id })

        assertFalse(repo.setTallyAmount(a, 0.0))
        assertFalse(repo.setTallyAmount(a, Double.NaN))
        assertTrue(repo.setTallyAmount(a, 300.0))
        assertFalse(repo.setTallyTime(a, "7:5"))
        assertTrue(repo.setTallyTime(a, "07:05"))
        assertEquals(listOf("07:05" to 300.0, "08:10" to 500.0), adds().map { it.time to it.amount })

        // Logged: settings stay editable, the kind doesn't.
        assertEquals(Result.Ok, repo.update(w.copy(quickAdd = 330.0, goal = null, unit = "cl")))
        assertEquals(330.0, named("Water").quickAdd!!, 0.0)
        assertNull(named("Water").goal)
        assertTrue(repo.update(w.copy(kind = Kind.NUMBER)) is Result.Problem)

        repo.deleteEntry(a)
        assertEquals(1, adds().size)
        repo.delete(w.id, mon)
        assertTrue(adds().isEmpty())
    }

    private suspend fun addMeds(): Long {
        assertEquals(Result.Ok, repo.add(Def(0, "Meds", Kind.YES_NO)))
        return named("Meds").id
    }

    @Test fun toggleAnswerSetsClearsAndSwitches() = runTest {
        val changed = mutableListOf<java.time.LocalDate>()
        repo.onValueChanged = { changed += it }
        val id = addMeds()
        repo.toggleAnswer(mon, id, true)
        assertEquals(1.0, values()[id]!!.value!!, 0.0)
        repo.toggleAnswer(mon, id, true)
        assertNull(values()[id])
        repo.toggleAnswer(mon, id, false)
        assertEquals(0.0, values()[id]!!.value!!, 0.0)
        repo.toggleAnswer(mon, id, true)
        assertEquals(1.0, values()[id]!!.value!!, 0.0)
        assertEquals(listOf(mon, mon, mon, mon), changed)
    }

    @Test fun toggleAnswerUsesTheDateItIsGiven() = runTest {
        val id = addMeds()
        val tue = mon.plusDays(1)
        repo.toggleAnswer(tue, id, true)
        assertTrue(values().isEmpty())
        assertEquals(1.0, repo.observeValues(tue).first()[id]!!.value!!, 0.0)
    }

    @Test fun toggleAnswerIgnoresOtherKinds() = runTest {
        repo.toggleAnswer(mon, named("Mood").id, true)
        assertTrue(values().isEmpty())
    }

    @Test fun archivedMetricsIgnoreWidgetWrites() = runTest {
        val meds = addMeds()
        assertEquals(Result.Ok, repo.add(Def(0, "Water", Kind.TALLY, unit = "ml", quickAdd = 250.0)))
        val water = named("Water").id
        repo.setArchived(meds, true, mon)
        repo.setArchived(water, true, mon)
        repo.toggleAnswer(mon, meds, true)
        assertNull(repo.addTally(mon, water, "09:00", 250.0))
        assertTrue(values().isEmpty())
        assertTrue(repo.observeTallies(mon).first().isEmpty())
    }

    @Test fun widgetRowsFollowValuesAndAdds() = runTest {
        val meds = addMeds()
        assertEquals(Result.Ok, repo.add(Def(0, "Water", Kind.TALLY, unit = "ml", quickAdd = 250.0, goal = 2000.0)))
        val water = named("Water").id
        repo.toggleAnswer(mon, meds, false)
        repo.addTally(mon, water, "09:00", 250.0)
        val rows = repo.observeWidgetRows(mon).first()
        assertEquals(listOf("Meds", "Water"), rows.map { it.name })
        assertEquals(false, (rows[0] as app.diurna.domain.CheckInWidgetRows.YesNo).answer)
        assertEquals("250 / 2000 ml", (rows[1] as app.diurna.domain.CheckInWidgetRows.Tally).total)
    }
}
