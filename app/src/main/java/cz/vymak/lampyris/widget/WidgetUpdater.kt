package cz.vymak.lampyris.widget

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cz.vymak.lampyris.LampyrisApp
import cz.vymak.lampyris.data.settings.PrivateDocument
import cz.vymak.lampyris.data.settings.SealPrivateDocument
import cz.vymak.lampyris.di.networkConstraints
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.ui.budgets.AsOf
import cz.vymak.lampyris.ui.budgets.leftToSpend
import cz.vymak.lampyris.ui.budgets.loadLeftSpending
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.dashboard.pickPrimary
import cz.vymak.lampyris.ui.dashboard.summaryData
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json

private val SNAPSHOT = stringPreferencesKey("snapshot")

private val JSON = Json { ignoreUnknownKeys = true }

private fun decode(text: String): WidgetSnapshot? = try {
    JSON.decodeFromString(WidgetSnapshot.serializer(), text)
} catch (_: Exception) {
    null
}

private fun isOffline(snapshot: String) = decode(snapshot)?.dataSourceKey == AppSettings.LOCAL_SOURCE_KEY

private val Context.widgetDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "widget",
    produceMigrations = { listOf(SealPrivateDocument(SNAPSHOT, isPrivate = ::isOffline)) },
)

/**
 * Keeps the home screen widget filled: loads this month's figures from the current data source (the same as on the
 * Overview), stores them and redraws every widget. Does nothing while no widget is placed.
 *
 * Refreshes: when a widget is added, about every hour, soon after a write in the app and when the app goes to the
 * background (unless the figures are only minutes old). Settings that change only the look (Hide amounts, app lock,
 * theme, language) just redraw.
 */
class WidgetUpdater(
    context: Context,
    private val repository: FireflyRepository,
    private val settings: SettingsRepository,
) {
    private val context: Context = context.applicationContext

    /** Encrypted while the figures are those of the offline data ([PrivateDocument]). */
    private val document = PrivateDocument(context.applicationContext.widgetDataStore, SNAPSHOT, isPrivate = ::isOffline)

    /** The stored figures as they change (null: none yet, or unreadable). */
    val snapshots: Flow<WidgetSnapshot?> = document.text
        .map { text -> text?.let(::decode) }
        .catch { emit(null) }

    /** The stored figures now, or null. */
    suspend fun snapshot(): WidgetSnapshot? = snapshots.first()

    private val _redraws = MutableStateFlow(0L)

    /**
     * Counts [redraw]s. A live widget session recomposes only when a state it reads changes, so the widget reads this
     * to work out again what no state holds: the texts in the app's language and whether the figures are this month's.
     */
    val redraws: StateFlow<Long> = _redraws.asStateFlow()

    suspend fun hasWidgets(): Boolean = try {
        GlanceAppWidgetManager(context).getGlanceIds(LampyrisWidget::class.java).isNotEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /**
     * Loads the figures and redraws. A failure (server unreachable) keeps the last figures with their time; signing
     * out clears them, also when no widget is placed any more (one removed earlier left its figures behind).
     */
    suspend fun refresh() {
        val key = settings.settings.first().dataSourceKey
        if (key == null) clearSnapshot()
        if (!hasWidgets()) return
        if (key != null) {
            try {
                val snapshot = loadWidgetSnapshot(repository, key, LocalDate.now(), System.currentTimeMillis())
                document.update { JSON.encodeToString(WidgetSnapshot.serializer(), snapshot) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Shown again next time; the widget keeps the last figures and says when they were loaded.
            }
        }
        redraw()
    }

    /**
     * Forgets the stored figures (they name the data source: the server URL). Unlike [refresh] it does not need a
     * placed widget: used when signing out and when the last widget is removed.
     */
    suspend fun clearSnapshot() {
        document.clear()
    }

    /** Draws every widget again from the stored figures (no network). */
    suspend fun redraw() {
        if (!hasWidgets()) return
        _redraws.update { it + 1 }
        try {
            LampyrisWidget().updateAll(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A widget host that is gone: nothing to draw.
        }
    }

    // ---- Scheduling (WorkManager) ----

    /**
     * The hourly refresh, while at least one widget is placed. It runs offline too: the request then fails, but the
     * redraw still stops showing last month's figures once a new month began. UPDATE replaces a schedule of an older
     * version (which waited for a network).
     */
    fun schedulePeriodic() {
        runCatching {
            val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(PERIOD_MINUTES, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }

    /**
     * A refresh when the app goes to the background, unless the figures were loaded only minutes ago: switching
     * between apps does not ask the server every time.
     */
    suspend fun refreshUnlessFresh(now: Long = System.currentTimeMillis()) {
        if (!hasWidgets()) return
        if (isFresh(snapshot()?.updatedAt, now)) return
        refreshSoon(delaySeconds = 0)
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
     * request. It waits for a network only when the data is on a server.
     */
    suspend fun refreshSoon(delaySeconds: Long = SOON_DELAY_SECONDS) {
        // Unreadable settings: ask for no network, the refresh then keeps the last figures at worst.
        val needsNetwork = try {
            settings.settings.first().connectionMode.needsNetwork
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        runCatching {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, widgetRefreshRequest(delaySeconds, needsNetwork))
        }
    }

    private companion object {
        const val PERIODIC = "widget-refresh"
        const val SOON = "widget-refresh-soon"
        const val PERIOD_MINUTES = 60L
        const val SOON_DELAY_SECONDS = 10L
    }
}

/** The figures of [today]'s month, the same as on the Overview; fails when the summary or the budgets cannot be loaded. */
internal suspend fun loadWidgetSnapshot(
    repository: FireflyRepository,
    dataSourceKey: String,
    today: LocalDate,
    updatedAt: Long,
): WidgetSnapshot {
    val primary = try {
        repository.primaryCurrency()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    val month = Period.thisMonth(today)
    val summary = summaryData(repository.summary(month.start, month.end), primary)
    val budgets = repository.budgets(month.start, month.end)
    val left = leftToSpend(budgets, month, AsOf(today, loadLeftSpending(repository, budgets, month, today))).pickPrimary(primary)
    return widgetSnapshotOf(summary, left, dataSourceKey, YearMonth.from(today), updatedAt)
}

internal fun widgetRefreshRequest(delaySeconds: Long, needsNetwork: Boolean): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
        .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
        .setConstraints(networkConstraints(needsNetwork))
        .build()

/** How long figures count as fresh for [WidgetUpdater.refreshUnlessFresh]. */
internal const val WIDGET_FRESH_MILLIS: Long = 5L * 60 * 1000

/** Figures loaded at [loadedAt] are fresh at [now] (a clock set back makes them stale, not fresh forever). */
internal fun isFresh(loadedAt: Long?, now: Long): Boolean = loadedAt != null && now - loadedAt in 0 until WIDGET_FRESH_MILLIS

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
