package app.diurna.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.RenameColumn
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import app.diurna.domain.DailyMetrics

@Database(
    entities = [
        ExerciseEntity::class,
        WorkoutTemplateEntity::class,
        TemplateExerciseEntity::class,
        RoutineDayEntity::class,
        DayEntity::class,
        DayWorkoutEntity::class,
        LoggedExerciseEntity::class,
        ExerciseSetEntity::class,
        FoodEntryEntity::class,
        MealEntity::class,
        RecipeIngredientEntity::class,
        FoodPhotoEntity::class,
        FdcFoodCacheEntity::class,
        IngredientDensityCacheEntity::class,
        IngredientNutritionCacheEntity::class,
        DailyMetricEntity::class,
        DailyMetricValueEntity::class,
        NutrientValueEntity::class,
        DeloadWeekEntity::class,
        MetricLogEntryEntity::class,
        SleepPeriodEntity::class,
        ExerciseResetEntity::class,
    ],
    version = 26,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2, spec = AppDatabase.Migration1To2::class),
        // v3: saved meals, meal entries with servings, hideable exercises.
        AutoMigration(from = 2, to = 3),
        // v4: each day's step count.
        AutoMigration(from = 3, to = 4),
        // v5: mood and energy ratings.
        AutoMigration(from = 4, to = 5),
        // v6 is data only: see MIGRATION_5_6.
        // v7: barcodes on saved meals.
        AutoMigration(from = 6, to = 7),
        // v8: an optional photo on food entries.
        AutoMigration(from = 7, to = 8),
        // v9: cardio exercises (exercise.kind) and their pieces' distance, time, split, power, energy, HR.
        AutoMigration(from = 8, to = 9),
        // v10: detailed nutrition on meals and food entries (fiber, sugars, starch, lipid breakdown).
        AutoMigration(from = 9, to = 10),
        // v11: amino acids (mg) on meals/food entries + FDC ingredient cache.
        AutoMigration(from = 10, to = 11),
        // v12: meal.kind + servings_yield + cooked_weight_g; recipe_ingredient snapshots.
        AutoMigration(from = 11, to = 12),
        // v13: restaurant_name + nutrition_source on meal.
        AutoMigration(from = 12, to = 13),
        // v14: barcode + OFF snapshot on food_entry; OFF snapshot on meal.
        AutoMigration(from = 13, to = 14),
        // v15: food_photo gallery (data copy of food_entry.photo is in MIGRATION_14_15).
        // v16: ingredient density / grams-per-each lookup cache.
        AutoMigration(from = 15, to = 16),
        // v17: a standing note on each exercise (#45).
        AutoMigration(from = 16, to = 17),
        // v18 is idempotent: see MIGRATION_17_18 (g_per_ml + nutrition cache, and
        // exercise.note when upgrading from an earlier #48 preview build at v17).
        // v19: check-in metrics defined in Setup; mood and energy move into them (MIGRATION_18_19).
        // v20: extensible micronutrient amounts (nutrient_value).
        AutoMigration(from = 19, to = 20),
        // v21: one-photo capture columns on meal + recipe_ingredient (all nullable; unknown stays null).
        AutoMigration(from = 20, to = 21),
        // v22: deload weeks, one row per marked Monday.
        AutoMigration(from = 21, to = 22),
        // v23: log metrics' timed entries.
        AutoMigration(from = 22, to = 23),
        // v24: sleep sessions read from Health Connect (#117).
        AutoMigration(from = 23, to = 24),
        // v25: tally metrics: an amount on each add (metric_log_entry), and a quick add and goal on the metric.
        AutoMigration(from = 24, to = 25),
        // v26: form resets, which restart an exercise's records.
        AutoMigration(from = 25, to = 26),
    ],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dayDao(): DayDao
    abstract fun exerciseDao(): ExerciseDao
    abstract fun routineDao(): RoutineDao
    abstract fun workoutDao(): WorkoutDao
    abstract fun foodDao(): FoodDao
    abstract fun mealDao(): MealDao
    abstract fun recipeIngredientDao(): RecipeIngredientDao
    abstract fun foodPhotoDao(): FoodPhotoDao
    abstract fun fdcFoodCacheDao(): FdcFoodCacheDao
    abstract fun ingredientDensityCacheDao(): IngredientDensityCacheDao
    abstract fun ingredientNutritionCacheDao(): IngredientNutritionCacheDao
    abstract fun dailyMetricDao(): DailyMetricDao
    abstract fun nutrientValueDao(): NutrientValueDao
    abstract fun deloadDao(): DeloadDao
    abstract fun sleepDao(): SleepDao
    abstract fun exerciseResetDao(): ExerciseResetDao

    /** v2: food estimates, body weight, finalized-day snapshots. The v1 estimate columns were never written. */
    @DeleteColumn(tableName = "food_entry", columnName = "kcal_estimate")
    @RenameColumn(tableName = "food_entry", fromColumnName = "estimate_source", toColumnName = "estimate_model")
    class Migration1To2 : AutoMigrationSpec

    companion object {
        const val DEFAULT_ALARM = "06:30"
        /** Kept from the app's first name, like the app id; renaming it would orphan everyone's data. */
        const val NAME = "daybook.db"

        /** Every weekday exists from the start, at the default alarm with no workout. */
        val seedRoutine = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                for (weekday in 1..7) {
                    db.execSQL(
                        "INSERT INTO routine_day (weekday, alarm_time, template_id) VALUES (?, ?, NULL)",
                        arrayOf<Any>(weekday, DEFAULT_ALARM),
                    )
                }
            }
        }

        /** A new install starts with Mood and Energy; upgrades get them from [MIGRATION_18_19]. */
        val seedCheckIn = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = seedCheckInMetrics(db)
        }

        private fun seedCheckInMetrics(db: SupportSQLiteDatabase) {
            for ((i, m) in listOf(
                Triple("Mood", DailyMetrics.MOOD_KEY, DailyMetrics.moodWords),
                Triple("Energy", DailyMetrics.ENERGY_KEY, DailyMetrics.energyWords),
            ).withIndex()) {
                db.execSQL(
                    "INSERT INTO daily_metric (name, kind, scale_max, words, unit, `key`, position, archived) " +
                        "VALUES (?, ?, 5, ?, NULL, ?, ?, 0)",
                    arrayOf<Any>(m.first, DailyMetrics.Kind.SCALE.key, DailyMetrics.joinWords(m.third)!!, m.second, i),
                )
            }
        }

        /**
         * v19: check-in metrics. Seeds Mood and Energy and copies every day's ratings into them.
         * day.mood and day.energy are left in place, unread, until this has run everywhere.
         */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(CREATE_DAILY_METRIC)
                db.execSQL(CREATE_DAILY_METRIC_NAME_INDEX)
                db.execSQL(CREATE_DAILY_METRIC_VALUE)
                db.execSQL(CREATE_DAILY_METRIC_VALUE_INDEX)
                seedCheckInMetrics(db)
                for (column in listOf(DailyMetrics.MOOD_KEY, DailyMetrics.ENERGY_KEY)) {
                    db.execSQL(
                        "INSERT INTO daily_metric_value (date, metric_id, value, text) " +
                            "SELECT date, (SELECT id FROM daily_metric WHERE `key` = '$column'), $column, NULL " +
                            "FROM day WHERE $column BETWEEN 1 AND 5"
                    )
                }
            }
        }

        /** Runs on every open, so existing installs pick up new seed exercises too. */
        val seedCatalog = object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) = seedExercises(db)
        }

        /**
         * v6: "Leg curl" becomes "Seated leg curl", now that "Lying leg curl" is in the catalog too.
         * A rename keeps the id, so logged sessions and routines follow. Skipped if a
         * "Seated leg curl" already exists, so two exercises never end up with one name.
         */

        /**
         * v15: multi-photo gallery. Copies existing food_entry.photo rows into food_photo
         * (owner_type=entry, position=0). food_entry.photo stays as the primary photo.
         */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `food_photo` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`owner_type` TEXT NOT NULL, " +
                        "`owner_id` INTEGER NOT NULL, " +
                        "`file_name` TEXT NOT NULL, " +
                        "`position` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_food_photo_owner_type_owner_id` " +
                        "ON `food_photo` (`owner_type`, `owner_id`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_food_photo_file_name` ON `food_photo` (`file_name`)"
                )
                db.execSQL(
                    "INSERT INTO food_photo (owner_type, owner_id, file_name, position) " +
                        "SELECT 'entry', id, photo, 0 FROM food_entry " +
                        "WHERE photo IS NOT NULL AND length(photo) > 0"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE exercise SET name = 'Seated leg curl' WHERE name = 'Leg curl' COLLATE NOCASE " +
                        "AND NOT EXISTS (SELECT 1 FROM exercise WHERE name = 'Seated leg curl' COLLATE NOCASE)"
                )
            }
        }

        /**
         * v18: recipe_ingredient.g_per_ml + ingredient_nutrition_cache (#48), and exercise.note (#45)
         * when missing. Idempotent so both a #45 v17 device (note only) and Larry's build-142 v17
         * (g_per_ml + nutrition cache, no note) end up at the same schema.
         */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!columnExists(db, "exercise", "note")) {
                    db.execSQL("ALTER TABLE `exercise` ADD COLUMN `note` TEXT")
                }
                if (!columnExists(db, "recipe_ingredient", "g_per_ml")) {
                    db.execSQL("ALTER TABLE `recipe_ingredient` ADD COLUMN `g_per_ml` REAL")
                }
                if (!tableExists(db, "ingredient_nutrition_cache")) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `ingredient_nutrition_cache` (" +
                            "`normalized_name` TEXT NOT NULL, " +
                            "`source` TEXT NOT NULL, " +
                            "`fdc_id` INTEGER, " +
                            "`kcal_per_100` INTEGER NOT NULL, " +
                            "`protein_g_per_100` INTEGER NOT NULL, " +
                            "`carbs_g_per_100` INTEGER NOT NULL, " +
                            "`fat_g_per_100` INTEGER NOT NULL, " +
                            "`fiber_g_per_100` INTEGER, " +
                            "`sugars_g_per_100` INTEGER, " +
                            "`basis` TEXT, " +
                            "`description` TEXT, " +
                            "`cached_at` INTEGER NOT NULL, " +
                            "`retry_after` INTEGER, " +
                            "PRIMARY KEY(`normalized_name`))"
                    )
                }
            }
        }

        private fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean =
            db.query(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                arrayOf(table),
            ).use { it.moveToFirst() }

        private fun columnExists(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
            db.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIdx) == column) return true
                }
            }
            return false
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .addMigrations(MIGRATION_5_6, MIGRATION_14_15, MIGRATION_17_18, MIGRATION_18_19)
                .addCallback(seedRoutine)
                .addCallback(seedCheckIn)
                .addCallback(seedCatalog)
                .build()
    }
}

// Room's own CREATE statements for v19 (app/schemas/.../19.json), so the migrated schema validates.
private const val CREATE_DAILY_METRIC = "CREATE TABLE IF NOT EXISTS `daily_metric` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
    "`name` TEXT NOT NULL, `kind` TEXT NOT NULL, `scale_max` INTEGER, `words` TEXT, `unit` TEXT, `key` TEXT, " +
    "`position` INTEGER NOT NULL, `archived` INTEGER NOT NULL DEFAULT 0)"
private const val CREATE_DAILY_METRIC_NAME_INDEX = "CREATE UNIQUE INDEX IF NOT EXISTS `index_daily_metric_name` ON `daily_metric` (`name`)"
private const val CREATE_DAILY_METRIC_VALUE = "CREATE TABLE IF NOT EXISTS `daily_metric_value` (`date` TEXT NOT NULL, `metric_id` INTEGER NOT NULL, " +
    "`value` REAL, `text` TEXT, PRIMARY KEY(`date`, `metric_id`), FOREIGN KEY(`metric_id`) REFERENCES `daily_metric`(`id`) " +
    "ON UPDATE NO ACTION ON DELETE CASCADE )"
private const val CREATE_DAILY_METRIC_VALUE_INDEX = "CREATE INDEX IF NOT EXISTS `index_daily_metric_value_metric_id` ON `daily_metric_value` (`metric_id`)"
