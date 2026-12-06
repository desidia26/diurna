package app.diurna.data

import app.diurna.data.recipe.cleanText
import app.diurna.domain.MacroEnergy
import app.diurna.domain.MicronutrientProfile
import app.diurna.domain.NutrientId
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A meal pasted into the food box as JSON: from an AI chat planning meal prep, usually, but any
 * source will do. The JSON is the source of truth: the numbers are kept as sent, never looked up or re-estimated.
 * One object is one container as eaten, so it becomes a plain meal: no ingredients, no batch.
 * The text is untrusted: strict types, capped sizes, and anything unknown ignored.
 */
object MealJson {
    const val VERSION = 1
    const val NOTE_TAG = "Added from JSON"
    const val MAX_TEXT = 20_000
    const val MAX_NAME = 120
    const val MAX_NOTE = 200

    const val NOT_A_MEAL = "That isn't a Diurna meal. Library → Meals has a prompt that asks an AI chat for the right JSON."
    const val BAD_JSON = "The meal's JSON is broken or cut off. Copy all of it again."
    const val TOO_LONG = "That's too long to be one meal."
    const val ONE_AT_A_TIME = "That's a list of meals. Paste one meal at a time."

    sealed interface Parsed {
        /**
         * [meal] is an unsaved draft (id 0); [micros] are per serving, as sent; [warnings] are worth
         * a look but don't block saving.
         */
        data class Ok(val meal: MealEntity, val micros: MicronutrientProfile, val warnings: List<String>) : Parsed
        data class Problem(val message: String) : Parsed
    }

    private class Field(val key: String, val max: Int, val set: (MealEntity, Int?) -> MealEntity)

    private const val MAX_KCAL = 10_000
    private const val MAX_G = 2_000
    private const val MAX_MG = 100_000

    private val OPTIONAL = listOf(
        Field("fiber_g", MAX_G) { m, v -> m.copy(fiberG = v) },
        Field("soluble_fiber_g", MAX_G) { m, v -> m.copy(solubleFiberG = v) },
        Field("insoluble_fiber_g", MAX_G) { m, v -> m.copy(insolubleFiberG = v) },
        Field("sugars_g", MAX_G) { m, v -> m.copy(sugarsG = v) },
        Field("added_sugars_g", MAX_G) { m, v -> m.copy(addedSugarsG = v) },
        Field("starch_g", MAX_G) { m, v -> m.copy(starchG = v) },
        Field("sat_fat_g", MAX_G) { m, v -> m.copy(satFatG = v) },
        Field("mono_fat_g", MAX_G) { m, v -> m.copy(monoFatG = v) },
        Field("poly_fat_g", MAX_G) { m, v -> m.copy(polyFatG = v) },
        Field("trans_fat_g", MAX_G) { m, v -> m.copy(transFatG = v) },
        Field("cholesterol_mg", MAX_MG) { m, v -> m.copy(cholesterolMg = v) },
        Field("omega3_g", MAX_G) { m, v -> m.copy(omega3G = v) },
        Field("omega6_g", MAX_G) { m, v -> m.copy(omega6G = v) },
        Field("omega9_g", MAX_G) { m, v -> m.copy(omega9G = v) },
        Field("his_mg", MAX_MG) { m, v -> m.copy(hisMg = v) },
        Field("ile_mg", MAX_MG) { m, v -> m.copy(ileMg = v) },
        Field("leu_mg", MAX_MG) { m, v -> m.copy(leuMg = v) },
        Field("lys_mg", MAX_MG) { m, v -> m.copy(lysMg = v) },
        Field("met_mg", MAX_MG) { m, v -> m.copy(metMg = v) },
        Field("phe_mg", MAX_MG) { m, v -> m.copy(pheMg = v) },
        Field("thr_mg", MAX_MG) { m, v -> m.copy(thrMg = v) },
        Field("trp_mg", MAX_MG) { m, v -> m.copy(trpMg = v) },
        Field("val_mg", MAX_MG) { m, v -> m.copy(valMg = v) },
        Field("cys_mg", MAX_MG) { m, v -> m.copy(cysMg = v) },
        Field("tyr_mg", MAX_MG) { m, v -> m.copy(tyrMg = v) },
    )
    val OPTIONAL_KEYS: List<String> = OPTIONAL.map { it.key }

    /** Vitamins and minerals, keyed with their unit ("sodium_mg", "vitamin_b12_ug") so none is guessed. */
    val MICRO_KEYS: Map<String, NutrientId> = NutrientId.entries.associateBy { "${it.id}_${it.unit.wire}" }
    private const val MAX_MICRO = 100_000

    private class Bad(message: String) : Exception(message)

    fun parse(text: String): Parsed {
        if (text.length > MAX_TEXT) return Parsed.Problem(TOO_LONG)
        val obj = when (val root = firstJsonValue(text)) {
            null -> return Parsed.Problem(if (text.contains('{')) BAD_JSON else NOT_A_MEAL)
            is JSONArray -> return Parsed.Problem(ONE_AT_A_TIME)
            is JSONObject -> root
            else -> return Parsed.Problem(NOT_A_MEAL)
        }
        return try {
            build(obj)
        } catch (e: Bad) {
            Parsed.Problem(e.message!!)
        }
    }

    /** The first JSON object or array in [text]; words or code fences around it are skipped. */
    private fun firstJsonValue(text: String): Any? {
        val brace = text.indexOf('{').takeIf { it >= 0 } ?: return null
        // A list counts only when it opens straight onto an object: "[{...}, {...}]".
        val bracket = Regex("""\[\s*\{""").find(text)?.range?.first?.takeIf { it < brace }
        return try {
            JSONTokener(text.substring(bracket ?: brace)).nextValue()
        } catch (_: JSONException) {
            null
        }
    }

    private fun build(o: JSONObject): Parsed {
        when (val v = o.opt("diurna_meal")) {
            null -> throw Bad(NOT_A_MEAL)
            is Number -> if (v.toDouble() != VERSION.toDouble()) {
                throw Bad("This was made for a newer Diurna. Update the app, or ask for version $VERSION.")
            }
            else -> throw Bad(NOT_A_MEAL)
        }
        val name = cleanText(text(o, "name") ?: "", MAX_NAME).ifEmpty { throw Bad("The meal has no name.") }
        val note = text(o, "note")?.let { cleanText(it, MAX_NOTE) }?.ifEmpty { null }
        var meal = MealEntity(
            name = name,
            kcal = required(o, "kcal", MAX_KCAL),
            proteinG = required(o, "protein_g", MAX_G),
            carbsG = required(o, "carbs_g", MAX_G),
            fatG = required(o, "fat_g", MAX_G),
            note = listOfNotNull(note, NOTE_TAG).joinToString(" · "),
            kind = MealEntity.KIND_SIMPLE,
        )
        OPTIONAL.forEach { f -> meal = f.set(meal, number(o, f.key, f.max)) }
        // Micros keep their decimals: a serving's B12 or vitamin D is a few µg.
        val micros = MicronutrientProfile.fromPairs(
            MICRO_KEYS.mapNotNull { (key, id) -> decimal(o, key, MAX_MICRO)?.let { id to it } },
        )
        return Parsed.Ok(meal, micros, listOfNotNull(energyWarning(meal)))
    }

    private fun text(o: JSONObject, key: String): String? = when (val v = o.opt(key)) {
        null, JSONObject.NULL -> null
        is String -> v
        else -> throw Bad("“$key” isn't text.")
    }

    private fun required(o: JSONObject, key: String, max: Int): Int =
        number(o, key, max) ?: throw Bad("“$key” is missing.")

    /** A whole number in 0..[max] (decimals round), or null when absent / null, which means unknown. */
    private fun number(o: JSONObject, key: String, max: Int): Int? =
        decimal(o, key, max)?.roundToInt()?.also { if (it > max) tooBig(key, max) }

    /** A number in 0..[max], or null when absent / null, which means unknown. */
    private fun decimal(o: JSONObject, key: String, max: Int): Double? {
        val v = when (val raw = o.opt(key)) {
            null, JSONObject.NULL -> return null
            is Number -> raw.toDouble()
            else -> throw Bad("“$key” isn't a number.")
        }
        if (!v.isFinite()) throw Bad("“$key” isn't a number.")
        if (v < 0) throw Bad("“$key” can't be negative.")
        if (v >= max + 0.5) tooBig(key, max)
        return v
    }

    private fun tooBig(key: String, max: Int): Nothing = throw Bad("“$key” is too big (most is $max).")

    /**
     * Calories far from what the macros make, by either the plain 4/4/9 count or the fiber-adjusted
     * one ([MacroEnergy]), since labels and models use both. Small gaps on small meals are ignored.
     */
    private fun energyWarning(m: MealEntity): String? {
        val plain = m.proteinG * 4 + m.carbsG * 4 + m.fatG * 9
        val adjusted = MacroEnergy.kcal(m.proteinG, m.carbsG, m.fatG, m.fiberG, m.solubleFiberG, m.insolubleFiberG).total.roundToInt()
        fun close(expected: Int): Boolean {
            val gap = abs(m.kcal - expected)
            return gap <= 50 || gap <= expected * 0.15
        }
        if (close(plain) || close(adjusted)) return null
        return "Calories (${m.kcal}) don't match the macros (about $plain kcal). Check them in the chat before saving."
    }

    /** One container's worth, as the prompt's example; a test keeps it parsing without warnings. */
    val EXAMPLE = """
        {
          "diurna_meal": 1,
          "name": "Chicken rice bowl",
          "kcal": 610,
          "protein_g": 48,
          "carbs_g": 62,
          "fat_g": 19,
          "fiber_g": 4,
          "sodium_mg": 720,
          "potassium_mg": 690,
          "iron_mg": 2.1,
          "note": "1 container · chicken thigh, jasmine rice, broccoli, teriyaki"
        }
    """.trimIndent()

    /** Copied from Library → Meals and pasted into an AI chat once. */
    val PROMPT = """
        |When I ask for a meal "for Diurna", reply with one JSON object in a ```json code block, for ONE container (one serving) exactly as I'll eat it. Example:
        |
        |$EXAMPLE
        |
        |Rules:
        |- "diurna_meal" is always 1. "name" is short and unique, so I can find it again in my saved meals.
        |- Required: "name", "kcal", "protein_g", "carbs_g", "fat_g". Whole numbers. Carbs are total carbs, fiber included.
        |- Optional, only when you're confident; leave a key out rather than guess: ${OPTIONAL_KEYS.joinToString(", ")}. Keys ending _g are grams, _mg milligrams.
        |- Optional vitamins and minerals, same rule: ${MICRO_KEYS.keys.joinToString(", ")}. _ug is micrograms; decimals are fine. Vitamin A is RAE and folate is DFE.
        |- "note" is one short line: the portion and the main ingredients.
        |- Several meals: one code block per meal, so I can paste them one at a time.
        |- Work the numbers out from the actual ingredients and amounts we discussed, for the cooked portion in one container.
    """.trimMargin()
}
