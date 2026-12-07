package app.diurna.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.diurna.data.LibraryRepository.Result
import app.diurna.domain.MicronutrientProfile
import app.diurna.domain.NutrientId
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
class MealJsonSaveTest {
    private val t = TestDb()
    private val nutrients = NutrientRepository(t.db)
    private val lib = LibraryRepository(t.db, nutrients = nutrients) { t.now }
    private val mon = t.mon

    @After fun tearDown() = t.close()

    private suspend fun meals() = lib.observeMeals().first()
    private suspend fun food() = t.food.observe(mon).first()
    private val parsed = MealJson.parse(MealJson.EXAMPLE) as MealJson.Parsed.Ok
    private suspend fun mealMicros(id: Long) = nutrients.profile(NutrientOwner.MEAL, id)
    private suspend fun entryMicros(id: Long) = nutrients.profile(NutrientOwner.FOOD_ENTRY, id)

    @Test fun savesAsAPlainMealAndComesBackReadyToLog() = runTest {
        val (r, saved) = lib.saveMealJson(parsed.meal, parsed.micros)
        assertEquals(Result.Ok, r)
        assertEquals(meals().single(), saved)
        assertEquals(MealEntity.KIND_SIMPLE, saved!!.kind)
        assertEquals(4, saved.fiberG)
        lib.logMeal(mon, saved.id)
        assertEquals(610, food().single().kcalLow)
    }

    @Test fun microsAreKeptPerServingAndLoggedTimesServings() = runTest {
        val saved = lib.saveMealJson(parsed.meal, parsed.micros).second!!
        assertEquals(720.0, mealMicros(saved.id)[NutrientId.SODIUM]!!, 0.0)
        assertEquals(2.1, mealMicros(saved.id)[NutrientId.IRON]!!, 1e-9)
        lib.logMeal(mon, saved.id, servings = 2.0)
        val e = entryMicros(food().single().id)
        assertEquals(1440.0, e[NutrientId.SODIUM]!!, 1e-9)
        assertEquals(1380.0, e[NutrientId.POTASSIUM]!!, 1e-9)
        assertEquals(4.2, e[NutrientId.IRON]!!, 1e-9)
        assertNull("unknown stays unknown", e[NutrientId.CALCIUM])
    }

    @Test fun aServingsEditRescalesTheMicros() = runTest {
        val saved = lib.saveMealJson(parsed.meal, parsed.micros).second!!
        lib.logMeal(mon, saved.id)
        lib.setServings(food().single().id, 0.5)
        assertEquals(360.0, entryMicros(food().single().id)[NutrientId.SODIUM]!!, 1e-9)
    }

    @Test fun aMealWithoutMicrosLogsNone() = runTest {
        val saved = lib.saveMealJson(parsed.meal, MicronutrientProfile()).second!!
        lib.logMeal(mon, saved.id)
        assertFalse(entryMicros(food().single().id).hasAny)
    }

    @Test fun replacingReplacesNumbersAndMicrosButNotWhatWasLogged() = runTest {
        val first = lib.saveMealJson(parsed.meal, parsed.micros).second!!
        lib.logMeal(mon, first.id)
        val entryId = food().single().id
        val (r, replaced) = lib.saveMealJson(parsed.meal.copy(id = first.id, kcal = 650, fiberG = null), MicronutrientProfile())
        assertEquals(Result.Ok, r)
        assertEquals(first.id, replaced!!.id)
        assertEquals(650, meals().single().kcal)
        assertNull(meals().single().fiberG)
        assertFalse("a re-paste without micros clears them", mealMicros(first.id).hasAny)
        assertEquals(610, food().single().kcalLow)
        assertEquals(720.0, entryMicros(entryId)[NutrientId.SODIUM]!!, 1e-9)
    }

    @Test fun aTakenNameIsRefusedNotMerged() = runTest {
        val shake = MealEntity(name = "Premier protein shake", kcal = 160, proteinG = 30, carbsG = 5, fatG = 3)
        lib.saveMeal(shake)
        val (r, saved) = lib.saveMealJson(shake.copy(kcal = 1), parsed.micros)
        assertTrue(r is Result.Problem)
        assertNull(saved)
        assertEquals(160, meals().single().kcal)
        assertFalse(mealMicros(meals().single().id).hasAny)
    }
}
