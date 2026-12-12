package cz.vymak.lampyris.widget

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cz.vymak.lampyris.LampyrisApp
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.ui.dashboard.summaryData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit

private val Context.widgetDataStore: DataStore<Preferences> by preferencesDataStore(name = "widget")

/**
 * Keeps the home screen widget filled: loads this month's figures from the current data source (one call, the same
 * summary as the Overview), stores them and redraws every widget. Does nothing while no widget is placed.
 *
 * Refreshes: when a widget is added, about every hour with a network, soon after a write in the app and when the app
 * goes to the background. Settings that change only the look (Hide amounts, app lock, theme, language) just redraw.
 */
class WidgetUpdater(
    context: Context,
    private val repository: FireflyRepository,
    private val settings: SettingsRepository,
) {
    private val context: Context = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }

    /** The stored figures as they change (null: none yet, or unreadable). */
    val snapshots: Flow<WidgetSnapshot?> = context.applicationContext.widgetDataStore.data
        .map { prefs -> prefs[SNAPSHOT]?.let(::decode) }
        .catch { emit(null) }

    /** The stored figures now, or null. */
    suspend fun snapshot(): WidgetSnapshot? = snapshots.first()

    private fun decode(text: String): WidgetSnapshot? = try {
        json.decodeFromString(WidgetSnapshot.serializer(), text)
    } catch (_: Exception) {
        null
    }

    suspend fun hasWidgets(): Boolean = try {
        GlanceAppWidgetManager(context).getGlanceIds(LampyrisWidget::class.java).isNotEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /**
     * Loads the figures and redraws. A failure (server unreachable) keeps the last figures with their time; signing
     * out clears them.
     */
    suspend fun refresh() {
        if (!hasWidgets()) return
        val app = settings.settings.first()
        val key = app.dataSourceKey
        if (key == null) {
            context.widgetDataStore.edit { it.remove(SNAPSHOT) }
        } else {
            try {
                val month = YearMonth.from(LocalDate.now())
                val primary = try {
                    repository.primaryCurrency()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val summary = summaryData(repository.summary(month.atDay(1), month.atEndOfMonth()), primary)
                val snapshot = widgetSnapshotOf(summary, key, month, System.currentTimeMillis())
                context.widgetDataStore.edit { it[SNAPSHOT] = json.encodeToString(WidgetSnapshot.serializer(), snapshot) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Shown again next time; the widget keeps the last figures and says when they were loaded.
            }
        }
        redraw()
    }

    /** Draws every widget again from the stored figures (no network). */
    suspend fun redraw() {
        if (!hasWidgets()) return
        try {
            LampyrisWidget().updateAll(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A widget host that is gone: nothing to draw.
        }
    }

    // ---- Scheduling (WorkManager) ----

    /** The hourly refresh, while at least one widget is placed. */
    fun schedulePeriodic() {
        runCatching {
            val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }

    /** The last widget was removed. */
    fun cancelAll() {
        runCatching {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(PERIODIC)
            workManager.cancelUniqueWork(SOON)
        }
    }

    /**
     * A refresh after [delaySeconds]; later calls within the delay push it back, so a burst of edits makes one
     * request.
     */
    fun refreshSoon(delaySeconds: Long = SOON_DELAY_SECONDS) {
        runCatching {
            val request = OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
        }
    }

    private fun networkConstraints(): Constraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private companion object {
        val SNAPSHOT = stringPreferencesKey("snapshot")
        const val PERIODIC = "widget-refresh"
        const val SOON = "widget-refresh-soon"
        const val PERIOD_MINUTES = 60L
        const val SOON_DELAY_SECONDS = 10L
    }
}

/** Runs [WidgetUpdater.refresh]; always succeeds (an unreachable server is simply tried again next time). */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try {
            (applicationContext as LampyrisApp).container.widgets.refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Unreadable settings: nothing to show this time.
        }
        return Result.success()
    }
}
