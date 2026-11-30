package app.diurna

import android.app.Application
import android.content.Context
import app.diurna.ai.AiProvider
import app.diurna.ai.AiProviderStore
import app.diurna.ai.ApiKeyStore
import app.diurna.ai.ClaudeCardioReader
import app.diurna.ai.ClaudeLabelReader
import app.diurna.ai.ClaudeFoodEstimator
import app.diurna.ai.CardioReader
import app.diurna.ai.LabelReader
import app.diurna.ai.DensityEstimator
import app.diurna.ai.SelectedDensityEstimator
import app.diurna.ai.ClaudeDensityEstimator
import app.diurna.ai.GrokDensityEstimator
import app.diurna.ai.OpenAiCompatDensityEstimator
import app.diurna.ai.NutritionEstimator
import app.diurna.ai.SelectedNutritionEstimator
import app.diurna.ai.ClaudeNutritionEstimator
import app.diurna.ai.GrokNutritionEstimator
import app.diurna.ai.OpenAiCompatNutritionEstimator
import app.diurna.ai.GatewaySettingsStore
import app.diurna.ai.GrokCardioReader
import app.diurna.ai.GrokLabelReader
import app.diurna.ai.SelectedCardioReader
import app.diurna.ai.SelectedLabelReader
import app.diurna.ai.GrokFoodEstimator
import app.diurna.ai.HttpXaiTransport
import app.diurna.ai.OpenAiCompatCardioReader
import app.diurna.ai.OpenAiCompatFoodEstimator
import app.diurna.ai.OpenAiCompatLabelReader
import app.diurna.ai.SelectedFoodEstimator
import app.diurna.ai.EstimateRunner
import app.diurna.ai.EstimateWorker
import app.diurna.ai.NetworkMonitor
import app.diurna.alarm.AlarmScheduler
import app.diurna.checkin.CheckInReminder
import app.diurna.checkin.CheckInWidgetRefresh
import app.diurna.data.AppDatabase
import app.diurna.data.Backups
import app.diurna.data.ChangelogFiles
import app.diurna.data.DataTransfer
import app.diurna.data.ImportApply
import app.diurna.data.DayFinalizer
import app.diurna.data.DailyMetricRepository
import app.diurna.data.DayRepository
import app.diurna.data.NutritionRepository
import app.diurna.data.NutrientRepository
import app.diurna.data.FoodPhotos
import app.diurna.data.FoodPhotoStore
import app.diurna.data.FoodRepository
import app.diurna.data.LibraryRepository
import app.diurna.data.MetricsRepository
import app.diurna.data.PhotoImporter
import app.diurna.ui.SelectedDate
import app.diurna.data.RoutineRepository
import app.diurna.data.SettingsStore
import app.diurna.data.fdc.AminoResolver
import app.diurna.data.fdc.FdcClient
import app.diurna.data.density.IngredientDensityResolver
import app.diurna.data.density.DensityLookupWorker
import app.diurna.data.recipe.RecipeImporter
import app.diurna.data.StepCounter
import app.diurna.data.StepSource
import app.diurna.steps.AndroidStepSensor
import app.diurna.steps.StepSampling
import app.diurna.wallpaper.LockWallpaper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class AppContainer(context: Context) {
    val appContext = context.applicationContext
    val debug = app.diurna.debug.DebugLog(appContext)
    val actions = debug.actions
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.build(context)
    init {
        db.invalidationTracker.addObserver(object : androidx.room.InvalidationTracker.Observer(
            "exercise", "workout_template", "template_exercise", "routine_day", "day", "day_workout", "logged_exercise", "exercise_set", "food_entry", "meal", "recipe_ingredient", "food_photo", "fdc_food_cache", "ingredient_density_cache"
        ) {
            override fun onInvalidated(tables: Set<String>) {
                tables.sorted().forEach { actions.dispatch(app.diurna.debug.Action.Event(app.diurna.debug.Screen.BACKGROUND, "repository.changed.$it", result = app.diurna.debug.Action.Result.OK)) }
            }
        })
    }
    val settings = SettingsStore(context)
    val days = DayRepository(db)
    val dailyMetrics = DailyMetricRepository(db)
    val metrics = MetricsRepository(db)
    val foodPhotos = FoodPhotos(File(context.filesDir, "food-photos"))
    val foodPhotoStore = FoodPhotoStore(db, foodPhotos)
    val food = FoodRepository(db, foodPhotos, foodPhotoStore)
    val photoImporter = PhotoImporter(context, foodPhotos, debug)
    val nutrients = NutrientRepository(db)
    val library = LibraryRepository(db, photoStore = foodPhotoStore, nutrients = nutrients)
    val backups = Backups(context, db, foodPhotos)
    /** What's new entries, read from assets once. */
    val changelog by lazy { ChangelogFiles.load(context.assets) }
    val transfer = DataTransfer(
        backups, foodPhotos,
        versionCode = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt(),
        scratchDir = context.cacheDir,
        stagingDir = File(context.filesDir, ImportApply.STAGING),
    )
    val aiProvider = AiProviderStore(context)
    val gateway = GatewaySettingsStore(context)
    val apiKeys: Map<AiProvider, ApiKeyStore> = AiProvider.entries.associateWith { ApiKeyStore(context, it) }
    val usdaKey = ApiKeyStore.usda(context)
    init { debug.recorder.knownSecrets = { apiKeys.values.mapNotNull { it.get() } + listOfNotNull(usdaKey.get()) } }
    val fdcClient = FdcClient(apiKey = { usdaKey.get() })
    val aminoResolver = AminoResolver(fdcClient, db.fdcFoodCacheDao())
    val network = NetworkMonitor(context)

    private val openAiConfigured: () -> Boolean = {
        gateway.get().openAiBaseUrl.isNotBlank() && gateway.get().openAiModel.isNotBlank()
    }
    private val openAiTransport = HttpXaiTransport {
        gateway.openAiChatEndpoint()
            ?: throw app.diurna.ai.GatewayUrlException("Set a base URL in Setup")
    }
    private val xaiTransport = HttpXaiTransport { gateway.xaiEndpointOrDefault() }

    val foodEstimator = SelectedFoodEstimator({ aiProvider.get() }, mapOf(
        AiProvider.ANTHROPIC to ClaudeFoodEstimator(
            apiKey = { apiKeys.getValue(AiProvider.ANTHROPIC).get() },
            baseUrl = { gateway.anthropicBaseOrNull() },
            supportsImages = { gateway.supportsImages(AiProvider.ANTHROPIC) },
        ),
        AiProvider.XAI to GrokFoodEstimator(
            apiKey = { apiKeys.getValue(AiProvider.XAI).get() },
            modelProvider = { GrokFoodEstimator.DEFAULT_MODEL },
            transportProvider = { xaiTransport },
            supportsImages = { gateway.supportsImages(AiProvider.XAI) },
        ),
        AiProvider.OPENAI_COMPAT to OpenAiCompatFoodEstimator(
            apiKey = { apiKeys.getValue(AiProvider.OPENAI_COMPAT).get() },
            modelProvider = { gateway.get().openAiModel.trim() },
            transportProvider = { openAiTransport },
            supportsImages = { gateway.supportsImages(AiProvider.OPENAI_COMPAT) },
            configured = openAiConfigured,
        ),
    )).let { app.diurna.debug.LoggedFoodEstimator(it, debug) }
    val estimates = EstimateRunner(
        db,
        foodEstimator,
        photo = foodPhotos::read,
        detailed = { settings.detailedNutrition.first() },
        fdcKeyPresent = { usdaKey.get()?.isNotBlank() == true },
        aminoResolver = aminoResolver,
    )
    /** Reads cardio machines' summary screens for pieces, with whichever provider is selected. */
    val cardioReader: CardioReader = SelectedCardioReader({ aiProvider.get() }, mapOf(
        AiProvider.ANTHROPIC to ClaudeCardioReader(
            apiKey = { apiKeys.getValue(AiProvider.ANTHROPIC).get() },
            baseUrl = { gateway.anthropicBaseOrNull() },
            supportsImages = { gateway.supportsImages(AiProvider.ANTHROPIC) },
        ),
        AiProvider.XAI to GrokCardioReader(
            apiKey = { apiKeys.getValue(AiProvider.XAI).get() },
            modelProvider = { GrokFoodEstimator.DEFAULT_MODEL },
            transportProvider = { xaiTransport },
            supportsImages = { gateway.supportsImages(AiProvider.XAI) },
        ),
        AiProvider.OPENAI_COMPAT to OpenAiCompatCardioReader(
            apiKey = { apiKeys.getValue(AiProvider.OPENAI_COMPAT).get() },
            modelProvider = { gateway.get().openAiModel.trim() },
            transportProvider = { openAiTransport },
            supportsImages = { gateway.supportsImages(AiProvider.OPENAI_COMPAT) },
            configured = openAiConfigured,
        ),
    )).let { app.diurna.debug.LoggedCardioReader(it, debug) }
    /** HTTPS schema.org Recipe import; never sees API keys. */
    val recipeImporter: app.diurna.data.recipe.RecipeImportSource =
        app.diurna.debug.LoggedRecipeImporter(RecipeImporter(), actions)
    /** The same import for a link typed in the Day screen's food box; logged under DAY. */
    val dayRecipeImporter: app.diurna.data.recipe.RecipeImportSource =
        app.diurna.debug.LoggedRecipeImporter(RecipeImporter(), actions, screen = app.diurna.debug.Screen.DAY)
    /** Reads Nutrition Facts labels into the meal editor; person confirms before saving. */
    val labelReader: LabelReader = SelectedLabelReader({ aiProvider.get() }, mapOf(
        AiProvider.ANTHROPIC to ClaudeLabelReader(
            apiKey = { apiKeys.getValue(AiProvider.ANTHROPIC).get() },
            baseUrl = { gateway.anthropicBaseOrNull() },
            supportsImages = { gateway.supportsImages(AiProvider.ANTHROPIC) },
        ),
        AiProvider.XAI to GrokLabelReader(
            apiKey = { apiKeys.getValue(AiProvider.XAI).get() },
            transport = xaiTransport,
            supportsImages = { gateway.supportsImages(AiProvider.XAI) },
        ),
        AiProvider.OPENAI_COMPAT to OpenAiCompatLabelReader(
            apiKey = { apiKeys.getValue(AiProvider.OPENAI_COMPAT).get() },
            modelProvider = { gateway.get().openAiModel.trim() },
            transportProvider = { openAiTransport },
            supportsImages = { gateway.supportsImages(AiProvider.OPENAI_COMPAT) },
            configured = openAiConfigured,
        ),
    )).let { app.diurna.debug.LoggedLabelReader(it, debug) }
    /** One-photo package read (label + ingredients) for the confirm screen; the barcode is decoded on the phone. */
    val packageReader: app.diurna.ai.PackageReader = app.diurna.ai.SelectedPackageReader({ aiProvider.get() }, mapOf(
        AiProvider.ANTHROPIC to app.diurna.ai.ClaudePackageReader(
            apiKey = { apiKeys.getValue(AiProvider.ANTHROPIC).get() },
            baseUrl = { gateway.anthropicBaseOrNull() },
            supportsImages = { gateway.supportsImages(AiProvider.ANTHROPIC) },
        ),
        AiProvider.XAI to app.diurna.ai.GrokPackageReader(
            apiKey = { apiKeys.getValue(AiProvider.XAI).get() },
            transport = xaiTransport,
            supportsImages = { gateway.supportsImages(AiProvider.XAI) },
        ),
        AiProvider.OPENAI_COMPAT to app.diurna.ai.OpenAiCompatPackageReader(
            apiKey = { apiKeys.getValue(AiProvider.OPENAI_COMPAT).get() },
            modelProvider = { gateway.get().openAiModel.trim() },
            transportProvider = { openAiTransport },
            supportsImages = { gateway.supportsImages(AiProvider.OPENAI_COMPAT) },
            configured = openAiConfigured,
        ),
    ))

    val densityEstimator: DensityEstimator = SelectedDensityEstimator({ aiProvider.get() }, mapOf(
        AiProvider.ANTHROPIC to ClaudeDensityEstimator(
            apiKey = { apiKeys.getValue(AiProvider.ANTHROPIC).get() },
            baseUrl = { gateway.anthropicBaseOrNull() },
        ),
        AiProvider.XAI to GrokDensityEstimator(
            apiKey = { apiKeys.getValue(AiProvider.XAI).get() },
            modelProvider = { GrokFoodEstimator.DEFAULT_MODEL },
            transportProvider = { xaiTransport },
        ),
        AiProvider.OPENAI_COMPAT to OpenAiCompatDensityEstimator(
            apiKey = { apiKeys.getValue(AiProvider.OPENAI_COMPAT).get() },
            modelProvider = { gateway.get().openAiModel.trim() },
            transportProvider = { openAiTransport },
            configured = openAiConfigured,
        ),
    ))
    val nutritionEstimator: NutritionEstimator = SelectedNutritionEstimator({ aiProvider.get() }, mapOf(
        AiProvider.ANTHROPIC to ClaudeNutritionEstimator(
            apiKey = { apiKeys.getValue(AiProvider.ANTHROPIC).get() },
            baseUrl = { gateway.anthropicBaseOrNull() },
        ),
        AiProvider.XAI to GrokNutritionEstimator(
            apiKey = { apiKeys.getValue(AiProvider.XAI).get() },
            modelProvider = { GrokFoodEstimator.DEFAULT_MODEL },
            transportProvider = { xaiTransport },
        ),
        AiProvider.OPENAI_COMPAT to OpenAiCompatNutritionEstimator(
            apiKey = { apiKeys.getValue(AiProvider.OPENAI_COMPAT).get() },
            modelProvider = { gateway.get().openAiModel.trim() },
            transportProvider = { openAiTransport },
            configured = openAiConfigured,
        ),
    ))
    val densityResolver = IngredientDensityResolver(
        fdc = fdcClient,
        cache = db.ingredientDensityCacheDao(),
        ai = densityEstimator,
        nutritionAi = nutritionEstimator,
        nutritionCache = db.ingredientNutritionCacheDao(),
    )
    val selectedDate = SelectedDate()
    val nutrition = NutritionRepository(db, settings.profile)
    val stepSensor = AndroidStepSensor(context)
    val stepCounter = StepCounter(db, stepSensor, settings, bootedAt = { AndroidStepSensor.bootedAt() })
    val steps: StepSource = stepCounter
    val finalizer = DayFinalizer(db, days, nutrition, steps)
    val routine = RoutineRepository(db, days, finalizer)
    val scheduler = AlarmScheduler(context, days, settings)
    val lockWallpaper = LockWallpaper(context, db, days, nutrition, steps, settings)
    val healthConnectSleep = app.diurna.data.health.HealthConnectSleep(context)
    val sleep = app.diurna.data.SleepRepository(db, healthConnectSleep, settings)

    fun supportsImages(): Boolean = gateway.supportsImages(aiProvider.get())

    init {
        days.onAlarmInputsChanged = { scheduler.reschedule() }
        dailyMetrics.onValueChanged = { if (dailyMetrics.isComplete(it)) CheckInReminder.dismiss(context) }
        food.onPendingEstimates = { EstimateWorker.enqueue(context) }
        food.onReestimate = { details ->
            actions.dispatch(app.diurna.debug.Action.Event(app.diurna.debug.Screen.BACKGROUND, "food.reestimate", result = app.diurna.debug.Action.Result.OK, details = details))
        }
        lockWallpaper.start(appScope)
        CheckInWidgetRefresh.start(this)
    }
    init {
        appScope.launch {
            runCatching { nutrients.backfillFromOffSnapshots() }
        }
    }

}

class DiurnaApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        PackageRename.cleanUpOnce(this) // before the container schedules anything
        // An import confirmed in Setup is swapped in here, before anything opens the database.
        if (ImportApply.forApp(this).applyPending()) ImportApply.markImported(this)
        container = AppContainer(this)
        container.appScope.launch {
            container.settings.ensureSecret()
            container.finalizer.catchUp()
            EstimateWorker.enqueue(this@DiurnaApp) // anything logged while offline
            DensityLookupWorker.enqueue(this@DiurnaApp) // blocked recipe densities
            StepSampling.schedule(this@DiurnaApp)
            CheckInReminder.schedule(this@DiurnaApp)
            container.backups.scheduleDaily()
            container.scheduler.reschedule()
            container.food.sweepPhotos() // photos from abandoned drafts or deleted entries
            app.diurna.sleep.SleepSync.schedule(this@DiurnaApp, container.settings.sleep.first())
        }
    }
}

val Context.container: AppContainer get() = (applicationContext as DiurnaApp).container
