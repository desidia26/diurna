package app.diurna.domain

import app.diurna.data.FoodPhotoEntity
import app.diurna.data.NutrientOwner
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate

/**
 * What an export zip may hold, and how big. An import is a file from outside the app (it may have
 * been edited, truncated or swapped), so every entry is checked by name and size before anything
 * is written, and anything unexpected stops the import.
 */
object ExportArchive {
    const val FORMAT = 1
    /**
     * An export of some days only, for reading (in an AI chat, say), never for moving installs:
     * importing it would replace everything with those days. Apps from before ranged exports refuse
     * it as newer; this one names it.
     */
    const val FORMAT_RANGED = 2
    const val MANIFEST = "manifest.json"
    const val DATABASE = "daybook.db"
    const val SETTINGS = "settings.preferences_pb"
    const val PHOTO_DIR = "food-photos/"

    const val MAX_DATABASE = 256L * 1024 * 1024
    const val MAX_SETTINGS = 1L * 1024 * 1024
    const val MAX_MANIFEST = 4L * 1024
    const val MAX_PHOTOS = 5_000
    const val MAX_TOTAL = 1024L * 1024 * 1024

    enum class Kind { MANIFEST, DATABASE, SETTINGS, PHOTO }

    /**
     * The kind of a zip entry, or null if an export never contains it. Only exact names match, so
     * paths like "../x", "/x" or "food-photos/../x" are refused rather than cleaned up.
     */
    fun kindOf(name: String): Kind? = when {
        name == MANIFEST -> Kind.MANIFEST
        name == DATABASE -> Kind.DATABASE
        name == SETTINGS -> Kind.SETTINGS
        name.startsWith(PHOTO_DIR) && PhotoSizing.FILE_NAME.matches(name.removePrefix(PHOTO_DIR)) -> Kind.PHOTO
        else -> null
    }

    fun maxBytes(kind: Kind): Long = when (kind) {
        Kind.MANIFEST -> MAX_MANIFEST
        Kind.DATABASE -> MAX_DATABASE
        Kind.SETTINGS -> MAX_SETTINGS
        Kind.PHOTO -> PhotoSizing.MAX_BYTES.toLong()
    }

    /** The days a ranged export holds, both ends included. */
    data class Window(val from: LocalDate, val to: LocalDate)

    /** The last [range] up to and including [today]; null for All, which exports everything. */
    fun window(range: Metrics.Range, today: LocalDate): Window? =
        range.days?.let { Window(today.minusDays(it - 1), today) }

    /** A picked window with its ends in order and nothing after [today]; null if it holds no days. */
    fun custom(a: LocalDate, b: LocalDate, today: LocalDate): Window? {
        val from = minOf(a, b)
        val to = minOf(maxOf(a, b), today)
        return if (from > to) null else Window(from, to)
    }

    data class Manifest(
        val format: Int,
        val schema: Int,
        val versionCode: Int,
        val exportedAt: String,
        val from: LocalDate? = null,
        val to: LocalDate? = null,
    )

    fun manifestJson(m: Manifest): String = JSONObject()
        .put("format", m.format).put("schema", m.schema).put("versionCode", m.versionCode).put("exportedAt", m.exportedAt)
        .apply { m.from?.let { put("from", it.toString()) }; m.to?.let { put("to", it.toString()) } }
        .toString()

    /** The manifest, or null if it isn't one this app wrote. */
    fun parseManifest(json: String): Manifest? = try {
        val o = JSONObject(json)
        Manifest(
            o.getInt("format"), o.getInt("schema"), o.getInt("versionCode"), o.getString("exportedAt").take(40),
            o.optDate("from"), o.optDate("to"),
        )
    } catch (_: JSONException) {
        null
    }

    private fun JSONObject.optDate(key: String): LocalDate? =
        optString(key).takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

    sealed interface Problem {
        data object NotAnExport : Problem
        data object Newer : Problem
        data object Damaged : Problem
        /** A ranged export: it holds only these days, so importing it would lose the rest. */
        data class Partial(val from: LocalDate?, val to: LocalDate?) : Problem
    }

    /** Whether an export with this manifest can be imported into an app at [currentSchema]. */
    fun check(m: Manifest?, currentSchema: Int): Problem? = when {
        m == null -> Problem.NotAnExport
        m.format > FORMAT_RANGED -> Problem.Newer
        // Named before the schema check: "it's partial" is the answer whatever version made it.
        m.format == FORMAT_RANGED || m.from != null || m.to != null -> Problem.Partial(m.from, m.to)
        m.schema > currentSchema -> Problem.Newer
        m.format < 1 || m.schema < 1 -> Problem.NotAnExport
        else -> null
    }

    /**
     * Deletes, on a copy of the database, every row dated outside [w]: days with their workouts,
     * sets and food entries (and those entries' photos and nutrients), check-in values, sleep,
     * form resets, and deload weeks that don't touch the window. The library, routine, meals and
     * settings stay, so what's left still reads as a whole. Children go first, since a plain
     * SQLite connection doesn't cascade.
     */
    fun pruneStatements(w: Window): List<String> {
        val outside = "NOT BETWEEN '${w.from}' AND '${w.to}'"
        val oldEntries = "SELECT id FROM food_entry WHERE date $outside"
        val oldWorkouts = "SELECT id FROM day_workout WHERE date $outside"
        return listOf(
            "DELETE FROM exercise_set WHERE logged_exercise_id IN (SELECT id FROM logged_exercise WHERE workout_id IN ($oldWorkouts))",
            "DELETE FROM logged_exercise WHERE workout_id IN ($oldWorkouts)",
            "DELETE FROM day_workout WHERE date $outside",
            "DELETE FROM nutrient_value WHERE owner_kind = '${NutrientOwner.FOOD_ENTRY}' AND owner_id IN ($oldEntries)",
            "DELETE FROM food_photo WHERE owner_type = '${FoodPhotoEntity.OWNER_ENTRY}' AND owner_id IN ($oldEntries)",
            "DELETE FROM food_entry WHERE date $outside",
            "DELETE FROM daily_metric_value WHERE date $outside",
            "DELETE FROM metric_log_entry WHERE date $outside",
            "DELETE FROM sleep_period WHERE date $outside",
            "DELETE FROM exercise_reset WHERE date $outside",
            "DELETE FROM deload_week WHERE monday NOT BETWEEN '${w.from.minusDays(6)}' AND '${w.to}'",
            "DELETE FROM day WHERE date $outside",
        )
    }
}
