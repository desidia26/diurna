package app.diurna.data

import app.diurna.data.ClaudeMeal.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeMealTest {
    private fun ok(text: String) = ClaudeMeal.parse(text) as Parsed.Ok
    private fun problem(text: String) = (ClaudeMeal.parse(text) as Parsed.Problem).message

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
        assertEquals("1 container · ${ClaudeMeal.NOTE_TAG}", m.note)
        assertNull(m.fiberG)
        assertNull(m.servingsYield)
        assertNull(m.cookedWeightG)
        assertTrue(r.warnings.isEmpty())
    }

    @Test fun claudesUsualReplyAroundTheJsonIsIgnored() {
        // Claude wraps JSON in a fenced block with a sentence either side.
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
        assertEquals(ClaudeMeal.NOTE_TAG, m.note)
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
        assertTrue(m.note!!.length <= ClaudeMeal.MAX_NOTE + ClaudeMeal.NOTE_TAG.length + 3)
        assertTrue(m.note!!.endsWith(ClaudeMeal.NOTE_TAG))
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
            "This was made for a newer Diurna. Update the app, or ask Claude for version 1.",
            problem("""{"diurna_meal":2,"name":"X","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0}"""),
        )
        assertEquals(ClaudeMeal.NOT_A_MEAL, problem("""{"name":"X","kcal":1,"protein_g":0,"carbs_g":0,"fat_g":0}"""))
    }

    @Test fun brokenOrMissingJsonIsAProblemNotACrash() {
        assertEquals(ClaudeMeal.BAD_JSON, problem("""{"diurna_meal":1,"name":"X","kcal":"""))
        assertEquals(ClaudeMeal.NOT_A_MEAL, problem("chicken and rice"))
        assertEquals(ClaudeMeal.TOO_LONG, problem("{\"diurna_meal\":1,\"note\":\"" + "x".repeat(ClaudeMeal.MAX_TEXT) + "\"}"))
    }

    @Test fun aListOfMealsAsksForOneAtATime() {
        assertEquals(ClaudeMeal.ONE_AT_A_TIME, problem("```json\n[$bowl, $bowl]\n```"))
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
        val r = ok(ClaudeMeal.EXAMPLE)
        assertTrue(r.warnings.isEmpty())
        assertTrue(ClaudeMeal.EXAMPLE in ClaudeMeal.PROMPT)
    }

    @Test fun thePromptNamesEveryKeyTheParserReads() {
        ClaudeMeal.OPTIONAL_KEYS.forEach { assertTrue(it, it in ClaudeMeal.PROMPT) }
    }
}
