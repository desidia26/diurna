package app.diurna.ui

import app.diurna.AppContainer
import app.diurna.ai.AiProvider
import app.diurna.ai.BackfillWorkState
import app.diurna.ai.DetailBackfill
import app.diurna.ai.DetailBackfillRunner
import app.diurna.ai.DetailBackfillWorker
import app.diurna.ai.GatewaySettings
import app.diurna.data.DataTransfer
import app.diurna.data.LibraryRepository.Result
import app.diurna.domain.DailyMetrics
import app.diurna.data.ImportApply
import app.diurna.data.ImportFailed
import app.diurna.data.SettingsStore
import app.diurna.domain.ExportArchive
import app.diurna.domain.Metrics
import android.net.Uri
import app.diurna.wallpaper.LockStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.LocalDateTime

val TEST_FAILED: LocalDateTime = LocalDateTime.MIN

@OptIn(ExperimentalCoroutinesApi::class)
class SetupViewModel(private val c: AppContainer) : ScreenViewModel(c.actions) {
    val porchSecret = c.settings.porchSecret.state(null)
    val porchConfirmed = c.settings.porchConfirmed.state(false)
    /** Null until read, so Needs attention doesn't flash "scan your porch code" on every open. */
    val porchConfirmedKnown = c.settings.porchConfirmed.map<Boolean, Boolean?> { it }.state(null)
    val armed = c.scheduler.state
    val lockWallpaper = c.settings.lockWallpaper.state(false)

    suspend fun isPorchCode(code: String): Boolean = code == c.settings.secret()
    fun confirmPorchCode() = io("setup.confirm_porch_code") { c.settings.setConfirmed(); c.scheduler.reschedule() }
    fun replacePorchCode() = io("setup.replace_porch_code") { c.settings.newSecret(); c.scheduler.reschedule() }
    fun refreshAlarm() = io("setup.refresh_alarm") { c.scheduler.reschedule() }

    /** When the pending test alarm rings; null if none, or [TEST_FAILED] if it couldn't be set. */
    val testAlarmAt = MutableStateFlow<LocalDateTime?>(null)
    fun testAlarm() { testAlarmAt.value = c.scheduler.scheduleTest() ?: TEST_FAILED }

    // Targets
    val profileDraft = c.settings.profileDraft.state(SettingsStore.ProfileDraft())
    // Follows the date, so leaving the app open past midnight shows the new day's targets.
    val todayTargets = minuteTicker.map { it.toLocalDate() }.distinctUntilChanged()
        .flatMapLatest { c.nutrition.observeTargets(it) }.state(null)
    fun saveProfile(d: SettingsStore.ProfileDraft) = io("setup.save_profile") {
        c.finalizer.catchUp() // finished days keep the targets they had
        c.settings.saveProfile(d)
    }

    // Steps
    val stepGoal = c.settings.stepGoal.state(10_000)
    fun setStepGoal(goal: Int) = io("setup.set_step_goal") { c.settings.setStepGoal(goal) }
    val stepSensorPresent get() = c.stepSensor.present()
    val stepsPermitted = MutableStateFlow(false)
    val todaySteps = MutableStateFlow<Long?>(null)
    /** Re-checks permission and takes a look; run on resume and after the permission prompt. */
    fun refreshSteps() = io("setup.refresh_steps") {
        stepsPermitted.value = c.stepSensor.permitted()
        todaySteps.value = c.steps.stepsOn(java.time.LocalDate.now())
    }

    // Sleep
    val sleepOn = c.settings.sleep.state(false)
    val sleepOrigin = c.settings.sleepOrigin.state(null)
    val sleepStatus = c.settings.sleepStatus.state(null)
    /** Apps that wrote sleep in the last 30 days, most nights first. */
    val sleepOrigins = c.sleep.observeOrigins()
        .map { list -> list.map { it.origin to it.nights } }.state(emptyList())
    /** The last three days' nights, for Setup's "last night" line. */
    val recentSleep = minuteTicker.map { it.toLocalDate() }.distinctUntilChanged()
        .flatMapLatest { c.sleep.observe(it.minusDays(2), it) }.state(emptyList())
    val sleepReading = MutableStateFlow(false)
    fun setSleep(on: Boolean) = io("setup.set_sleep") {
        c.settings.setSleep(on)
        app.diurna.sleep.SleepSync.schedule(c.appContext, on)
        if (on) readSleep()
    }
    fun setSleepOrigin(origin: String?) = io("setup.set_sleep_origin") { c.settings.setSleepOrigin(origin) }
    fun readSleepNow() = io("setup.read_sleep") { readSleep() }
    private suspend fun readSleep() {
        sleepReading.value = true
        try { app.diurna.sleep.SleepSync.run(c) } finally { sleepReading.value = false }
    }

    // Check-in metrics
    val dailyMetrics = c.dailyMetrics.rows.state(emptyList())
    suspend fun addMetric(def: DailyMetrics.Def): Result = c.dailyMetrics.add(def)
    suspend fun updateMetric(def: DailyMetrics.Def): Result = c.dailyMetrics.update(def)
    fun setMetricArchived(id: Long, archived: Boolean) = io("setup.set_metric_archived") { c.dailyMetrics.setArchived(id, archived, LocalDate.now()) }
    fun deleteMetric(id: Long) = io("setup.delete_metric") { c.dailyMetrics.delete(id, LocalDate.now()) }
    fun moveMetric(id: Long, up: Boolean) = io("setup.move_metric") { c.dailyMetrics.move(id, up) }

    /** What's new entries for Setup's card and page, newest first. */
    val changelog = c.changelog

    // Backups
    val lastBackup = c.backups.last
    fun backupNow() = io("setup.backup_now") { c.backups.backupNow() }

    // Export and import
    /** The result of the last export or a failed import, in plain words; null when there's nothing to say. */
    val transferMessage = MutableStateFlow<String?>(null)
    /** An import that has been checked and waits for the person to confirm replacing everything. */
    val stagedImport = MutableStateFlow<DataTransfer.Staged?>(null)
    /** True right after an import was applied, until dismissed: API keys need entering again. */
    val justImported = MutableStateFlow(ImportApply.takeImported(c.appContext))
    fun dismissImported() { justImported.value = false }

    /** Which days Export takes: [exportCustom] when one was picked, otherwise this preset (All by default). */
    val exportPreset = MutableStateFlow(Metrics.Range.ALL)
    val exportCustom = MutableStateFlow<ExportArchive.Window?>(null)
    fun setExportPreset(range: Metrics.Range) { exportPreset.value = range; exportCustom.value = null }
    fun setExportCustom(a: LocalDate, b: LocalDate) { ExportArchive.custom(a, b, LocalDate.now())?.let { exportCustom.value = it } }
    fun exportWindow(): ExportArchive.Window? = exportCustom.value ?: ExportArchive.window(exportPreset.value, LocalDate.now())

    // Fixed when the file picker opens, so the file's name and contents agree even across midnight.
    private var exporting: ExportArchive.Window? = null
    fun exportFileName(): String = exportWindow().let { exporting = it; DataTransfer.fileName(window = it) }

    fun export(uri: Uri) = io("setup.export") {
        val window = exporting
        transferMessage.value = runCatching {
            c.appContext.contentResolver.openOutputStream(uri)?.use { c.transfer.export(it, window) } ?: error("no file")
        }.fold(
            { window?.let { "Exported ${spanText(it.from, it.to)}" } ?: "Exported" },
            { "Export failed. Try again, or pick another place to save it." },
        )
    }

    fun stageImport(uri: Uri) = io("setup.stage_import") {
        transferMessage.value = null
        try {
            stagedImport.value = c.appContext.contentResolver.openInputStream(uri)?.use { c.transfer.stage(it) }
                ?: throw ImportFailed(ExportArchive.Problem.Damaged)
        } catch (e: ImportFailed) {
            transferMessage.value = when (e.problem) {
                ExportArchive.Problem.NotAnExport -> "That file isn't a Diurna export."
                ExportArchive.Problem.Newer -> "That export is from a newer version of Diurna. Update the app first."
                ExportArchive.Problem.Damaged -> "That export is damaged and can't be read."
                is ExportArchive.Problem.Partial ->
                    "That export holds only some days" + (spanText(e.problem.from, e.problem.to)?.let { " ($it)" } ?: "") +
                        ", so importing it would lose the rest. Import an export of everything instead."
            }
        }
    }

    fun cancelImport() {
        c.transfer.discard()
        stagedImport.value = null
    }

    /** Backs up what's here, then restarts into the imported data. */
    fun commitImport() = io("setup.commit_import") {
        c.transfer.commit()
        DataTransfer.restart(c.appContext)
    }

    // Food estimates
    val aiProvider = c.aiProvider.selected
    val gateway = c.gateway.snapshot
    fun apiKeyLastFour(provider: AiProvider) = c.apiKeys.getValue(provider).lastFour
    fun setAiProvider(provider: AiProvider) = io("setup.set_ai_provider") {
        if (provider == c.aiProvider.get()) return@io
        c.aiProvider.set(provider)
        // Entries that failed on the old provider (e.g. no key) get a try on the new one.
        if (providerReady(provider)) c.food.retryFailedEstimates()
    }
    fun setApiKey(provider: AiProvider, key: String) = io("setup.set_api_key") {
        if (key.isBlank()) return@io
        c.apiKeys.getValue(provider).set(key)
        if (provider == c.aiProvider.get()) c.food.retryFailedEstimates() // entries that failed for lack of a key
    }
    fun clearApiKey(provider: AiProvider) = io("setup.clear_api_key") { c.apiKeys.getValue(provider).clear() }

    // USDA FoodData Central (amino acids)
    val usdaKeyLastFour = c.usdaKey.lastFour
    fun setUsdaKey(key: String) = io("setup.set_usda_key") {
        if (key.isBlank()) return@io
        c.usdaKey.set(key)
    }
    fun clearUsdaKey() = io("setup.clear_usda_key") { c.usdaKey.clear() }

    fun saveGateway(transform: (GatewaySettings) -> GatewaySettings) = io("setup.save_gateway") {
        c.gateway.update(transform)
        if (providerReady(c.aiProvider.get())) c.food.retryFailedEstimates()
    }

    private fun providerReady(provider: AiProvider): Boolean = when (provider) {
        AiProvider.OPENAI_COMPAT -> {
            val g = c.gateway.get()
            g.openAiBaseUrl.isNotBlank() && g.openAiModel.isNotBlank()
        }
        else -> c.apiKeys.getValue(provider).get() != null
    }

    val lockStyle = c.settings.lockStyle.state(LockStyle.AUTO)
    fun setLockStyle(style: LockStyle) = io("setup.set_lock_style") { c.settings.setLockStyle(style) } // the wallpaper's collector redraws
    suspend fun lockPreview(style: LockStyle) = withContext(Dispatchers.Default) { c.lockWallpaper.preview(style, 360) }

    fun setLockWallpaper(enabled: Boolean) = io("setup.set_lock_wallpaper") {
        c.settings.setLockWallpaper(enabled) // turning on: the wallpaper's own collector redraws
        if (!enabled) c.lockWallpaper.disable()
    }

    // Detail backfill (sub-macros / aminos for past entries)
    val backfillState = DetailBackfillWorker.observe(c.appContext).state(BackfillWorkState.Idle as BackfillWorkState)
    val backfillPreview = MutableStateFlow<DetailBackfill.Preview?>(null)
    var backfillRange: DetailBackfill.Range = DetailBackfill.Range.lastDays(LocalDate.now())
        private set

    fun setBackfillRange(range: DetailBackfill.Range) {
        backfillRange = range
        refreshBackfillPreview()
    }

    fun refreshBackfillPreview() = io("setup.refresh_backfill_preview") {
        val runner = DetailBackfillRunner(
            db = c.db,
            estimator = c.foodEstimator,
            photo = c.foodPhotos::read,
            fdcKeyPresent = { c.usdaKey.get()?.isNotBlank() == true },
            aminoResolver = c.aminoResolver,
        )
        backfillPreview.value = runner.preview(backfillRange.fromKey(), backfillRange.toKey())
    }

    fun startBackfill() {
        DetailBackfillWorker.enqueue(c.appContext, backfillRange.fromKey(), backfillRange.toKey())
    }

    fun cancelBackfill() {
        DetailBackfillWorker.cancel(c.appContext)
    }
}

/** "Sep 7 – Dec 2, 2026" (the year once when both ends share it; one date for one day), or null without both ends. */
fun spanText(from: LocalDate?, to: LocalDate?): String? {
    if (from == null || to == null) return null
    val full = java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy")
    val short = java.time.format.DateTimeFormatter.ofPattern("MMM d")
    return if (from == to) to.format(full)
    else if (from.year == to.year) "${from.format(short)} – ${to.format(full)}" else "${from.format(full)} – ${to.format(full)}"
}
