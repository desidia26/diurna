package app.diurna.data

import app.diurna.data.MealJson.Parsed
import app.diurna.domain.NutrientId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MealJsonTest {
    private fun ok(text: String) = MealJson.parse(text) as Parsed.Ok
    private fun problem(text: String) = (MealJson.parse(text) as Parsed.Problem).message

    private val bowl = """
        {
          "diurna_meal": 1,
          "name": "Chicken rice bowl",
          "kcal": 610, "protein_g": 48, "carbs_g": 62, "fat_g": 19,
          "note": "1 container"
        }
    """.trimIndent()

    @Test fun plainMealBecomesASimpleMealDraft() {
        val r = ok(bowl)
        val m = r.meal
        assertEquals(0L, m.id)
        assertEquals("Chicken rice bowl", m.name)
        assertEquals(MealEntity.KIND_SIMPLE, m.kind)
        assertEquals(610, m.kcal)
        assertEquals(48, m.proteinG)
        assertEquals(62, m.carbsG)
        assertEquals(19, m.fatG)
        assertEquals("1 container · ${MealJson.NOTE_TAG}", m.note)
        assertNull(m.fiberG)
        assertNull(m.servingsYield)
        assertNull(m.cookedWeightG)
        assertTrue(r.warnings.isEmpty())
    }

    @Test fun aChatReplyAroundTheJsonIsIgnored() {
        // AI chats wrap JSON in a fenced block with a sentence either side.
        val reply = "Here's the meal for Diurna:\n\n```json\n$bowl\n```\n\nLet me know if you want {changes}."
        assertEquals("Chicken rice bowl", ok(reply).meal.name)
    }

    @Test fun newlinesFlattenedByASingleLineBoxStillParse() {
        assertEquals(610, ok(bowl.replace("\n", "")).meal.kcal)
    }

    @Test fun detailedNutrientsAreKeptAndMissingOnesStayUnknown() {
        val m = ok(
            """{"diurna_meal":1,"name":"Oats","kcal":380,"protein_g":14,"carbs_g":60,"fat_g":8,
               "fiber_g":9,"sat_fat_g":1.6,"cholesterol_mg":0,"leu_mg":1100,"fiber_unknown_key":3,"sugars_g":null}"""
        ).meal
        assertEquals(9, m.fiberG)
        assertEquals(2, m.satFatG) // rounded
        assertEquals(0, m.cholesterolMg) // a real zero, not unknown
        assertEquals(1100, m.leuMg)
        assertNull(m.sugarsG) // null means unknown
        assertNull(m.omega3G)
        assertEquals(MealJson.NOTE_TAG, m.note)
    }

    @Test fun decimalsRoundToWholeNumbers() {
        val m = ok("""{"diurna_meal":1,"name":"X","kcal":610.6,"protein_g":47.5,"carbs_g":62.4,"fat_g":19}""").meal
        assertEquals(611, m.kcal)
        assertEquals(48, m.proteinG)
        assertEquals(62, m.carbsG)
    }

    @Test fun nameAndNoteAreCleanedAndCapped() {
        val long = "a".repeat(500)
        val m = ok("""{"diurna_meal":1,"name":"  Bowl\u0000\n two  ","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0,"note":"$long"}""").meal
        assertEquals("Bowl two", m.name)
        assertTrue(m.note!!.length <= MealJson.MAX_NOTE + MealJson.NOTE_TAG.length + 3)
        assertTrue(m.note!!.endsWith(MealJson.NOTE_TAG))
    }

    @Test fun missingRequiredFieldsAreNamed() {
        assertEquals("The meal has no name.", problem("""{"diurna_meal":1,"kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0}"""))
        assertEquals("The meal has no name.", problem("""{"diurna_meal":1,"name":"  ","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0}"""))
        assertEquals("“protein_g” is missing.", problem("""{"diurna_meal":1,"name":"X","kcal":1,"carbs_g":0,"fat_g":0}"""))
    }

    @Test fun wrongTypesAndImpossibleValuesAreRefused() {
        assertEquals("“kcal” isn't a number.", problem("""{"diurna_meal":1,"name":"X","kcal":"610","protein_g":0,"carbs_g":0,"fat_g":0}"""))
        assertEquals("“fat_g” can't be negative.", problem("""{"diurna_meal":1,"name":"X","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":-1}"""))
        assertEquals("“kcal” is too big (most is 10000).", problem("""{"diurna_meal":1,"name":"X","kcal":20000,"protein_g":0,"carbs_g":0,"fat_g":0}"""))
        assertEquals("“fiber_g” isn't a number.", problem("""{"diurna_meal":1,"name":"X","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0,"fiber_g":true}"""))
        assertEquals("“name” isn't text.", problem("""{"diurna_meal":1,"name":5,"kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0}"""))
    }

    @Test fun versionIsChecked() {
        assertEquals(
            "This was made for a newer Diurna. Update the app, or ask for version 1.",
            problem("""{"diurna_meal":2,"name":"X","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0}"""),
        )
        assertEquals(MealJson.NOT_A_MEAL, problem("""{"name":"X","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0}"""))
    }

    @Test fun brokenOrMissingJsonIsAProblemNotACrash() {
        assertEquals(MealJson.BAD_JSON, problem("""{"diurna_meal":1,"name":"X","kcal":"""))
        assertEquals(MealJson.NOT_A_MEAL, problem("chicken and rice"))
        assertEquals(MealJson.TOO_LONG, problem("{\"diurna_meal\":1,\"note\":\"" + "x".repeat(MealJson.MAX_TEXT) + "\"}"))
    }

    @Test fun aListOfMealsAsksForOneAtATime() {
        assertEquals(MealJson.ONE_AT_A_TIME, problem("```json\n[$bowl, $bowl]\n```"))
    }

    @Test fun caloriesThatDisagreeWithTheMacrosWarnButStillParse() {
        // 48×4 + 62×4 + 19×9 = 611, so 300 is far off.
        val r = ok(bowl.replace("610", "300"))
        assertEquals(300, r.meal.kcal)
        assertEquals(1, r.warnings.size)
        assertTrue(r.warnings.single(), "611" in r.warnings.single())
    }

    @Test fun fiberAdjustedCaloriesDoNotWarn() {
        // Fiber-adjusted: 20×4 + (50−15)×4 + 15×2 + 10×9 = 340; plain 4/4/9 says 370. Both are fine.
        val r = ok("""{"diurna_meal":1,"name":"Lentils","kcal":340,"protein_g":20,"carbs_g":50,"fat_g":10,"fiber_g":15}""")
        assertTrue(r.warnings.isEmpty())
    }

    @Test fun smallMealsAreNotNaggedOverAFewCalories() {
        // 0 + 0 + 1×9 = 9 vs 40: a big ratio but only 31 kcal.
        assertTrue(ok("""{"diurna_meal":1,"name":"Coffee","kcal":40,"protein_g":0,"carbs_g":0,"fat_g":1}""").warnings.isEmpty())
    }

    @Test fun thePromptsOwnExampleParsesCleanly() {
        val r = ok(MealJson.EXAMPLE)
        assertTrue(r.warnings.isEmpty())
        assertTrue(MealJson.EXAMPLE in MealJson.PROMPT)
    }

    @Test fun thePromptNamesEveryKeyTheParserReads() {
        (MealJson.OPTIONAL_KEYS + MealJson.MICRO_KEYS.keys).forEach { assertTrue(it, it in MealJson.PROMPT) }
    }

    @Test fun microsAreOptionalAndKeptAsSentInTheirUnits() {
        val r = ok(
            """{"diurna_meal":1,"name":"Salmon bowl","kcal":620,"protein_g":40,"carbs_g":55,"fat_g":26,
               "sodium_mg":840,"potassium_mg":910.5,"vitamin_b12_ug":2.4,"vitamin_d_ug":0,
               "vitamin_a_rae_ug":null,"folate_dfe_ug":95}"""
        )
        assertEquals(840.0, r.micros[NutrientId.SODIUM]!!, 0.0)
        assertEquals(910.5, r.micros[NutrientId.POTASSIUM]!!, 0.0)
        assertEquals(2.4, r.micros[NutrientId.VITAMIN_B12]!!, 0.0) // not rounded: µg amounts are small
        assertEquals(0.0, r.micros[NutrientId.VITAMIN_D]!!, 0.0) // a real zero
        assertNull(r.micros[NutrientId.VITAMIN_A_RAE]) // null is unknown
        assertNull(r.micros[NutrientId.IRON]) // absent is unknown
        assertEquals(95.0, r.micros[NutrientId.FOLATE_DFE]!!, 0.0)
    }

    @Test fun noMicrosMeansNoneKnown() {
        assertTrue(!ok(bowl).micros.hasAny)
    }

    @Test fun badMicrosAreRefusedByName() {
        val base = """"diurna_meal":1,"name":"X","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0"""
        assertEquals("\u201csodium_mg\u201d isn't a number.", problem("{$base,\"sodium_mg\":\"840\"}"))
        assertEquals("\u201ciron_mg\u201d can't be negative.", problem("{$base,\"iron_mg\":-1}"))
        assertEquals("\u201cvitamin_c_mg\u201d is too big (most is 100000).", problem("{$base,\"vitamin_c_mg\":200000}"))
    }

    @Test fun everyMicronutrientHasAKey() {
        NutrientId.entries.forEach { id -> assertTrue(id.id, MealJson.MICRO_KEYS.values.contains(id)) }
        assertEquals("sodium_mg", MealJson.MICRO_KEYS.entries.first { it.value == NutrientId.SODIUM }.key)
        assertEquals("vitamin_a_rae_ug", MealJson.MICRO_KEYS.entries.first { it.value == NutrientId.VITAMIN_A_RAE }.key)
    }
}
