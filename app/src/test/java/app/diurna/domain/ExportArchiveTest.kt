package app.diurna.domain

import app.diurna.domain.ExportArchive.Kind
import app.diurna.domain.ExportArchive.Manifest
import app.diurna.domain.ExportArchive.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExportArchiveTest {
    private val photo = "0f8fad5b-d9cb-469f-a165-70867728950e.jpg"

    @Test fun knownNamesOnly() {
        assertEquals(Kind.MANIFEST, ExportArchive.kindOf("manifest.json"))
        assertEquals(Kind.DATABASE, ExportArchive.kindOf("daybook.db"))
        assertEquals(Kind.SETTINGS, ExportArchive.kindOf("settings.preferences_pb"))
        assertEquals(Kind.PHOTO, ExportArchive.kindOf("food-photos/$photo"))
        listOf(
            "../daybook.db", "/daybook.db", "food-photos/../daybook.db", "food-photos/../../x.jpg",
            "food-photos/", "food-photos/evil.jpg", "food-photos/sub/$photo", "daybook.db-wal", "Daybook.db",
        ).forEach { assertNull(it, ExportArchive.kindOf(it)) }
    }

    @Test fun eachKindHasACap() {
        assertEquals(PhotoSizing.MAX_BYTES.toLong(), ExportArchive.maxBytes(Kind.PHOTO))
        assertEquals(ExportArchive.MAX_DATABASE, ExportArchive.maxBytes(Kind.DATABASE))
    }

    @Test fun manifestRoundTrips() {
        val m = Manifest(1, 15, 113, "2026-10-28T09:30")
        assertEquals(m, ExportArchive.parseManifest(ExportArchive.manifestJson(m)))
    }

    @Test fun badManifestsAreNotExports() {
        assertNull(ExportArchive.parseManifest("not json"))
        assertNull(ExportArchive.parseManifest("""{"format":1}"""))
        assertEquals(Problem.NotAnExport, ExportArchive.check(null, 15))
        assertEquals(Problem.NotAnExport, ExportArchive.check(Manifest(1, 0, 1, "x"), 15))
    }

    @Test fun olderSchemasImportAndNewerOnesDont() {
        assertNull(ExportArchive.check(Manifest(1, 9, 61, "x"), 15))
        assertNull(ExportArchive.check(Manifest(1, 15, 113, "x"), 15))
        assertEquals(Problem.Newer, ExportArchive.check(Manifest(1, 16, 120, "x"), 15))
        assertEquals(Problem.Newer, ExportArchive.check(Manifest(3, 15, 120, "x"), 15))
    }

    private val sep7: LocalDate = LocalDate.parse("2026-09-07")
    private val dec2: LocalDate = LocalDate.parse("2026-12-02")

    @Test fun rangedManifestRoundTrips() {
        val m = Manifest(ExportArchive.FORMAT_RANGED, 26, 400, "2026-12-02T10:00", sep7, dec2)
        assertEquals(m, ExportArchive.parseManifest(ExportArchive.manifestJson(m)))
    }

    @Test fun fullManifestCarriesNoRange() {
        val json = ExportArchive.manifestJson(Manifest(1, 26, 400, "x"))
        assertTrue(json, "from" !in json && "to\"" !in json)
    }

    @Test fun rangedExportsAreNeverImported() {
        val partial = Problem.Partial(sep7, dec2)
        assertEquals(partial, ExportArchive.check(Manifest(2, 26, 400, "x", sep7, dec2), 26))
        // Named as partial even when a newer app made it, since updating wouldn't help.
        assertEquals(partial, ExportArchive.check(Manifest(2, 30, 500, "x", sep7, dec2), 26))
        // A range alone is enough, whatever the format says.
        assertEquals(partial, ExportArchive.check(Manifest(1, 26, 400, "x", sep7, dec2), 26))
        assertEquals(Problem.Partial(null, null), ExportArchive.check(Manifest(2, 26, 400, "x"), 26))
    }

    @Test fun unreadableRangeDatesAreDropped() {
        val m = ExportArchive.parseManifest("""{"format":2,"schema":26,"versionCode":1,"exportedAt":"x","from":"soon","to":"2026-12-02"}""")
        assertEquals(Manifest(2, 26, 1, "x", null, dec2), m)
    }

    @Test fun presetsEndTodayAndAllIsEverything() {
        assertEquals(ExportArchive.Window(LocalDate.parse("2026-11-05"), dec2), ExportArchive.window(Metrics.Range.W4, dec2))
        assertEquals(dec2.minusDays(83), ExportArchive.window(Metrics.Range.W12, dec2)!!.from)
        assertEquals(dec2.minusDays(364), ExportArchive.window(Metrics.Range.Y1, dec2)!!.from)
        assertNull(ExportArchive.window(Metrics.Range.ALL, dec2))
    }

    @Test fun customWindowsAreOrderedAndStopToday() {
        assertEquals(ExportArchive.Window(sep7, dec2), ExportArchive.custom(dec2, sep7, dec2))
        assertEquals(ExportArchive.Window(sep7, dec2), ExportArchive.custom(sep7, dec2.plusDays(10), dec2))
        assertEquals(ExportArchive.Window(dec2, dec2), ExportArchive.custom(dec2, dec2, dec2))
        assertNull(ExportArchive.custom(dec2.plusDays(1), dec2.plusDays(5), dec2))
    }

    @Test fun pruningCoversEveryDatedTable() {
        val sql = ExportArchive.pruneStatements(ExportArchive.Window(sep7, dec2))
        listOf(
            "exercise_set", "logged_exercise", "day_workout", "nutrient_value", "food_photo", "food_entry",
            "daily_metric_value", "metric_log_entry", "sleep_period", "exercise_reset", "deload_week", "day",
        ).forEach { t -> assertTrue(t, sql.any { it.startsWith("DELETE FROM $t ") }) }
        assertTrue("days go last", sql.last().startsWith("DELETE FROM day "))
        // A deload week that starts before the window still covers its first days.
        assertTrue(sql.any { "'2026-09-01' AND '2026-12-02'" in it && "deload_week" in it })
    }
}
